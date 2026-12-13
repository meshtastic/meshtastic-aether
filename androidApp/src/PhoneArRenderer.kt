package org.meshtastic.aether

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.ResourceExhaustedException
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.synth.Listener
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private const val TAG = "phonear"

/** The camera image starts dimmed so additive glows still read over a bright room; the bar sets it from 0 to 1. */
internal const val DEFAULT_CAMERA_BRIGHTNESS = 0.55f
private const val NEAR_CLIP = 0.05f
private const val FAR_CLIP = 30f

/**
 * Draws the camera image, then the cloud additively with the WebXR view's shaders. [ArPlacement] decides where the
 * cloud hangs; [staging] carries each frame from the UI thread and [rotation] the phone's turn from the sensor thread.
 */
internal class PhoneArRenderer(
    private val session: Session,
    private val activity: ComponentActivity,
) : GLSurfaceView.Renderer {
    val staging = ArFrameStage()
    val rotation = ArRotation()
    private val pipeline = PhoneArGl(session)
    private val placement = ArPlacement(session, rotation)
    private val proj = FloatArray(16)
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var turns = 0

    /** How much of the camera image shows under the cloud, 0 to 1; set from the UI thread. */
    @Volatile var cameraBrightness = DEFAULT_CAMERA_BRIGHTNESS

    /** What this frame drew, read on the UI thread for the hint. */
    @Volatile var shown = ArShown.NONE
        private set

    /** Set on a display rotation or surface change; the GL thread then hands ARCore the new geometry. */
    @Volatile var displayChanged = false

    /** Set on the GL thread when ARCore loses the camera to another app; the UI thread then ends the view. */
    @Volatile var cameraLost = false
        private set

    /** Set from the UI thread when the view pauses; the next tracked frame places the cloud again. */
    @Volatile var replace = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        staging.invalidate()
        pipeline.resetCloud()
        try {
            pipeline.init()
        } catch (e: IllegalStateException) {
            failSetup(e)
        } catch (e: FatalException) {
            failSetup(e)
        }
    }

    private fun failSetup(e: RuntimeException) {
        Log.w(TAG, "AR GL setup failed: $e")
        cameraLost = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        surfaceWidth = width
        surfaceHeight = height
        displayChanged = true
    }

    override fun onDrawFrame(gl: GL10?) {
        if (cameraLost) return
        staging.recordDrawn()
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (displayChanged) {
            displayChanged = false
            turns = ContextCompat.getDisplayOrDefault(activity).rotation
            session.setDisplayGeometry(turns, surfaceWidth, surfaceHeight)
        }
        val frame = update() ?: return
        if (frame.hasDisplayGeometryChanged()) pipeline.updateQuad(frame)
        if (frame.timestamp != 0L) drawFrame(frame)
    }

    /** The next ARCore frame, or null once the camera is lost or the session can no longer update. */
    private fun update(): Frame? = try {
        session.update()
    } catch (e: CameraNotAvailableException) {
        lose("camera lost: $e")
    } catch (e: IllegalStateException) {
        // SessionPausedException, MissingGlContextException, TextureNotSetException and DeadlineExceededException.
        lose("AR update failed: $e")
    } catch (e: ResourceExhaustedException) {
        lose("AR update failed: $e")
    } catch (e: FatalException) {
        lose("AR update failed: $e")
    }

    private fun lose(why: String): Frame? {
        if (!cameraLost) Log.w(TAG, why)
        cameraLost = true
        shown = ArShown.NONE
        return null
    }

    private fun drawFrame(frame: Frame) {
        pipeline.drawCamera(cameraBrightness)
        val restart = replace
        replace = false
        val camera = frame.camera
        val state = placement.advance(frame, camera, turns, restart)
        shown = state
        if (state != ArShown.NONE) present(camera)
    }

    private fun present(camera: Camera) {
        camera.getProjectionMatrix(proj, 0, NEAR_CLIP, FAR_CLIP)
        Listener.heading = headingOf(placement.viewModel)
        pipeline.upload(staging)
        pipeline.drawCloud(proj, placement.viewModel)
    }
}
