package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.Controls
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.time.TimeSource

/**
 * Where the cloud sits around a viewer who stands on the anchor, in metres. The axes are the ones WebXR, ARKit and
 * ARCore share: x right, y up, z toward the viewer's back, with the floor at y 0 and the anchor at the origin. East is
 * +x and north is -z, so a node due north is straight ahead as a session starts.
 */
object SpatialLayout {
    /** A node at the layout's centre stands this far from the viewer, never inside their head... */
    const val NEAR_METERS = 1.2

    /** ...and one at its rim this far. */
    const val FAR_METERS = 4.5

    /** The height the cloud's plane floats at. */
    const val EYE_METERS = 1.4

    /** How far above or below that plane an orb with depth 1 sits. */
    const val HEIGHT_REACH_METERS = 1.0

    /** No orb sinks closer to the floor than this. */
    const val MIN_HEIGHT_METERS = 0.2

    /** One scene radius of the flat view, for sprite sizes. */
    const val SIZE_METERS = 2.0

    /** The anchor ring's radius on the floor around the viewer, breathing from 0.9 to 1.1 of it. */
    const val ANCHOR_RING_METERS = 0.3

    /** The ring is drawn as this many straight segments. */
    const val RING_SEGMENTS = 48

    /**
     * The flat scene's radius on a typical window, in dp; it turns the flat scene's dp stroke widths into metres at the
     * same share of the cloud, [SIZE_METERS] for one scene radius.
     */
    private const val FLAT_RADIUS_DP = 360.0

    const val METERS_PER_DP = SIZE_METERS / FLAT_RADIUS_DP

    /**
     * The haze is a band of this many halos at eye height around the viewer, [FAR_METERS] out behind the cloud, close
     * enough that neighbours overlap and the band reads as one glow.
     */
    const val HAZE_SPRITES = 8

    /** A layout point this close to the centre has no bearing and is placed due north. */
    private const val NO_BEARING = 1e-9

    /**
     * Degrees to turn the frame about +y (counter-clockwise seen from above) so its -z, north, points along a viewer's
     * horizontal facing ([forwardX], [forwardZ]).
     */
    fun facingYawDegrees(forwardX: Float, forwardZ: Float): Float =
        (atan2(-forwardX.toDouble(), -forwardZ.toDouble()) * DEGREES_PER_RADIAN).toFloat()

    private const val DEGREES_PER_RADIAN = 180.0 / PI

    /** Metres from the viewer for a point [layoutRadius] (0..1) from the layout's centre. */
    fun distance(layoutRadius: Double): Double =
        NEAR_METERS + (FAR_METERS - NEAR_METERS) * layoutRadius.coerceIn(0.0, 1.0)

    /**
     * Writes the place of the layout point ([x] east, [y] south, [z] toward the flat view's camera when negative) into
     * [out] as x, y, z metres; [breath] swells the distance. Returns the layout radius, clamped to 0..1.
     */
    fun place(x: Double, y: Double, z: Double, breath: Double, out: FloatArray): Double {
        val r = hypot(x, y)
        val d = distance(r) * breath
        val east = if (r < NO_BEARING) 0.0 else x / r
        val south = if (r < NO_BEARING) -1.0 else y / r
        out[0] = (east * d).toFloat()
        out[1] = (EYE_METERS - z * HEIGHT_REACH_METERS).coerceAtLeast(MIN_HEIGHT_METERS).toFloat()
        out[2] = (south * d).toFloat()
        return r.coerceIn(0.0, 1.0)
    }

    /** Fills [out] with where [node] is (null or our own node is the anchor, on the floor); false when unknown. */
    internal fun resolve(scene: SceneModel, node: Long?, out: FloatArray): Boolean {
        val o = if (node == null || node == scene.anchor?.node) null else scene.orb(node) ?: return false
        if (o == null) out.fill(0f) else placeOrb(scene, o, out)
        return true
    }

    /** Writes where [o] stands this frame into [out]; returns its layout radius. */
    internal fun placeOrb(scene: SceneModel, o: Orb, out: FloatArray): Double {
        val pl = scene.look.place(o)
        return place(
            pl.shownX + pl.phOx + scene.driftX(o.node),
            pl.shownY + pl.phOy + scene.driftY(o.node),
            pl.shownZ + pl.zOffset + scene.driftZ(o.node),
            scene.look.cloudBreath,
            out,
        )
    }
}

/**
 * One frame of the cloud for a renderer that has no [androidx.compose.ui.graphics.drawscope.DrawScope]: flat arrays a
 * headset or AR view uploads as they are. Everything is drawn additively, so nothing needs sorting and the same frame
 * reads on a dark field and over a camera image. The arrays are reused and grow only when the mesh does. It is the
 * flat scene's own [DisplayList], placed in metres around the viewer.
 */
class SpatialFrame internal constructor() {
    internal val list = DisplayList()
    private var view: SpatialView? = null
    private var viewOf: VisualInstance? = null

    /**
     * [spriteCount] round sprites that face the viewer, [SPRITE_STRIDE] floats each: x, y, z, radius in metres, r, g,
     * b, a, then 1 for a crisp disc or 0 for a halo fading to its rim.
     */
    val sprites: FloatArray get() = list.sprites
    val spriteCount: Int get() = list.spriteCount

    /** [lineVertexCount] vertices, two per segment, [LINE_STRIDE] floats each: x, y, z, r, g, b, a. */
    val lines: FloatArray get() = list.lines
    val lineVertexCount: Int get() = list.lineVertexCount

    /**
     * [ringCount] rings that face the viewer, [RING_STRIDE] floats each: x, y, z of the centre, radius and stroke width
     * in metres, r, g, b, a, then 0 for a solid ring or the number of dashes, each half its arc with a gap after it.
     */
    val rings: FloatArray get() = list.rings
    val ringCount: Int get() = list.ringCount

    /** The field's color behind the cloud as r, g, b, for a view with no camera image. */
    val background = FloatArray(RGB)

    internal fun fill(scene: SceneModel, light: SceneLight, tSeconds: Double) {
        val visual = scene.visual
        val v = view?.takeIf { viewOf === visual } ?: visual.spatialView().also {
            view = it
            viewOf = visual
        }
        v.emit(scene, light, tSeconds, list)
        background[0] = DisplayList.red(list.top)
        background[1] = DisplayList.green(list.top)
        background[2] = DisplayList.blue(list.top)
    }

    companion object {
        const val SPRITE_STRIDE = DisplayList.SPRITE_STRIDE
        const val LINE_STRIDE = DisplayList.LINE_STRIDE

        // Offsets into a sprite after its x, y, z.
        const val SPRITE_RADIUS = 3
        const val SPRITE_RED = 4
        const val SPRITE_GREEN = 5
        const val SPRITE_BLUE = 6
        const val SPRITE_ALPHA = 7
        const val SPRITE_CRISP = 8

        // Offsets into a line vertex after its x, y, z.
        const val LINE_RED = 3
        const val LINE_GREEN = 4
        const val LINE_BLUE = 5
        const val LINE_ALPHA = 6

        const val RING_STRIDE = DisplayList.RING_STRIDE

        // Offsets into a ring after its centre's x, y, z.
        const val RING_RADIUS = 3
        const val RING_WIDTH = 4
        const val RING_RED = 5
        const val RING_GREEN = 6
        const val RING_BLUE = 7
        const val RING_ALPHA = 8
        const val RING_DASHES = 9
        private const val RGB = 3
    }
}

/**
 * One session's cloud for a headset or AR view. [frame] advances the scene to the audio clock and returns it placed
 * around the viewer; call it once per displayed frame, on the thread that runs the app's UI. A renderer that sees
 * [closed] tears its view down: the session it showed has ended. The cloud follows the HUD's brightness live, and
 * [controls] are the session's own, so the view's bar and the flat HUD set the same volume.
 */
class SpatialSource internal constructor(
    private val engine: AmbientEngine,
    private val light: () -> SceneLight,
    internal val controls: Controls = Controls(),
) {
    private val out = SpatialFrame()
    private val opened = TimeSource.Monotonic.markNow()

    var closed = false
        private set

    /** A popout on the view's bar is open, so a host's auto-hide waits. */
    val barHeld: Boolean get() = controls.popoutOpen

    private var onClose: (() -> Unit)? = null

    /** Ends this view: the session it showed has ended or the host left it. Safe to call more than once. */
    fun close() {
        if (closed) return
        closed = true
        engine.scene.frameTiming.end(this)
        onClose?.invoke()
        onClose = null
    }

    /** Runs [action] once when this view closes, at once if it already has; a host uses it to end its XR session. */
    fun whenClosed(action: () -> Unit) {
        if (closed) action() else onClose = action
    }

    /**
     * Advances the scene and returns this frame of it, timing it at [nowNanos] for the node budget and the frame log
     * in place of the flat scene's frames: a host passes its frame callback's time, else the time of the call is used.
     */
    fun frame(nowNanos: Long = opened.elapsedNow().inWholeNanoseconds): SpatialFrame {
        recordFrame(nowNanos, refreshHz = 0f)
        return advance()
    }

    /**
     * Times a frame the host drew at [nowNanos], on the app's UI thread; a host that draws on its own thread hands
     * those frames over here, so the budget follows what reached the screen, and stages with [advance]. [refreshHz]
     * is the rate of the display the view draws on: a phone's AR view shares the window's ([DisplayRefresh]), while a
     * headset or browser view passes 0 and the budget infers its rate from the frames.
     */
    fun recordFrame(nowNanos: Long, refreshHz: Float = 0f) = engine.scene.recordFrame(nowNanos, this, refreshHz)

    /** Advances the scene and returns this frame of it without timing it, for a host that times with [recordFrame]. */
    fun advance(): SpatialFrame {
        engine.scene.update(engine.playbackFrame())
        out.fill(engine.scene, light(), engine.playbackSeconds())
        return out
    }
}

/** The spatial views one session opened; [closeAll] ends them when the session does. */
internal class SpatialViews {
    private val open = ArrayList<SpatialSource>()

    fun open(engine: AmbientEngine, light: () -> SceneLight, controls: Controls): SpatialSource {
        open.removeAll { it.closed }
        return SpatialSource(engine, light, controls).also { open += it }
    }

    fun closeAll() {
        for (s in open) s.close()
        open.clear()
    }
}
