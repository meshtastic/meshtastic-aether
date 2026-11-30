package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a view puts the scene: the flat scene's pixels ([ScreenSpace]) or metres around a viewer ([MetricSpace]).
 * What fills a [DisplayList] places every point through it and sizes everything in its [unit] and [dp], so one fill
 * serves every view. The few things a view draws its own way, the haze and the anchor, it draws itself.
 */
internal interface ViewSpace {
    /** One scene radius. */
    val unit: Float

    /** One dp of stroke. */
    val dp: Float

    /** No orb's core is drawn smaller than this. */
    val minCore: Float

    /** How many orbs [orbAt] holds this frame, in the order they are drawn. */
    val orbCount: Int

    fun orbAt(index: Int): Orb?

    /** Places [o] into [out]; returns its depth from -1 (near) to 1 (far), which shades its look. */
    fun placeOrb(scene: SceneModel, o: Orb, out: Placed): Double

    /** Places [node] into [out] (null or our own node is the anchor); false when it is not in the scene. */
    fun resolve(scene: SceneModel, node: Long?, out: Placed): Boolean

    /** Adds the haze, [argb] at [alpha] at its heart, where this view draws it as primitives. */
    fun haze(out: DisplayList, argb: Int, alpha: Float)

    /** Adds the anchor ring, [breathing] its rest size, and its soft fill where this view has one. */
    @Suppress("LongParameterList")
    fun anchor(scene: SceneModel, out: DisplayList, breathing: Float, argb: Int, ringAlpha: Float, fillAlpha: Float)
}

/** The ring's radius as a fraction of the scene radius, and how far past it the soft fill spreads. */
private const val ANCHOR_RING = 0.035f
private const val ANCHOR_FILL_SPREAD = 1.6f

/** The flat scene: pixels, orbs projected through the turning camera and sorted far to near. */
internal class ScreenSpace(private val look: AmbientLook) : ViewSpace {
    val projector = ScreenProjector(look)
    private val p = Projected()
    private val anchorAt = Placed()

    override val unit: Float get() = projector.radius
    override var dp = 1f
        private set
    override var minCore = 0f
        private set

    override val orbCount: Int get() = projector.orbCount

    /** Projects [scene] into a [width] by [height] frame where one dp is [dp] pixels. */
    fun begin(scene: SceneModel, width: Float, height: Float, dp: Float) {
        this.dp = dp
        minCore = MIN_CORE_DP * dp
        projector.begin(scene, width, height)
        projector.projectOrbs()
    }

    override fun orbAt(index: Int): Orb? = projector.orbAt(index)

    override fun placeOrb(scene: SceneModel, o: Orb, out: Placed): Double {
        val pl = look.place(o)
        out.x = pl.projX
        out.y = pl.projY
        out.z = 0.0
        out.scale = pl.projScale
        return CloudMotion.depthT(pl.projDepth)
    }

    override fun resolve(scene: SceneModel, node: Long?, out: Placed): Boolean {
        if (!projector.resolve(node, p)) return false
        out.x = p.x
        out.y = p.y
        out.z = 0.0
        out.scale = p.scale
        return true
    }

    /** The flat scene's haze is part of its backdrop: this says where it centres and how far it reaches. */
    override fun haze(out: DisplayList, argb: Int, alpha: Float) {
        out.hazeX = projector.cx
        out.hazeY = projector.cy
        out.hazeRadius = unit * HAZE_SPREAD
    }

    override fun anchor(
        scene: SceneModel,
        out: DisplayList,
        breathing: Float,
        argb: Int,
        ringAlpha: Float,
        fillAlpha: Float,
    ) {
        projector.resolve(null, p)
        val x = p.x.toFloat()
        val y = p.y.toFloat()
        val s = p.scale.toFloat()
        val radius = unit * ANCHOR_RING * breathing * s
        out.sprite(x, y, 0f, radius * ANCHOR_FILL_SPREAD, argb, fillAlpha, crisp = false)
        anchorAt.x = p.x
        anchorAt.y = p.y
        out.ring(anchorAt, radius, dp * s, argb, ringAlpha, dashes = 0)
    }

    private companion object {
        const val MIN_CORE_DP = 1.5f
    }
}

/** Metres around a viewer who stands on the anchor, for a headset, AR or browser view; see [SpatialLayout]. */
internal class MetricSpace(private val look: AmbientLook) : ViewSpace {
    private val at = FloatArray(XYZ)
    private var orbs = arrayOfNulls<Orb>(INITIAL_ORBS)

    override val unit = SpatialLayout.SIZE_METERS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val minCore = 0f
    override var orbCount = 0
        private set

    fun begin(scene: SceneModel) {
        val n = scene.orbs.size
        if (n > orbs.size) orbs = arrayOfNulls(maxOf(n, orbs.size * 2))
        var i = 0
        for (o in scene.orbs) orbs[i++] = o
        orbCount = n
    }

    override fun orbAt(index: Int): Orb? = orbs[index]

    override fun placeOrb(scene: SceneModel, o: Orb, out: Placed): Double {
        val r = placeOrbAt(scene, o, at)
        set(out)
        return 2 * r - 1
    }

    override fun resolve(scene: SceneModel, node: Long?, out: Placed): Boolean {
        if (!resolveAt(scene, node, at)) return false
        set(out)
        return true
    }

    private fun set(out: Placed) {
        out.x = at[0].toDouble()
        out.y = at[1].toDouble()
        out.z = at[2].toDouble()
        out.scale = 1.0
    }

    /** Fills [out] with where [node] is (null or our own node is the anchor, on the floor); false when unknown. */
    private fun resolveAt(scene: SceneModel, node: Long?, out: FloatArray): Boolean {
        val o = if (node == null || node == scene.anchor?.node) null else scene.orb(node) ?: return false
        if (o == null) out.fill(0f) else placeOrbAt(scene, o, out)
        return true
    }

    /** Writes where [o] stands this frame into [out]; returns its layout radius. */
    private fun placeOrbAt(scene: SceneModel, o: Orb, out: FloatArray): Double {
        val pl = look.place(o)
        return SpatialLayout.place(
            pl.shownX + pl.phOx + scene.driftX(o.node),
            pl.shownY + pl.phOy + scene.driftY(o.node),
            pl.shownZ + pl.zOffset + scene.driftZ(o.node),
            look.cloudBreath,
            out,
        )
    }

    /** A band of halos at eye height around the viewer, close enough that neighbours read as one glow. */
    override fun haze(out: DisplayList, argb: Int, alpha: Float) {
        val step = 2 * PI / SpatialLayout.HAZE_SPRITES
        val y = SpatialLayout.EYE_METERS.toFloat()
        for (i in 0 until SpatialLayout.HAZE_SPRITES) {
            val x = (SpatialLayout.FAR_METERS * cos(i * step)).toFloat()
            val z = (SpatialLayout.FAR_METERS * sin(i * step)).toFloat()
            out.sprite(x, y, z, HAZE_SPREAD * unit, argb, alpha, crisp = false)
        }
    }

    /** A ring of segments on the floor around the viewer, with no fill. */
    override fun anchor(
        scene: SceneModel,
        out: DisplayList,
        breathing: Float,
        argb: Int,
        ringAlpha: Float,
        fillAlpha: Float,
    ) {
        val radius = SpatialLayout.ANCHOR_RING_METERS * breathing
        val step = 2 * PI / SpatialLayout.RING_SEGMENTS
        for (i in 0 until SpatialLayout.RING_SEGMENTS) {
            out.line(
                (radius * cos(i * step)).toFloat(), 0f, (radius * sin(i * step)).toFloat(),
                (radius * cos((i + 1) * step)).toFloat(), 0f, (radius * sin((i + 1) * step)).toFloat(),
                argb, ringAlpha, dp,
            )
        }
    }

    private companion object {
        const val XYZ = 3
        const val INITIAL_ORBS = 64
    }
}
