package org.meshtastic.aether

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.google.ar.core.exceptions.UnsupportedConfigurationException
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.synth.Listener
import org.meshtastic.aether.visual.DisplayRefresh
import org.meshtastic.aether.visual.SpatialSource

private const val TAG = "phonear"

/** How often, and how many times, to ask again while ARCore is still working out whether this phone is supported. */
private const val AVAILABILITY_RETRY_MS = 200L
private const val AVAILABILITY_RETRIES = 25

/** The surface asks for an OpenGL ES 3 context with an 8-bit RGBA color buffer and no depth or stencil. */
private const val GL_ES_VERSION = 3
private const val CHANNEL_BITS = 8

/**
 * The phone AR host for the spatial view, offered on any phone or tablet with a camera and no XR headset. Nothing
 * touches ARCore until the first press: that press checks support, asks for the camera and, if needed, installs Google
 * Play Services for AR, then draws the cloud over the camera image until the source closes or the person presses Back.
 */
internal fun phoneArSpatialHost(activity: ComponentActivity, isTelevision: Boolean): PhoneArHost? =
    if (isTelevision || !activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
        null
    } else {
        PhoneArHost(activity)
    }

internal class PhoneArHost(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private val handler = Handler(Looper.getMainLooper())
    private val proceedTask = Runnable { proceed() }
    private var pending: SpatialSource? = null
    private var view: PhoneArView? = null
    private var availabilityTries = 0
    private var installAsked = false
    private var awaitingInstall = false

    private val cameraLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) proceed() else fail(R.string.ar_no_camera, "camera permission denied")
    }

    init {
        activity.lifecycle.addObserver(this)
    }

    fun enter(source: SpatialSource) {
        handler.removeCallbacksAndMessages(null)
        view?.close()
        pending?.takeIf { it !== source }?.close()
        pending = source
        availabilityTries = 0
        installAsked = false
        awaitingInstall = false
        proceed()
    }

    override fun onResume(owner: LifecycleOwner) {
        view?.resume()
        if (awaitingInstall) {
            awaitingInstall = false
            proceed()
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        handler.removeCallbacks(proceedTask)
        view?.pause()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        handler.removeCallbacksAndMessages(null)
        view?.close()
        pending?.close()
        pending = null
    }

    /** Takes the next step toward an open view; each step that waits on the person or ARCore calls this again. */
    private fun proceed() {
        val source = pending ?: return
        if (source.closed) {
            pending = null
            return
        }
        val availability = ArCoreApk.getInstance().checkAvailability(activity)
        when {
            availability.isTransient -> retryAvailability(availability)

            availability.isUnsupported -> fail(R.string.ar_unsupported, "availability $availability")

            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED -> cameraLauncher.launch(Manifest.permission.CAMERA)

            else -> createSession()?.let { session ->
                pending = null
                val opened = PhoneArView(activity, session, source) { closed -> if (view === closed) view = null }
                if (opened.open()) view = opened
            }
        }
    }

    private fun retryAvailability(availability: ArCoreApk.Availability) {
        if (++availabilityTries > AVAILABILITY_RETRIES) {
            fail(R.string.ar_unsupported, "availability $availability")
        } else {
            handler.postDelayed(proceedTask, AVAILABILITY_RETRY_MS)
        }
    }

    /** A new session, or null when none opens yet: the install is under way, or the attempt failed. */
    private fun createSession(): Session? = try {
        val installing = ArCoreApk.getInstance().requestInstall(activity, !installAsked) ==
            ArCoreApk.InstallStatus.INSTALL_REQUESTED
        if (installing) {
            installAsked = true
            awaitingInstall = true
            null
        } else {
            Session(activity)
        }
    } catch (e: UnavailableUserDeclinedInstallationException) {
        fail(R.string.ar_declined, "$e")
        null
    } catch (e: UnavailableException) {
        fail(R.string.ar_failed, "$e")
        null
    } catch (e: SecurityException) {
        fail(R.string.ar_no_camera, "$e")
        null
    } catch (e: FatalException) {
        fail(R.string.ar_failed, "$e")
        null
    }

    private fun fail(message: Int, why: String) {
        Log.w(TAG, "spatial view not opened: $why")
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        pending?.close()
        pending = null
        awaitingInstall = false
    }
}

/**
 * One AR view: a full-screen GL surface over the app with the camera image and the cloud. The scene advances on the UI
 * thread, which [SpatialSource.frame] needs, and is copied for the GL thread under [renderer]'s staging lock.
 */
internal class PhoneArView(
    private val activity: ComponentActivity,
    private val session: Session,
    private val source: SpatialSource,
    private val onClosed: (PhoneArView) -> Unit,
) : Choreographer.FrameCallback {
    private val renderer = PhoneArRenderer(session, activity)
    private val overlay = ArOverlay(activity, source, renderer)
    private val drawnTimes = LongArray(DRAWN_CAPACITY)
    private val surface = GLSurfaceView(activity)
    private val root = FrameLayout(activity)
    private var closed = false
    private var resumed = false
    private var shownState: ArShown? = null

    /** A turn straight to the opposite orientation keeps the surface size, so onSurfaceChanged alone misses it. */
    private val displays = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            renderer.displayChanged = true
        }

        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit
    }

    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = source.close()
    }

    /** The phone's turn, which holds the cloud in view while ARCore can't track (a dark room, a blank wall). */
    private val sensors = activity.getSystemService(SensorManager::class.java)

    // The game rotation vector leaves out the compass, which speakers and steel nearby would swing.
    private val rotationSensor = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = renderer.rotation.update(event.values)

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    /** Starts the camera and puts the view on screen; false, with the source closed, when the camera won't start. */
    fun open(): Boolean {
        if (!configureSession()) return false
        surface.preserveEGLContextOnPause = true
        surface.setEGLContextClientVersion(GL_ES_VERSION)
        surface.setEGLConfigChooser(CHANNEL_BITS, CHANNEL_BITS, CHANNEL_BITS, CHANNEL_BITS, 0, 0)
        surface.setRenderer(renderer)
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        // Like the HUD: a tap shows the controls or hides them, and they hide themselves after a while untouched.
        surface.setOnClickListener { overlay.toggle() }
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(surface, FrameLayout.LayoutParams(match, match))
        overlay.addTo(root)
        activity.addContentView(root, ViewGroup.LayoutParams(match, match))
        activity.onBackPressedDispatcher.addCallback(back)
        val handler = Handler(Looper.getMainLooper())
        activity.getSystemService(DisplayManager::class.java)?.registerDisplayListener(displays, handler)
        source.whenClosed(::close)
        if (!closed) resume()
        if (!closed) {
            overlay.show()
            Log.i(TAG, "view open")
        }
        return !closed
    }

    /** False, with the view closed, when ARCore refuses the configuration. */
    private fun configureSession(): Boolean {
        val failure = try {
            session.configure(
                Config(session).apply {
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    focusMode = Config.FocusMode.AUTO
                },
            )
            null
        } catch (e: UnsupportedConfigurationException) {
            e
        } catch (e: FatalException) {
            e
        }
        if (failure == null) return true
        Log.w(TAG, "session not configured: $failure")
        Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
        closed = true
        session.close()
        source.close()
        onClosed(this)
        return false
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (closed || !resumed) return
        when {
            source.closed -> close()

            renderer.cameraLost -> {
                // Another app took the camera: end the view rather than leave a black screen until Back.
                Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
                source.close()
            }

            else -> {
                stageFrame()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private fun stageFrame() {
        // The GL thread draws on its own cadence, which is what the node budget must follow, not this staging.
        val drawn = renderer.staging.takeDrawn(drawnTimes)
        for (i in 0 until drawn) source.recordFrame(drawnTimes[i], DisplayRefresh.hz)
        renderer.staging.stage(source.advance())
        val shown = renderer.shown
        if (shown != shownState) {
            overlay.setHint(
                when (shown) {
                    ArShown.HELD_DARK -> R.string.ar_hint_dark
                    ArShown.HELD -> R.string.ar_hint_held
                    else -> R.string.ar_hint
                },
            )
            // Losing the room brings the help back, since it says what happened and how to find it again.
            if (shownState != null && shown != ArShown.TRACKED && shown != ArShown.SETTLING) overlay.show()
            shownState = shown
        }
    }

    /** Camera first, then the GL thread, so its first frame has a running session. */
    fun resume() {
        if (closed || resumed) return
        val failure = try {
            session.resume()
            null
        } catch (e: CameraNotAvailableException) {
            e
        } catch (e: SecurityException) {
            e
        } catch (e: IllegalStateException) {
            // SessionNotPausedException, or an image still open.
            e
        } catch (e: UnsupportedConfigurationException) {
            e
        } catch (e: FatalException) {
            e
        }
        if (failure != null) {
            Log.w(TAG, "AR resume failed: $failure")
            Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
            source.close()
            return
        }
        renderer.rotation.forget()
        surface.onResume()
        rotationSensor?.let { sensors?.registerListener(rotationListener, it, SensorManager.SENSOR_DELAY_GAME) }
        resumed = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    /** The GL thread first: onPause blocks until it has stopped, so no frame updates a paused session. */
    fun pause() {
        if (!resumed) return
        resumed = false
        Choreographer.getInstance().removeFrameCallback(this)
        sensors?.unregisterListener(rotationListener)
        surface.onPause()
        session.pause()
        Listener.heading = Float.NaN
        renderer.replace = true
    }

    fun close() {
        if (closed) return
        closed = true
        overlay.release()
        activity.getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displays)
        Choreographer.getInstance().removeFrameCallback(this)
        back.remove()
        sensors?.unregisterListener(rotationListener)
        if (resumed) surface.onPause()
        resumed = false
        Listener.heading = Float.NaN
        session.close()
        (root.parent as? ViewGroup)?.removeView(root)
        source.close()
        onClosed(this)
        Log.i(TAG, "view closed")
    }
}

/**
 * What the AR view draws: the cloud tracked in the room; held on the phone's turn alone while ARCore starts or finds
 * the anchor again ([SETTLING]), because the room is too dark ([HELD_DARK]) or for another reason ([HELD]); or nothing.
 */
internal enum class ArShown { TRACKED, SETTLING, HELD_DARK, HELD, NONE }
