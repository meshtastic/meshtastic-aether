package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.AmbientPalette
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.Controls
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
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
    internal fun placeOrb(scene: SceneModel, o: Orb, out: FloatArray): Double = place(
        o.shownX + o.phOx + scene.driftX(o.node),
        o.shownY + o.phOy + scene.driftY(o.node),
        o.shownZ + o.zOffset + scene.driftZ(o.node),
        scene.cloudBreath,
        out,
    )
}

private const val EDGE_ALPHA = 0.12
private const val PULSE_TAIL_ALPHA = 0.5f
private const val PULSE_HEAD_RADIUS = 0.012f

/**
 * One frame of the cloud for a renderer that has no [androidx.compose.ui.graphics.drawscope.DrawScope]: flat arrays a
 * headset or AR view uploads as they are. Everything is drawn additively, so nothing needs sorting and the same frame
 * reads on a dark field and over a camera image. The arrays are reused and grow only when the mesh does.
 */
class SpatialFrame internal constructor() {
    /**
     * [spriteCount] round sprites that face the viewer, [SPRITE_STRIDE] floats each: x, y, z, radius in metres, r, g,
     * b, a, then 1 for a crisp disc or 0 for a halo fading to its rim.
     */
    var sprites = FloatArray(SPRITE_STRIDE * INITIAL_SPRITES)
        private set
    var spriteCount = 0
        private set

    /** [lineVertexCount] vertices, two per segment, [LINE_STRIDE] floats each: x, y, z, r, g, b, a. */
    var lines = FloatArray(LINE_STRIDE * INITIAL_LINE_VERTICES)
        private set
    var lineVertexCount = 0
        private set

    /**
     * [ringCount] rings that face the viewer, [RING_STRIDE] floats each: x, y, z of the centre, radius and stroke width
     * in metres, r, g, b, a, then 0 for a solid ring or the number of dashes, each half its arc with a gap after it.
     */
    var rings = FloatArray(RING_STRIDE * INITIAL_RINGS)
        private set
    var ringCount = 0
        private set

    /** The field's color behind the cloud as r, g, b, for a view with no camera image. */
    val background = FloatArray(RGB)

    private val colors = SceneColors()
    private val look = OrbLook()
    private val a = FloatArray(XYZ)
    private val b = FloatArray(XYZ)
    private var dim = 1f
    private var coreDim = 1f
    private var sat = 1.0

    internal fun fill(scene: SceneModel, palette: AmbientPalette, tSeconds: Double) {
        colors.use(palette)
        dim = palette.dim(scene.minuteOfDay).toFloat()
        coreDim = sqrt(dim)
        sat = scene.saturation
        spriteCount = 0
        lineVertexCount = 0
        ringCount = 0
        val hueDeg = timeHueOffset(scene.minuteOfDay) + scene.hueShift
        val field = shiftColor(palette.backgroundTop, hueDeg, sat, dim * scene.fieldBreath(tSeconds))
        background[0] = field.red
        background[1] = field.green
        background[2] = field.blue
        // The haze leads the sprites so a renderer that draws in order keeps it behind the orbs.
        addHaze(scene, palette)
        addEdges(scene, palette)
        addAnchor(scene, palette)
        addOrbs(scene)
        addPulses(scene)
        addRipples(scene, palette)
    }

    private fun addHaze(scene: SceneModel, palette: AmbientPalette) {
        if (scene.haze <= MIN_HAZE) return
        val color = desaturate(palette.haze, sat)
        val alpha = (scene.haze * HAZE_ALPHA * dim).toFloat()
        val step = 2 * PI / SpatialLayout.HAZE_SPRITES
        a[1] = SpatialLayout.EYE_METERS.toFloat()
        for (i in 0 until SpatialLayout.HAZE_SPRITES) {
            a[0] = (SpatialLayout.FAR_METERS * cos(i * step)).toFloat()
            a[2] = (SpatialLayout.FAR_METERS * sin(i * step)).toFloat()
            sprite(a, HAZE_SPREAD * SIZE, color, alpha, crisp = false)
        }
    }

    private fun addRipples(scene: SceneModel, palette: AmbientPalette) {
        for (rp in scene.ripples) {
            val o = scene.orb(rp.node) ?: continue
            SpatialLayout.placeOrb(scene, o, a)
            val p = scene.progress(rp).toFloat()
            val fade = (1f - p) * (1f - p) * (if (rp.echo == 0) RIPPLE_ALPHA else ECHO_RIPPLE_ALPHA) * dim
            val maxR = (RIPPLE_REACH + RIPPLE_REACH_PER_STRENGTH * rp.strength) * SIZE
            val base = if (rp.kind == PacketKind.Other) palette.text else colors.shifted(rp.node, rp.hueDegrees)
            val color = cool(desaturate(base, sat), rp.coolMix)
            val width = (RippleLook.rippleWidthDp(rp.kind, rp.widthTrim, p.toDouble()) * SpatialLayout.METERS_PER_DP)
                .toFloat()
            val dashes = if (rp.style == RingStyle.Dashed) DASH_COUNT else 0
            ring(maxR * p, width, color, fade, dashes)
        }
    }

    private fun addEdges(scene: SceneModel, palette: AmbientPalette) {
        for (e in scene.edges) {
            if (!SpatialLayout.resolve(scene, e.a, a) || !SpatialLayout.resolve(scene, e.b, b)) continue
            val alpha = (EDGE_ALPHA * scene.edgeStrength(e) * dim).toFloat()
            line(a, b, palette.edge, alpha)
        }
    }

    private fun addAnchor(scene: SceneModel, palette: AmbientPalette) {
        val ring = scene.anchorBreath.toFloat()
        val radius = SpatialLayout.ANCHOR_RING_METERS * (ANCHOR_RING_REST + ANCHOR_RING_BREATH * ring)
        val alpha = anchorRingAlpha(ring) * coreDim
        val color = desaturate(scene.anchor?.let { colors.node(it.node) } ?: palette.anchor, sat)
        val step = 2 * PI / SpatialLayout.RING_SEGMENTS
        a[1] = 0f
        b[1] = 0f
        for (i in 0 until SpatialLayout.RING_SEGMENTS) {
            a[0] = (radius * cos(i * step)).toFloat()
            a[2] = (radius * sin(i * step)).toFloat()
            b[0] = (radius * cos((i + 1) * step)).toFloat()
            b[2] = (radius * sin((i + 1) * step)).toFloat()
            line(a, b, color, alpha)
        }
    }

    private fun addOrbs(scene: SceneModel) {
        for (o in scene.orbs) {
            val r = SpatialLayout.placeOrb(scene, o, a)
            look.fill(scene, o, 2 * r - 1, colors, sat)
            sprite(a, look.haloRadius * SIZE, look.haloColor, look.haloAlpha * dim, crisp = false)
            sprite(a, look.coreGlowRadius * look.coreScale * SIZE, look.color, look.coreAlpha * coreDim, crisp = true)
        }
    }

    private fun addPulses(scene: SceneModel) {
        for (pu in scene.pulses) {
            if (!SpatialLayout.resolve(scene, pu.fromNode, a) || !SpatialLayout.resolve(scene, pu.toNode, b)) continue
            val p = scene.progress(pu).toFloat()
            val tp = (p - PULSE_TAIL).coerceAtLeast(0f)
            val color = desaturate(colors.node(pu.colorNode), sat)
            val alpha = (if (p >= 1f) ARRIVED_PULSE_ALPHA else PULSE_ALPHA) * dim
            val ax = a[0]
            val ay = a[1]
            val az = a[2]
            a[0] = ax + (b[0] - ax) * tp
            a[1] = ay + (b[1] - ay) * tp
            a[2] = az + (b[2] - az) * tp
            b[0] = ax + (b[0] - ax) * p
            b[1] = ay + (b[1] - ay) * p
            b[2] = az + (b[2] - az) * p
            line(a, b, color, alpha * PULSE_TAIL_ALPHA)
            sprite(b, PULSE_HEAD_RADIUS * SIZE, color, alpha, crisp = true)
        }
    }

    private fun sprite(at: FloatArray, radius: Float, color: Color, alpha: Float, crisp: Boolean) {
        var i = spriteCount * SPRITE_STRIDE
        if (i + SPRITE_STRIDE > sprites.size) sprites = sprites.copyOf(sprites.size * 2)
        val s = sprites
        s[i++] = at[0]
        s[i++] = at[1]
        s[i++] = at[2]
        s[i++] = radius
        s[i++] = color.red
        s[i++] = color.green
        s[i++] = color.blue
        s[i++] = alpha
        s[i] = if (crisp) 1f else 0f
        spriteCount++
    }

    /** A ring around the point in [a]; [alpha] stays a float apart from [color], whose alpha is only eight bits. */
    private fun ring(radius: Float, width: Float, color: Color, alpha: Float, dashes: Int) {
        var i = ringCount * RING_STRIDE
        if (i + RING_STRIDE > rings.size) rings = rings.copyOf(rings.size * 2)
        val r = rings
        r[i++] = a[0]
        r[i++] = a[1]
        r[i++] = a[2]
        r[i++] = radius
        r[i++] = width
        r[i++] = color.red
        r[i++] = color.green
        r[i++] = color.blue
        r[i++] = alpha
        r[i] = dashes.toFloat()
        ringCount++
    }

    private fun line(from: FloatArray, to: FloatArray, color: Color, alpha: Float) {
        if (lineVertexCount * LINE_STRIDE + 2 * LINE_STRIDE > lines.size) lines = lines.copyOf(lines.size * 2)
        val l = lines
        var i = lineVertexCount * LINE_STRIDE
        for (end in 0 until 2) {
            val at = if (end == 0) from else to
            l[i++] = at[0]
            l[i++] = at[1]
            l[i++] = at[2]
            l[i++] = color.red
            l[i++] = color.green
            l[i++] = color.blue
            l[i++] = alpha
        }
        lineVertexCount += 2
    }

    companion object {
        const val SPRITE_STRIDE = 9
        const val LINE_STRIDE = 7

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

        const val RING_STRIDE = 10

        // Offsets into a ring after its centre's x, y, z.
        const val RING_RADIUS = 3
        const val RING_WIDTH = 4
        const val RING_RED = 5
        const val RING_GREEN = 6
        const val RING_BLUE = 7
        const val RING_ALPHA = 8
        const val RING_DASHES = 9
        private const val INITIAL_RINGS = 64
        private const val INITIAL_SPRITES = 256
        private const val INITIAL_LINE_VERTICES = 512
        private const val XYZ = 3
        private const val RGB = 3
        private const val SIZE = SpatialLayout.SIZE_METERS.toFloat()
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
    private val palette: () -> AmbientPalette,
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
        out.fill(engine.scene, palette(), engine.playbackSeconds())
        return out
    }
}

/** The spatial views one session opened; [closeAll] ends them when the session does. */
internal class SpatialViews {
    private val open = ArrayList<SpatialSource>()

    fun open(engine: AmbientEngine, palette: () -> AmbientPalette, controls: Controls): SpatialSource {
        open.removeAll { it.closed }
        return SpatialSource(engine, palette, controls).also { open += it }
    }

    fun closeAll() {
        for (s in open) s.close()
        open.clear()
    }
}
