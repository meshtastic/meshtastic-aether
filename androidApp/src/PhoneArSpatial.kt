package org.meshtastic.aether

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.synth.Listener
import org.meshtastic.aether.ui.SpatialHud
import org.meshtastic.aether.ui.ViewLight
import org.meshtastic.aether.visual.DisplayRefresh
import org.meshtastic.aether.visual.OrientationHold
import org.meshtastic.aether.visual.SpatialFrame
import org.meshtastic.aether.visual.SpatialLayout
import org.meshtastic.aether.visual.SpatialSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "phonear"

/** How often, and how many times, to ask again while ARCore is still working out whether this phone is supported. */
private const val AVAILABILITY_RETRY_MS = 200L
private const val AVAILABILITY_RETRIES = 25

/** A tracked upward plane at least this far under the camera is taken as the floor. */
private const val FLOOR_BELOW_CAMERA_METERS = 0.5f

/**
 * Frames to look for the floor before keeping the assumed eye height. Plane finding stays on: reconfiguring the session
 * pauses every anchor for seconds while it relocalizes.
 */
private const val FLOOR_SEARCH_FRAMES = 900

/**
 * While the camera tracks but the anchor waits to be found again, the cloud is held this long before it is anchored
 * afresh where the hold shows it.
 */
private const val ANCHOR_REGAIN_NANOS = 2_000_000_000L

/** A camera forward with less horizontal reach than this (looking at the floor or the sky) has no usable heading. */
private const val MIN_HEADING_REACH = 0.2f

/** The camera image starts dimmed so additive glows still read over a bright room; the bar sets it from 0 to 1. */
private const val DEFAULT_CAMERA_BRIGHTNESS = 0.55f
private const val PREFS = "phone_ar"
private const val PREF_BRIGHTNESS = "camera_brightness"

/** GL frames kept between two UI frames for the node budget: a 120 Hz surface draws two or three. */
private const val DRAWN_CAPACITY = 16
private const val NEAR_CLIP = 0.05f
private const val FAR_CLIP = 30f
private const val HINT_ALPHA = 0.8f

/** The HUD's idle time: the controls hide after this long untouched. */
private const val CONTROLS_IDLE_MS = 15_000L
private const val CONTROLS_FADE_IN_MS = 200L
private const val CONTROLS_FADE_OUT_MS = 500L
private const val TEXT_PAD_DP = 16

/**
 * The phone AR host for the spatial view, offered on any phone or tablet with a camera and no XR headset. Nothing touches
 * ARCore until the first press: that press checks support, asks for the camera and, if needed, installs Google Play
 * Services for AR, then draws the cloud over the camera image until the source closes or the person presses Back.
 */
internal fun phoneArSpatialHost(activity: ComponentActivity, isTelevision: Boolean): PhoneArHost? =
    if (isTelevision || !activity.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
        null
    } else {
        PhoneArHost(
            activity
        )
    }

internal class PhoneArHost(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: SpatialSource? = null
    private var view: PhoneArView? = null
    private var availabilityTries = 0
    private var installAsked = false
    private var awaitingInstall = false

    private val cameraLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission()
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
        handler.removeCallbacks(::proceed)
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
        if (availability.isTransient) {
            if (++availabilityTries > AVAILABILITY_RETRIES) {
                return fail(
                    R.string.ar_unsupported,
                    "availability $availability"
                )
            }
            handler.postDelayed(::proceed, AVAILABILITY_RETRY_MS)
            return
        }
        if (availability.isUnsupported) return fail(R.string.ar_unsupported, "availability $availability")
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        val session = try {
            if (ArCoreApk.getInstance().requestInstall(activity, !installAsked) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installAsked = true
                awaitingInstall = true
                return
            }
            Session(activity)
        } catch (e: UnavailableUserDeclinedInstallationException) {
            return fail(R.string.ar_declined, "$e")
        } catch (e: UnavailableException) {
            return fail(R.string.ar_failed, "$e")
        } catch (e: SecurityException) {
            return fail(R.string.ar_no_camera, "$e")
        } catch (e: RuntimeException) {
            // ARCore's FatalException and the like: report it rather than end the app.
            return fail(R.string.ar_failed, "$e")
        }
        pending = null
        val opened = PhoneArView(activity, session, source) { closed -> if (view === closed) view = null }
        if (opened.open()) view = opened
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
 * thread, which [SpatialSource.frame] needs, and is copied for the GL thread under [renderer]'s lock.
 */
internal class PhoneArView(
    private val activity: ComponentActivity,
    private val session: Session,
    private val source: SpatialSource,
    private val onClosed: (PhoneArView) -> Unit,
) : Choreographer.FrameCallback {
    private val renderer = PhoneArRenderer(session, activity)
    private val drawnTimes = LongArray(DRAWN_CAPACITY)
    private val surface = GLSurfaceView(activity)
    private val hint = TextView(activity)
    private val root = FrameLayout(activity)
    private var closed = false
    private var resumed = false
    private var shownState: ArShown? = null
    private val handler = Handler(Looper.getMainLooper())
    private var controls: List<View> = emptyList()
    private var controlsShown = false

    private val hideControls = object : Runnable {
        override fun run() {
            handler.removeCallbacksAndMessages(null)
            // An open popout on the bar holds it up, like the flat HUD.
            if (source.barHeld) {
                handler.postDelayed(this, CONTROLS_IDLE_MS)
                return
            }
            controlsShown = false
            for (view in controls) {
                view.animate().cancel()
                view.animate().alpha(
                    0f
                ).setDuration(CONTROLS_FADE_OUT_MS).withEndAction { view.visibility = View.INVISIBLE }.start()
            }
        }
    }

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
    private val rotationSensor = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotationListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = renderer.rotation(event.values)

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    /** Starts the camera and puts the view on screen; false, with the source closed, when the camera won't start. */
    fun open(): Boolean {
        try {
            session.configure(
                Config(session).apply {
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    focusMode = Config.FocusMode.AUTO
                },
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "session not configured: $e")
            Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
            closed = true
            session.close()
            source.close()
            onClosed(this)
            return false
        }
        surface.preserveEGLContextOnPause = true
        surface.setEGLContextClientVersion(3)
        surface.setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        surface.setRenderer(renderer)
        surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        val pad = (TEXT_PAD_DP * activity.resources.displayMetrics.density).toInt()
        hint.setText(R.string.ar_hint)
        val disclosure = TextView(activity).apply {
            setText(R.string.ar_disclosure)
            textSize = 11f
        }
        for (text in listOf(hint, disclosure)) {
            text.setTextColor(Color.WHITE)
            text.alpha = HINT_ALPHA
            text.setShadowLayer(4f, 0f, 0f, Color.BLACK)
            text.gravity = Gravity.CENTER
            text.setPadding(pad, pad, pad, pad)
        }
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // The shared spatial bar: the HUD's volume and headphones, and a brightness slider for the camera image.
        val light = ViewLight(
            prefs.getFloat(PREF_BRIGHTNESS, DEFAULT_CAMERA_BRIGHTNESS),
            apply = { renderer.cameraBrightness = it },
            save = { prefs.edit().putFloat(PREF_BRIGHTNESS, it).apply() },
        )
        renderer.cameraBrightness = light.level
        val bar = ComposeView(activity).apply {
            setContent { SpatialHud(source, light, onExit = source::close) }
        }
        val bottom = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, pad, 0, 0)
            addView(
                bar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            addView(
                disclosure,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }
        controls = listOf(hint, bottom)
        // Like the HUD: a tap shows the controls or hides them, and they hide themselves after a while untouched.
        surface.setOnClickListener { if (controlsShown) hideControls.run() else showControls() }
        root.addView(
            surface,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        root.addView(
            hint,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        root.addView(
            bottom,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )
        // The surface fills the screen; the controls keep clear of the camera cutout and the system bars.
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            (hint.layoutParams as FrameLayout.LayoutParams).setMargins(safe.left, safe.top, safe.right, 0)
            (bottom.layoutParams as FrameLayout.LayoutParams).setMargins(safe.left, 0, safe.right, safe.bottom)
            hint.requestLayout()
            bottom.requestLayout()
            insets
        }
        activity.addContentView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        activity.onBackPressedDispatcher.addCallback(back)
        activity.getSystemService(DisplayManager::class.java)?.registerDisplayListener(displays, handler)
        source.whenClosed(::close)
        if (closed) return false
        resume()
        if (closed) return false
        showControls()
        Log.i(TAG, "view open")
        return true
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (closed || !resumed) return
        if (source.closed) return close()
        if (renderer.cameraLost) {
            // Another app took the camera: end the view rather than leave a black screen until Back.
            Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
            return source.close()
        }
        // The GL thread draws on its own cadence, which is what the node budget must follow, not this staging.
        val drawn = renderer.takeDrawn(drawnTimes)
        for (i in 0 until drawn) source.recordFrame(drawnTimes[i], DisplayRefresh.hz)
        renderer.stage(source.advance())
        val shown = renderer.shown
        if (shown != shownState) {
            hint.setText(
                when (shown) {
                    ArShown.HELD_DARK -> R.string.ar_hint_dark
                    ArShown.HELD -> R.string.ar_hint_held
                    else -> R.string.ar_hint
                },
            )
            // Losing the room brings the help back, since it says what happened and how to find it again.
            if (shownState != null && shown != ArShown.TRACKED && shown != ArShown.SETTLING) showControls()
            shownState = shown
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun showControls() {
        handler.removeCallbacks(hideControls)
        controlsShown = true
        for (view in controls) {
            view.animate().cancel()
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(CONTROLS_FADE_IN_MS).start()
        }
        handler.postDelayed(hideControls, CONTROLS_IDLE_MS)
    }

    /** Camera first, then the GL thread, so its first frame has a running session. */
    fun resume() {
        if (closed || resumed) return
        try {
            session.resume()
        } catch (e: CameraNotAvailableException) {
            Log.w(TAG, "camera not available: $e")
            Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
            source.close()
            return
        } catch (e: RuntimeException) {
            Log.w(TAG, "AR resume failed: $e")
            Toast.makeText(activity, R.string.ar_failed, Toast.LENGTH_SHORT).show()
            source.close()
            return
        }
        renderer.forgetRotation()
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
        handler.removeCallbacksAndMessages(null)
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
 * What the AR view draws: the cloud tracked in the room; held on the phone's turn alone while ARCore starts or finds the
 * anchor again ([SETTLING]), because the room is too dark ([HELD_DARK]) or for another reason ([HELD]); or nothing.
 */
internal enum class ArShown { TRACKED, SETTLING, HELD_DARK, HELD, NONE }

/**
 * Draws the camera image, then the cloud additively with the WebXR view's shaders. The cloud hangs from an ARCore anchor
 * under where the phone was on the first tracked frame, turned so north is where it faced; the floor is assumed
 * [SpatialLayout.EYE_METERS] below until a tracked plane says otherwise. When ARCore can't track, as in a dark room, an
 * [OrientationHold] keeps the cloud in view on the phone's rotation sensor, and the anchor is set again where the hold
 * left the cloud once tracking returns.
 */
internal class PhoneArRenderer(
    private val session: Session,
    private val activity: ComponentActivity
) : GLSurfaceView.Renderer {
    private val lock = Any()
    private var stagedSprites = FloatArray(0)
    private var stagedLines = FloatArray(0)
    private var stagedRings = FloatArray(0)
    private var stagedSpriteCount = 0
    private var stagedLineCount = 0
    private var stagedRingCount = 0
    private var staged = 0L
    private var uploaded = -1L
    private val drawn = LongArray(DRAWN_CAPACITY)
    private var drawnCount = 0

    private var spriteData: FloatBuffer = floats(0)
    private var lineData: FloatBuffer = floats(0)
    private var ringData: FloatBuffer = floats(0)
    private var spriteCount = 0
    private var lineCount = 0
    private var ringCount = 0

    /** How much of the camera image shows under the cloud, 0 to 1; set from the UI thread. */
    @Volatile var cameraBrightness = DEFAULT_CAMERA_BRIGHTNESS

    /** What this frame drew, read on the UI thread for the hint. */
    @Volatile var shown = ArShown.NONE
        private set

    private var anchor: Anchor? = null

    /** Set on a display rotation or surface change; the GL thread hands ARCore the new geometry before its next update. */
    @Volatile var displayChanged = false
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    /** Set on the GL thread when ARCore loses the camera to another app; the UI thread then ends the view. */
    @Volatile var cameraLost = false
        private set

    /** Set from the UI thread when the view pauses; the next tracked frame places the cloud again. */
    @Volatile var replace = false
    private var loggedCamera: TrackingState? = null
    private var loggedAnchor: TrackingState? = null
    private var floorLocked = false
    private var floorSearch = 0
    private var turns = 0

    private val hold = OrientationHold()
    private val rotationLock = Any()
    private val rotationVector = FloatArray(4)
    private var rotationFresh = false
    private var rotationSeen = false
    private val device = FloatArray(9)

    /** The camera and the cloud's model matrix last drawn, in one world, so a new anchor can keep the cloud where it was. */
    private val shownCamera = FloatArray(16)
    private val shownModel = FloatArray(16)
    private var hasShown = false
    private var anchorLostAt = 0L
    private val scratchA = FloatArray(16)
    private val scratchB = FloatArray(16)
    private val scratchC = FloatArray(16)
    private val sensorOnly = OrientationHold()
    private val view = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val proj = FloatArray(16)

    private val quad = floats(8).apply { put(QUAD).flip() }
    private val quadUv = floats(8)
    private var cameraTexture = 0
    private var cameraProg = 0
    private var cameraPos = 0
    private var cameraUv = 0
    private var cameraDim = 0
    private var spriteProg = 0
    private var lineProg = 0
    private var ringProg = 0
    private var spriteVao = 0
    private var lineVao = 0
    private var ringVao = 0
    private var spriteBuf = 0
    private var lineBuf = 0
    private var ringBuf = 0
    private var spriteView = 0
    private var spriteProj = 0
    private var lineView = 0
    private var lineProj = 0
    private var ringView = 0
    private var ringProj = 0

    /** Copies the times of the frames drawn since the last call into [into], oldest first, and returns how many. */
    fun takeDrawn(into: LongArray): Int = synchronized(lock) {
        val n = minOf(drawnCount, into.size)
        System.arraycopy(drawn, 0, into, 0, n)
        drawnCount = 0
        n
    }

    /** Copies this frame's arrays for the GL thread; grows the copies only when a frame outgrows them. */
    fun stage(frame: SpatialFrame) {
        val spriteFloats = frame.spriteCount * SpatialFrame.SPRITE_STRIDE
        val lineFloats = frame.lineVertexCount * SpatialFrame.LINE_STRIDE
        val ringFloats = frame.ringCount * SpatialFrame.RING_STRIDE
        synchronized(lock) {
            if (stagedSprites.size < spriteFloats) stagedSprites = FloatArray(frame.sprites.size)
            if (stagedLines.size < lineFloats) stagedLines = FloatArray(frame.lines.size)
            if (stagedRings.size < ringFloats) stagedRings = FloatArray(frame.rings.size)
            System.arraycopy(frame.sprites, 0, stagedSprites, 0, spriteFloats)
            System.arraycopy(frame.lines, 0, stagedLines, 0, lineFloats)
            System.arraycopy(frame.rings, 0, stagedRings, 0, ringFloats)
            stagedSpriteCount = frame.spriteCount
            stagedLineCount = frame.lineVertexCount
            stagedRingCount = frame.ringCount
            staged++
        }
    }

    /** Takes a rotation vector reading from the sensor thread. */
    fun rotation(values: FloatArray) {
        synchronized(rotationLock) {
            rotationVector[0] = values[0]
            rotationVector[1] = values[1]
            rotationVector[2] = values[2]
            rotationVector[3] = if (values.size > 3) values[3] else sqrt((1f - values[0] * values[0] - values[1] * values[1] - values[2] * values[2]).coerceAtLeast(0f))
            rotationFresh = true
        }
    }

    /** Drops the reading from before a pause, so no frame places the cloud on a stale heading. */
    fun forgetRotation() {
        synchronized(rotationLock) {
            rotationFresh = false
            rotationSeen = false
        }
    }

    /** Turns the latest reading into [device]; false until the sensor has reported. */
    private fun readRotation(): Boolean = synchronized(rotationLock) {
        if (rotationFresh) {
            SensorManager.getRotationMatrixFromVector(device, rotationVector)
            rotationFresh = false
            rotationSeen = true
        }
        rotationSeen
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        synchronized(lock) {
            uploaded = -1L
            spriteCount = 0
            lineCount = 0
            ringCount = 0
        }
        try {
            initGl()
        } catch (e: RuntimeException) {
            Log.w(TAG, "AR GL setup failed: $e")
            cameraLost = true
        }
    }

    private fun initGl() {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        cameraTexture = tex[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        session.setCameraTextureName(cameraTexture)

        cameraProg = program(CAMERA_VS, CAMERA_FS)
        cameraPos = GLES30.glGetAttribLocation(cameraProg, "aPos")
        cameraUv = GLES30.glGetAttribLocation(cameraProg, "aUv")
        cameraDim = GLES30.glGetUniformLocation(cameraProg, "uDim")

        val ids = IntArray(4)
        spriteProg = program(SPRITE_VS, SPRITE_FS)
        GLES30.glGenVertexArrays(3, ids, 0)
        spriteVao = ids[0]
        lineVao = ids[1]
        ringVao = ids[2]
        GLES30.glGenBuffers(4, ids, 0)
        val cornerBuf = ids[0]
        spriteBuf = ids[1]
        lineBuf = ids[2]
        ringBuf = ids[3]
        GLES30.glBindVertexArray(spriteVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, cornerBuf)
        val corners = floats(8).apply { put(QUAD).flip() }
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 8 * 4, corners, GLES30.GL_STATIC_DRAW)
        attribute(spriteProg, "aCorner", 2, 2, 0, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, spriteBuf)
        attribute(spriteProg, "aPlace", 4, SpatialFrame.SPRITE_STRIDE, 0, 1)
        attribute(spriteProg, "aColor", 4, SpatialFrame.SPRITE_STRIDE, 4, 1)
        attribute(spriteProg, "aCrisp", 1, SpatialFrame.SPRITE_STRIDE, 8, 1)
        lineProg = program(LINE_VS, LINE_FS)
        GLES30.glBindVertexArray(lineVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineBuf)
        attribute(lineProg, "aPlace", 3, SpatialFrame.LINE_STRIDE, 0, 0)
        attribute(lineProg, "aColor", 4, SpatialFrame.LINE_STRIDE, 3, 0)
        ringProg = program(RING_VS, RING_FS)
        GLES30.glBindVertexArray(ringVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, cornerBuf)
        attribute(ringProg, "aCorner", 2, 2, 0, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ringBuf)
        attribute(ringProg, "aPlace", 4, SpatialFrame.RING_STRIDE, 0, 1)
        attribute(ringProg, "aWidth", 1, SpatialFrame.RING_STRIDE, SpatialFrame.RING_WIDTH, 1)
        attribute(ringProg, "aColor", 4, SpatialFrame.RING_STRIDE, SpatialFrame.RING_RED, 1)
        attribute(ringProg, "aDashes", 1, SpatialFrame.RING_STRIDE, SpatialFrame.RING_DASHES, 1)
        GLES30.glBindVertexArray(0)
        spriteView = GLES30.glGetUniformLocation(spriteProg, "uView")
        spriteProj = GLES30.glGetUniformLocation(spriteProg, "uProj")
        lineView = GLES30.glGetUniformLocation(lineProg, "uView")
        lineProj = GLES30.glGetUniformLocation(lineProg, "uProj")
        ringView = GLES30.glGetUniformLocation(ringProg, "uView")
        ringProj = GLES30.glGetUniformLocation(ringProg, "uProj")
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        surfaceWidth = width
        surfaceHeight = height
        displayChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        if (cameraLost) return
        synchronized(lock) { if (drawnCount < DRAWN_CAPACITY) drawn[drawnCount++] = System.nanoTime() }
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (displayChanged) {
            displayChanged = false
            turns = displayRotation()
            session.setDisplayGeometry(turns, surfaceWidth, surfaceHeight)
        }
        val frame = try {
            session.update()
        } catch (e: CameraNotAvailableException) {
            if (!cameraLost) Log.w(TAG, "camera lost: $e")
            cameraLost = true
            shown = ArShown.NONE
            return
        } catch (e: RuntimeException) {
            if (!cameraLost) Log.w(TAG, "AR update failed: $e")
            cameraLost = true
            shown = ArShown.NONE
            return
        }
        if (frame.hasDisplayGeometryChanged()) {
            quad.rewind()
            quadUv.rewind()
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                quad,
                Coordinates2d.TEXTURE_NORMALIZED,
                quadUv
            )
            quad.rewind()
            quadUv.rewind()
        }
        if (frame.timestamp == 0L) return
        drawCamera()

        val camera = frame.camera
        val anchorState = anchor?.trackingState
        if (camera.trackingState != loggedCamera || anchorState != loggedAnchor) {
            loggedCamera = camera.trackingState
            loggedAnchor = anchorState
            Log.i(TAG, "camera ${camera.trackingState} (${camera.trackingFailureReason}), anchor $anchorState")
        }
        // After a pause the cloud is placed again around the phone as it is now rather than waiting for the old anchor to
        // relocalize; when ARCore stops the anchor for good, a new one keeps the cloud where it was.
        if (replace) {
            replace = false
            hold.reset()
            hasShown = false
            dropAnchor()
        } else if (anchorState == TrackingState.STOPPED) {
            dropAnchor()
        }
        val sensed = readRotation()
        if (camera.trackingState == TrackingState.TRACKING) {
            val pose = camera.displayOrientedPose
            if (anchor == null) {
                pose.toMatrix(scratchA, 0)
                anchor = try {
                    session.createAnchor(if (hasShown) carried(scratchA) else placement(scratchA, pose.ty() - SpatialLayout.EYE_METERS.toFloat()))
                } catch (e: RuntimeException) {
                    Log.w(TAG, "anchor creation failed: $e")
                    null
                }
            }
            val placed = anchor
            if (placed != null && placed.trackingState == TrackingState.TRACKING) {
                if (!floorLocked) findFloor(frame, pose)
                val current = anchor ?: placed
                if (current.trackingState == TrackingState.TRACKING) {
                    anchorLostAt = 0L
                    current.pose.toMatrix(shownModel, 0)
                    pose.toMatrix(shownCamera, 0)
                    if (sensed) hold.tracked(shownCamera, device, turns)
                    hasShown = true
                    camera.getViewMatrix(view, 0)
                    if (sensed && shown != ArShown.TRACKED) logTilt()
                    present(camera, ArShown.TRACKED)
                    return
                }
            }
            // The camera tracks but the anchor waits to be found again: hold the cloud, then anchor it afresh.
            if (anchorLostAt == 0L) {
                anchorLostAt = frame.timestamp
            } else if (hasShown && frame.timestamp - anchorLostAt > ANCHOR_REGAIN_NANOS) {
                Log.i(TAG, "anchor not found again; placing it where the cloud is held")
                dropAnchor()
            }
        }
        if (!sensed) {
            shown = ArShown.NONE
            return
        }
        hold.held(device, turns, shownCamera)
        if (!hasShown) {
            placement(shownCamera, shownCamera[13] - SpatialLayout.EYE_METERS.toFloat()).toMatrix(shownModel, 0)
            hasShown = true
        }
        Matrix.invertM(view, 0, shownCamera, 0)
        present(
            camera,
            when (camera.trackingFailureReason) {
                TrackingFailureReason.NONE -> ArShown.SETTLING
                TrackingFailureReason.INSUFFICIENT_LIGHT -> ArShown.HELD_DARK
                else -> ArShown.HELD
            },
        )
    }

    /**
     * Radians clockwise from the cloud's north that the phone faces, from [viewModel] (camera from cloud, column-major),
     * so the music turns with the room. Pointed at the floor or the sky, the top of the screen is where the person faces.
     */
    private fun headingOf(viewModel: FloatArray): Float {
        var fx = -viewModel[2]
        var fz = -viewModel[10]
        if (hypot(fx, fz) < MIN_HEADING_REACH) {
            val down = viewModel[6] > 0f
            fx = if (down) viewModel[1] else -viewModel[1]
            fz = if (down) viewModel[9] else -viewModel[9]
        }
        return atan2(fx, -fz)
    }

    private fun dropAnchor() {
        anchor?.detach()
        anchor = null
        anchorLostAt = 0L
        floorLocked = false
        floorSearch = 0
    }

    private fun present(camera: com.google.ar.core.Camera, state: ArShown) {
        shown = state
        camera.getProjectionMatrix(proj, 0, NEAR_CLIP, FAR_CLIP)
        Matrix.multiplyMM(viewModel, 0, view, 0, shownModel, 0)
        Listener.heading = headingOf(viewModel)
        upload()
        drawCloud()
    }

    /**
     * An anchor pose for the tracked [camera] (world from camera, column-major) that keeps the cloud where it was last
     * drawn relative to the phone, kept upright.
     */
    private fun carried(camera: FloatArray): Pose {
        Matrix.invertM(scratchB, 0, shownCamera, 0)
        Matrix.multiplyMM(scratchC, 0, scratchB, 0, shownModel, 0)
        Matrix.multiplyMM(scratchB, 0, camera, 0, scratchC, 0)
        val half = Math.toRadians(SpatialLayout.facingYawDegrees(-scratchB[8], -scratchB[10]).toDouble()) / 2
        return Pose(
            floatArrayOf(scratchB[12], scratchB[13], scratchB[14]),
            floatArrayOf(0f, sin(half).toFloat(), 0f, cos(half).toFloat())
        )
    }

    /** How far the sensor's idea of up strays from ARCore's in the camera's axes, as tracking starts: a check on the hold. */
    private fun logTilt() {
        sensorOnly.held(device, turns, scratchC)
        Log.d(TAG) {
            val dx = scratchC[1] - shownCamera[1]
            val dy = scratchC[5] - shownCamera[5]
            val dz = scratchC[9] - shownCamera[9]
            "sensor up strays ${"%.3f".format(sqrt(dx * dx + dy * dy + dz * dz))} from tracking (turns $turns)"
        }
    }

    /**
     * Under the [camera] (world from camera, column-major) at [floorY], turned so the frame's -z (north) is where the
     * phone faces.
     */
    private fun placement(camera: FloatArray, floorY: Float): Pose {
        var fx = -camera[8]
        var fz = -camera[10]
        if (hypot(fx, fz) < MIN_HEADING_REACH) {
            // Pointed at the floor or the sky: the top of the screen points where the person faces.
            val down = camera[9] < 0f
            fx = if (down) camera[4] else -camera[4]
            fz = if (down) camera[6] else -camera[6]
        }
        val half = Math.toRadians(SpatialLayout.facingYawDegrees(fx, fz).toDouble()) / 2
        return Pose(
            floatArrayOf(camera[12], floorY, camera[14]),
            floatArrayOf(0f, sin(half).toFloat(), 0f, cos(half).toFloat())
        )
    }

    /** Moves the cloud onto the first tracked floor under the phone, once; gives up after [FLOOR_SEARCH_FRAMES]. */
    private fun findFloor(frame: com.google.ar.core.Frame, pose: Pose) {
        val placed = anchor ?: return
        var floor = Float.NaN
        for (plane in frame.getUpdatedTrackables(Plane::class.java)) {
            if (plane.type != Plane.Type.HORIZONTAL_UPWARD_FACING || plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val y = plane.centerPose.ty()
            if (y <= pose.ty() - FLOOR_BELOW_CAMERA_METERS && (floor.isNaN() || y < floor)) floor = y
        }
        if (floor.isNaN() && ++floorSearch < FLOOR_SEARCH_FRAMES) return
        floorLocked = true
        if (!floor.isNaN()) {
            val at = placed.pose
            val moved = try {
                session.createAnchor(Pose(floatArrayOf(at.tx(), floor, at.tz()), at.rotationQuaternion))
            } catch (e: RuntimeException) {
                Log.w(TAG, "floor anchor failed: $e")
                null
            }
            if (moved != null) {
                anchor = moved
                placed.detach()
                Log.i(TAG, "floor at ${pose.ty() - floor} m under the phone")
            }
        } else {
            Log.i(TAG, "no floor found; keeping the assumed eye height")
        }
    }

    /** Uploads the staged frame, unless the GL thread already has it: it can draw more often than the scene advances. */
    private fun upload() {
        synchronized(lock) {
            if (staged == uploaded) return
            uploaded = staged
            spriteCount = stagedSpriteCount
            lineCount = stagedLineCount
            ringCount = stagedRingCount
            spriteData = fill(spriteData, stagedSprites, spriteCount * SpatialFrame.SPRITE_STRIDE)
            lineData = fill(lineData, stagedLines, lineCount * SpatialFrame.LINE_STRIDE)
            ringData = fill(ringData, stagedRings, ringCount * SpatialFrame.RING_STRIDE)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, spriteBuf)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, spriteData.limit() * 4, spriteData, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineBuf)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, lineData.limit() * 4, lineData, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ringBuf)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, ringData.limit() * 4, ringData, GLES30.GL_DYNAMIC_DRAW)
    }

    private fun drawCamera() {
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(cameraProg)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES30.glUniform1f(cameraDim, cameraBrightness)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(cameraPos)
        GLES30.glVertexAttribPointer(cameraPos, 2, GLES30.GL_FLOAT, false, 0, quad)
        GLES30.glEnableVertexAttribArray(cameraUv)
        GLES30.glVertexAttribPointer(cameraUv, 2, GLES30.GL_FLOAT, false, 0, quadUv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(cameraPos)
        GLES30.glDisableVertexAttribArray(cameraUv)
    }

    private fun drawCloud() {
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glUseProgram(lineProg)
        GLES30.glUniformMatrix4fv(lineProj, 1, false, proj, 0)
        GLES30.glUniformMatrix4fv(lineView, 1, false, viewModel, 0)
        GLES30.glBindVertexArray(lineVao)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, lineCount)
        GLES30.glUseProgram(ringProg)
        GLES30.glUniformMatrix4fv(ringProj, 1, false, proj, 0)
        GLES30.glUniformMatrix4fv(ringView, 1, false, viewModel, 0)
        GLES30.glBindVertexArray(ringVao)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, ringCount)
        GLES30.glUseProgram(spriteProg)
        GLES30.glUniformMatrix4fv(spriteProj, 1, false, proj, 0)
        GLES30.glUniformMatrix4fv(spriteView, 1, false, viewModel, 0)
        GLES30.glBindVertexArray(spriteVao)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, spriteCount)
        GLES30.glBindVertexArray(0)
    }

    private fun displayRotation(): Int = ContextCompat.getDisplayOrDefault(activity).rotation

    private companion object {
        val QUAD = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

        fun floats(count: Int): FloatBuffer = ByteBuffer.allocateDirect(
            count * 4
        ).order(ByteOrder.nativeOrder()).asFloatBuffer()

        /** Writes the first [count] of [from] into [into], or into a bigger buffer when it is too small. */
        fun fill(into: FloatBuffer, from: FloatArray, count: Int): FloatBuffer {
            val out = if (into.capacity() < count) floats(from.size) else into
            out.clear()
            out.put(from, 0, count)
            out.flip()
            return out
        }

        fun program(vs: String, fs: String): Int {
            val p = GLES30.glCreateProgram()
            val shaders = ArrayList<Int>(2)
            for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to vs, GLES30.GL_FRAGMENT_SHADER to fs)) {
                val s = GLES30.glCreateShader(type)
                GLES30.glShaderSource(s, source)
                GLES30.glCompileShader(s)
                val ok = IntArray(1)
                GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) {
                    val info = GLES30.glGetShaderInfoLog(s)
                    GLES30.glDeleteShader(s)
                    shaders.forEach(GLES30::glDeleteShader)
                    GLES30.glDeleteProgram(p)
                    error("phonear shader: $info")
                }
                GLES30.glAttachShader(p, s)
                shaders += s
            }
            GLES30.glLinkProgram(p)
            for (s in shaders) {
                GLES30.glDetachShader(p, s)
                GLES30.glDeleteShader(s)
            }
            val ok = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) {
                val info = GLES30.glGetProgramInfoLog(p)
                GLES30.glDeleteProgram(p)
                error("phonear program: $info")
            }
            return p
        }

        fun attribute(prog: Int, name: String, size: Int, stride: Int, offset: Int, divisor: Int) {
            val at = GLES30.glGetAttribLocation(prog, name)
            GLES30.glEnableVertexAttribArray(at)
            GLES30.glVertexAttribPointer(at, size, GLES30.GL_FLOAT, false, stride * 4, offset * 4)
            GLES30.glVertexAttribDivisor(at, divisor)
        }

        const val CAMERA_VS = """#version 300 es
in vec2 aPos;
in vec2 aUv;
out vec2 vUv;
void main() {
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = aUv;
}"""
        const val CAMERA_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uTex;
uniform float uDim;
in vec2 vUv;
out vec4 color;
void main() {
  color = vec4(texture(uTex, vUv).rgb * uDim, 1.0);
}"""

        // The sprite and line shaders are webApp/resources/spatial.js's, with the anchor already in uView and no drop.
        const val SPRITE_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec2 aCorner;
in vec4 aPlace;
in vec4 aColor;
in float aCrisp;
out vec2 vCorner;
out vec4 vColor;
out float vCrisp;
void main() {
  vec4 eye = uView * vec4(aPlace.xyz, 1.0);
  eye.xy += aCorner * aPlace.w;
  gl_Position = uProj * eye;
  vCorner = aCorner;
  vColor = aColor;
  vCrisp = aCrisp;
}"""
        const val SPRITE_FS = """#version 300 es
precision mediump float;
in vec2 vCorner;
in vec4 vColor;
in float vCrisp;
out vec4 color;
void main() {
  float r = length(vCorner);
  float halo = max(0.0, 1.0 - r);
  float disc = 1.0 - smoothstep(0.8, 1.0, r);
  float a = vColor.a * mix(halo, disc, vCrisp);
  color = vec4(vColor.rgb * a, a);
}"""
        const val LINE_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec3 aPlace;
in vec4 aColor;
out vec4 vColor;
void main() {
  gl_Position = uProj * uView * vec4(aPlace, 1.0);
  vColor = aColor;
}"""
        const val LINE_FS = """#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 color;
void main() {
  color = vec4(vColor.rgb * vColor.a, vColor.a);
}"""
        const val RING_VS = """#version 300 es
uniform mat4 uProj;
uniform mat4 uView;
in vec2 aCorner;
in vec4 aPlace;
in float aWidth;
in vec4 aColor;
in float aDashes;
out vec2 vMeters;
out float vRadius;
out float vWidth;
out vec4 vColor;
out float vDashes;
void main() {
  float extent = aPlace.w + aWidth;
  vec4 eye = uView * vec4(aPlace.xyz, 1.0);
  eye.xy += aCorner * extent;
  gl_Position = uProj * eye;
  vMeters = aCorner * extent;
  vRadius = aPlace.w;
  vWidth = aWidth;
  vColor = aColor;
  vDashes = aDashes;
}"""
        const val RING_FS = """#version 300 es
precision highp float;
in vec2 vMeters;
in float vRadius;
in float vWidth;
in vec4 vColor;
in float vDashes;
out vec4 color;
void main() {
  float d = length(vMeters);
  float pixel = max(fwidth(d), 1e-6);
  float x = d - vRadius;
  float band = 0.5 * vWidth;
  float cover = clamp((min(x + 0.5 * pixel, band) - max(x - 0.5 * pixel, -band)) / pixel, 0.0, 1.0);
  if (vDashes > 0.5 && fract((atan(vMeters.y, vMeters.x) / 6.2831853 + 0.5) * vDashes) > 0.5) cover = 0.0;
  float a = vColor.a * cover;
  color = vec4(vColor.rgb * a, a);
}"""
    }
}
