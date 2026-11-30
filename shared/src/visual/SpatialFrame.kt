package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.Controls
import kotlin.time.TimeSource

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
