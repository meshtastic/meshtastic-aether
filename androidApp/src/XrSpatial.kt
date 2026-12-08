package org.meshtastic.aether

import android.content.Context
import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Config
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionCreateSuccess
import androidx.xr.runtime.math.BoundingBox
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.runtime.math.Vector4
import androidx.xr.scenecore.AlphaMode
import androidx.xr.scenecore.ByteBufferRegion
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshBuffer
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.MeshSubsetTopology
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.SoundFieldAttributes
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.SpatialAudioTrackBuilder
import androidx.xr.scenecore.SpatialCapability
import androidx.xr.scenecore.SpatialEnvironment
import androidx.xr.scenecore.SpatialEnvironment.SpatialEnvironmentPreference
import androidx.xr.scenecore.SpatializerConstants
import androidx.xr.scenecore.VertexAttribute
import androidx.xr.scenecore.VertexAttributeType
import androidx.xr.scenecore.VertexLayout
import androidx.xr.scenecore.scene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.meshtastic.aether.audio.AndroidAudioRoute
import org.meshtastic.aether.audio.SoundField
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.ui.SpatialHudPanel
import org.meshtastic.aether.ui.ViewLight
import org.meshtastic.aether.visual.SpatialLayout
import org.meshtastic.aether.visual.SpatialMesh
import org.meshtastic.aether.visual.SpatialSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.atan2
import kotlin.math.hypot

private const val TAG = "xr"
private const val XR_SPATIAL_FEATURE = "android.software.xr.api.spatial"
private const val PREFS = "xr"
private const val PREF_PASSTHROUGH = "passthrough_opacity"

/** The bar's panel, in dp: wide enough for the bar and tall enough for a popout's slider above it. */
private const val BAR_WIDTH_DP = 320
private const val BAR_HEIGHT_DP = 360

/** The bar hangs this far in front of the viewer and this far below their eyes, where a glance down finds it. */
private const val BAR_AHEAD_METERS = 0.7f
private const val BAR_DROP_METERS = 0.45f

/**
 * The XR system's spatial API version that takes MeshBuffer updates; an API 1 system aborts the process on the first
 * update ("SplitEngineBridge ... Unexpected command").
 */
private const val MIN_SPATIAL_API = 3

/** Frames to wait for head tracking in Full Space before opening anyway: about three seconds at 72 Hz. */
private const val TRACKING_WAIT_FRAMES = 216

/** Position then a UBYTE4_NORM color: 12 + 4 bytes. */
private const val VERTEX_BYTES = 16
private const val POSITION_FLOATS = 3

/** SceneCore's index format is 32-bit (its MeshBuffer.BYTES_PER_INDEX, internal in 1.1.0-alpha02). */
private const val INDEX_BYTES = 4

/** The cloud and its haze sprites reach no further than this from the viewer, so the mesh is never culled. */
private const val REACH_METERS = SpatialLayout.FAR_METERS.toFloat() + 3f
private const val MIN_HEADING_REACH = 0.2f

/**
 * The Android XR host for the spatial view, or null off a headset, where phones take [phoneArSpatialHost] instead. The
 * XR session is created on the first [XrSpatialHost.enter], not at launch.
 */
internal fun xrSpatialHost(activity: ComponentActivity): XrSpatialHost? =
    if (activity.packageManager.hasSystemFeature(XR_SPATIAL_FEATURE, MIN_SPATIAL_API)) XrSpatialHost(activity) else null

internal class XrSpatialHost(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private var view: XrSpatial? = null
    private var starting = false

    /** The latest view asked for while the session starts; a press for a new connection replaces an older one. */
    private var pending: SpatialSource? = null

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onPause(owner: LifecycleOwner) {
        view?.pause()
    }

    override fun onResume(owner: LifecycleOwner) {
        view?.resume()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        pending?.close()
        pending = null
        view?.destroy()
        view = null
    }

    fun enter(source: SpatialSource) {
        view?.let {
            it.enter(source)
            return
        }
        pending?.takeIf { it !== source }?.close()
        pending = source
        if (starting) return
        starting = true
        activity.lifecycleScope.launch {
            try {
                val started = start()
                view = started
                val waiting = pending
                if (started != null) {
                    waiting?.takeUnless { it.closed }?.let(started::enter)
                } else {
                    waiting?.close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                abandon(e)
            } catch (e: IllegalArgumentException) {
                abandon(e)
            } catch (e: UnsupportedOperationException) {
                abandon(e)
            } catch (e: SecurityException) {
                abandon(e)
            } finally {
                pending = null
                starting = false
            }
        }
    }

    private fun abandon(e: Exception) {
        Log.w(TAG, "spatial view failed to start: $e")
        pending?.close()
    }

    private suspend fun start(): XrSpatial? {
        val result = Session.create(activity, Dispatchers.Main, activity)
        val session = (result as? SessionCreateSuccess)?.session
        if (session == null) {
            Log.w(TAG, "no session: $result")
            return null
        }
        val tracking = Config.Builder(session.config).setDeviceTracking(DeviceTrackingMode.SPATIAL).build()
        Log.i(TAG, "session created, device tracking ${session.configure(tracking)}")
        val material = KhronosUnlitMaterial.create(session, AlphaMode.BLEND)
        material.setBaseColorFactor(Vector4(1f, 1f, 1f, 1f))
        return XrSpatial(activity, session, material)
    }
}

/**
 * The spatial view on a headset: [enter] asks for Full Space and draws the cloud around the viewer until the source
 * closes or the app leaves Full Space. The mesh and its entities live as long as the session and are hidden between
 * views, since SceneCore aborts the process when a mesh is released while an entity still holds it.
 */
internal class XrSpatial(
    private val activity: ComponentActivity,
    private val session: Session,
    material: KhronosUnlitMaterial,
) : Choreographer.FrameCallback {
    private val mesh = SpatialMesh(SpatialMesh.HEADSET_SPRITES, SpatialMesh.HEADSET_LINES, SpatialMesh.HEADSET_RINGS)
    private val upload: MeshUpload
    private val root: Entity

    /** The shared spatial bar on its own panel while a view shows; the main panel keeps the app. */
    private val bar: HeadsetBar
    private var source: SpatialSource? = null
    private var wasFull = false
    private var sawFull = false
    private var waited = 0
    private var paused = false

    init {
        val layout = VertexLayout.Builder()
            .addAttribute(VertexAttribute.POSITION, VertexAttributeType.FLOAT3)
            .addAttribute(VertexAttribute.COLOR, VertexAttributeType.UBYTE4_NORM)
            .build()
        val buffer = MeshBuffer.createDynamic(session, layout, mesh.maxVertices, mesh.maxIndices)
        upload = MeshUpload(mesh, buffer)
        val custom = CustomMesh.BuilderFromMeshBuffer(session, buffer)
            .addSubset(MeshSubsetTopology.TRIANGLES, 0, mesh.maxIndices)
            .setBounds(
                BoundingBox.fromMinMax(
                    Vector3(-REACH_METERS, -REACH_METERS, -REACH_METERS),
                    Vector3(REACH_METERS, REACH_METERS, REACH_METERS),
                ),
            )
            .build()
        root = Entity.create(session, "aether", Pose.Identity, session.scene.activitySpace)
        MeshEntity.create(session, custom, listOf(material), 0, Pose.Identity, root)
        root.setEnabled(false)
        bar = HeadsetBar(activity, session, root)
    }

    fun pause() {
        paused = true
        Choreographer.getInstance().removeFrameCallback(this)
    }

    fun resume() {
        if (!paused) return
        paused = false
        if (source != null) Choreographer.getInstance().postFrameCallback(this)
    }

    fun destroy() {
        Choreographer.getInstance().removeFrameCallback(this)
        source?.let { exit(it, backToHome = false) }
        bar.dispose()
    }

    fun enter(next: SpatialSource) {
        val showing = source != null
        source?.takeIf { it !== next }?.close()
        source = next
        wasFull = false
        sawFull = false
        waited = 0
        upload.invalidate()
        session.scene.requestFullSpace()
        if (!showing && !paused) Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        val current = source
        if (current == null || paused) return
        // Full Space arrives a few frames after the request; leaving it later ends the view, placed or not yet.
        val full = SpatialCapability.SPATIAL_3D_CONTENT in session.scene.spatialCapabilities
        if (full) sawFull = true
        if (current.closed || (sawFull && !full)) {
            exit(current, backToHome = full)
            return
        }
        if (full && !wasFull) place(current)
        if (wasFull) {
            val frame = current.frame(frameTimeNanos)
            val head = ArDevice.getInstance(session).state.value.devicePose
            val eye = session.scene.perceptionSpace.transformPositionTo(head.translation, root)
            mesh.build(frame, eye.x, eye.y, eye.z)
            upload.send()
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    /**
     * Placed once the head is tracked, since an untracked pose centres the cloud on the panel rather than the viewer;
     * after a few seconds without tracking it opens anyway rather than leave the button doing nothing.
     */
    private fun place(current: SpatialSource) {
        waited++
        val tracked = ArDevice.getInstance(session).state.value.trackingState == TrackingState.TRACKING
        if (!tracked && waited <= TRACKING_WAIT_FRAMES) return
        if (!tracked) Log.w(TAG, "head not tracked; placing the view at the last pose")
        wasFull = true
        session.scene.mainPanelEntity.setEnabled(false)
        val pose = rootPose()
        root.setPose(pose)
        root.setEnabled(true)
        playSoundField(pose)
        bar.show(current)
        // No skybox or geometry is a dark void: the glows are alpha blended, so they only read on a dark field.
        session.scene.spatialEnvironment.preferredSpatialEnvironment = SpatialEnvironmentPreference(null, null)
        Log.i(TAG, "view open, root at ${root.getPose(Space.ACTIVITY)}")
    }

    /** Hides the cloud and restores the environment; [backToHome] when the app was still in Full Space at the end. */
    private fun exit(ended: SpatialSource, backToHome: Boolean) {
        Choreographer.getInstance().removeFrameCallback(this)
        AndroidAudioRoute.soundField = null
        source = null
        ended.close()
        bar.dispose()
        root.setEnabled(false)
        session.scene.mainPanelEntity.setEnabled(true)
        val environment = session.scene.spatialEnvironment
        environment.preferredPassthroughOpacity = SpatialEnvironment.NO_PASSTHROUGH_OPACITY_PREFERENCE
        environment.preferredSpatialEnvironment = null
        if (backToHome) session.scene.requestHomeSpace()
        Log.i(TAG, "view closed")
    }

    /**
     * Plays the music as a world-locked first-order ambisonic field turned with the cloud, so each node's sound stays
     * where the node is as the head turns. The sink encodes its speakers' mix, whatever Settings > Speakers chose.
     */
    private fun playSoundField(pose: Pose) {
        val q = pose.rotation
        // The root turns only about +y, so its yaw is 2 atan2(y, w).
        val yaw = 2.0 * atan2(q.y.toDouble(), q.w.toDouble())
        AndroidAudioRoute.soundField = SoundField(yaw) { builder ->
            SpatialAudioTrackBuilder.setSoundFieldAttributes(
                session,
                builder,
                SoundFieldAttributes(SpatializerConstants.AmbisonicsOrder.FIRST_ORDER),
            )
        }
    }

    /** Under the viewer's head at floor height, turned so the frame's -z (north) is where they face now. */
    private fun rootPose(): Pose {
        val device = ArDevice.getInstance(session).state.value.devicePose
        val head = session.scene.perceptionSpace.transformPoseTo(device, session.scene.activitySpace)
        val forward = head.forward
        val heading = if (hypot(forward.x, forward.z) >= MIN_HEADING_REACH) forward else head.up
        val at = head.translation
        return Pose(
            Vector3(at.x, at.y - SpatialLayout.EYE_METERS.toFloat(), at.z),
            Quaternion.fromAxisAngle(Vector3.Up, SpatialLayout.facingYawDegrees(heading.x, heading.z)),
        )
    }
}

/** The shared spatial bar on a panel under the viewer's gaze, its brightness slider on the passthrough's opacity. */
private class HeadsetBar(
    private val activity: ComponentActivity,
    private val session: Session,
    private val root: Entity,
) {
    private var bar: PanelEntity? = null
    private var barView: ComposeView? = null

    fun dispose() {
        bar?.parent = null
        bar = null
        barView?.disposeComposition()
        barView = null
    }

    /**
     * Shows the phone AR view's bar, its brightness slider on the passthrough's opacity: at 0 the room is the dark
     * field the glows need, and a blackout hides the room without forgetting it.
     */
    fun show(current: SpatialSource) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val environment = session.scene.spatialEnvironment
        val light = ViewLight(
            prefs.getFloat(PREF_PASSTHROUGH, 0f),
            apply = { environment.preferredPassthroughOpacity = it },
            save = { prefs.edit().putFloat(PREF_PASSTHROUGH, it).apply() },
        )
        environment.preferredPassthroughOpacity = light.level
        // A panel's view sits outside the activity's window, so it takes the activity's owners itself.
        val view = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setContent { SpatialHudPanel(current, light, onExit = current::close) }
        }
        val density = activity.resources.displayMetrics.density
        val pixels = IntSize2d((BAR_WIDTH_DP * density).toInt(), (BAR_HEIGHT_DP * density).toInt())
        val at = Vector3(0f, SpatialLayout.EYE_METERS.toFloat() - BAR_DROP_METERS, -BAR_AHEAD_METERS)
        dispose()
        barView = view
        bar = PanelEntity.create(session, view, pixels, "aether-bar", Pose(at), root)
    }
}

/** Streams [SpatialMesh] into the dynamic [MeshBuffer], uploading only the indices that changed. */
private class MeshUpload(private val mesh: SpatialMesh, private val buffer: MeshBuffer) {
    private val vertices = ByteBuffer.allocateDirect(mesh.maxVertices * VERTEX_BYTES).order(ByteOrder.nativeOrder())
    private val indices = ByteBuffer.allocateDirect(mesh.maxIndices * INDEX_BYTES).order(ByteOrder.nativeOrder())

    /** [SpatialMesh.colors] keep red in the low byte, which a little-endian buffer writes first. */
    private val littleEndian = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN
    private var uploadedIndices = 0

    /** Makes the next [send] rewrite the whole index range, as when a new view starts. */
    fun invalidate() {
        uploadedIndices = mesh.maxIndices
    }

    fun send() {
        val activeVerts = mesh.vertexCount.coerceAtLeast(1)
        vertices.clear()
        val p = mesh.positions
        val c = mesh.colors
        for (v in 0 until activeVerts) {
            val at = v * POSITION_FLOATS
            vertices.putFloat(p[at]).putFloat(p[at + 1]).putFloat(p[at + 2])
            vertices.putInt(if (littleEndian) c[v] else Integer.reverseBytes(c[v]))
        }
        vertices.flip()
        val indexSpan = maxOf(mesh.indexCount, uploadedIndices).coerceAtMost(mesh.maxIndices)
        indices.clear()
        indices.asIntBuffer().put(mesh.indices, 0, indexSpan)
        indices.limit(indexSpan * INDEX_BYTES)
        uploadedIndices = mesh.indexCount
        buffer.updateVertexData(0, ByteBufferRegion(vertices, 0, vertices.limit()))
        if (indexSpan > 0) buffer.updateIndexData(ByteBufferRegion(indices, 0, indices.limit()))
    }
}
