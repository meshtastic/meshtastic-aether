package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Geometry for the holiday tree visual in either flat pixel space ([FlatTree]) or 3D metres ([SpatialTree]).
 * Pre-allocates snowflake parameters so per-frame emission allocates nothing.
 */
internal interface TreeSpace {
    /** One scene radius, for scaling ornament and ring radii. */
    val unit: Float

    /** One dp of stroke width. */
    val dp: Float

    /** Minimum ornament bulb radius so nodes remain legible on small screens. */
    val minBulb: Float

    /** Places [ornament] at the current [spinAngle] into [out]. */
    fun placeOrnament(ornament: Ornament, spinAngle: Double, out: Placed)

    /** Places the star topper (our own node, the anchor) into [out]. */
    fun placeStar(out: Placed)

    /** Emits the eight-pointed star rays centered at [star] in [color] at [alpha] (all in `ScenePasses.ANCHOR`). */
    fun emitStarRays(star: Placed, breath: Float, color: Int, alpha: Float, out: DisplayList)

    /** Emits encrypted-traffic haze in this view's space. */
    @Suppress("LongParameterList")
    fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    )

    /** Emits drifting snowflakes into the background pass. */
    @Suppress("LongParameterList")
    fun emitSnow(snowSeconds: Double, driftSeconds: Double, dim: Float, sat: Double, share: Float, out: DisplayList)

    /** Emits the layered evergreen boughs, trunk and draped garland into the edges pass. */
    @Suppress("LongParameterList")
    fun emitTree(spinAngle: Double, breath: Float, dim: Float, sat: Double, share: Float, out: DisplayList)
}

/** Shared deterministic snowflake table, allocated once per view. */
internal class SnowField {
    val u = FloatArray(FLAKE_COUNT)
    val v0 = FloatArray(FLAKE_COUNT)
    val speed = FloatArray(FLAKE_COUNT)
    val size = FloatArray(FLAKE_COUNT)
    val swayPhase = FloatArray(FLAKE_COUNT)
    val alpha = FloatArray(FLAKE_COUNT)
    val depth = FloatArray(FLAKE_COUNT)

    init {
        for (i in 0 until FLAKE_COUNT) {
            val h = Rng.mix(SNOW_SEED + i.toLong())
            u[i] = SceneModel.unit(h).toFloat()
            v0[i] = SceneModel.unit(Rng.mix(h + 1L)).toFloat()
            speed[i] = (MIN_SPEED + (MAX_SPEED - MIN_SPEED) * SceneModel.unit(Rng.mix(h + 2L))).toFloat()
            size[i] = (MIN_SIZE + (MAX_SIZE - MIN_SIZE) * SceneModel.unit(Rng.mix(h + SIZE_SALT))).toFloat()
            swayPhase[i] = (TWO_PI * SceneModel.unit(Rng.mix(h + SWAY_SALT))).toFloat()
            alpha[i] = (MIN_ALPHA + (MAX_ALPHA - MIN_ALPHA) * SceneModel.unit(Rng.mix(h + ALPHA_SALT))).toFloat()
            depth[i] = SceneModel.unit(Rng.mix(h + DEPTH_SALT)).toFloat()
        }
    }

    companion object {
        const val FLAKE_COUNT = 64
        private const val SNOW_SEED = 1225L
        private const val SIZE_SALT = 3L
        private const val SWAY_SALT = 4L
        private const val ALPHA_SALT = 5L
        private const val DEPTH_SALT = 6L
        private const val TWO_PI = 2.0 * PI
        private const val MIN_SPEED = 0.022
        private const val MAX_SPEED = 0.055
        private const val MIN_SIZE = 0.0028
        private const val MAX_SIZE = 0.0072
        private const val MIN_ALPHA = 0.14
        private const val MAX_ALPHA = 0.42
    }
}

/** Shared pine tree silhouette constants and scalloped cone profile. */
internal object TreeProfile {
    const val TIERS = 5
    const val GARLAND_LOOPS = 4
    const val GARLAND_SEGMENTS = 18
    const val PINE_COLOR = 0xFF3E7A5B.toInt()
    const val TRUNK_COLOR = 0xFF6B5340.toInt()
    const val GARLAND_COLOR = 0xFFD9B26F.toInt()
    const val SNOW_COLOR = 0xFFE6EEF8.toInt()
    const val PINE_ALPHA = 0.34f
    const val TRUNK_ALPHA = 0.32f
    const val GARLAND_ALPHA = 0.24f

    private const val CROWN_RADIUS = 0.07
    private const val SCALLOP_DEPTH = 0.11

    /** Normalized half-width (0..1) of the layered pine silhouette at [tier] (0 crown .. 1 base). */
    fun widthAt(tier: Double): Double {
        val t = tier.coerceIn(0.0, 1.0)
        val tierPos = t * TIERS
        val local = tierPos - floor(tierPos)
        val scallop = 1.0 - SCALLOP_DEPTH * (1.0 - local)
        return (CROWN_RADIUS + (1.0 - CROWN_RADIUS) * t) * scallop
    }
}

/** Flat-screen holiday tree in pixels, centered in the viewport with layered pine boughs and gentle snowfall. */
internal class FlatTree : TreeSpace {
    private val snow = SnowField()
    private var width = 0f
    private var height = 0f
    private var cx = 0f
    private var tipY = 0f
    private var baseY = 0f
    private var footY = 0f
    private var treeH = 0f
    private var halfW = 0f

    override var unit = 0f
        private set
    override var dp = 1f
        private set
    override var minBulb = 0f
        private set

    fun begin(width: Float, height: Float, dp: Float) {
        this.width = width
        this.height = height
        this.dp = dp
        cx = width * HALF
        tipY = height * TIP_SHARE
        baseY = height * BASE_SHARE
        footY = height * FOOT_SHARE
        treeH = baseY - tipY
        halfW = minOf(width * MAX_HALF_WIDTH_SHARE, treeH * ASPECT_HALF_WIDTH)
        unit = minOf(width, height) * HALF
        minBulb = MIN_BULB_DP * dp
    }

    override fun placeOrnament(ornament: Ornament, spinAngle: Double, out: Placed) {
        val t = ornament.shownTier.coerceIn(0.0, 1.0)
        val w = halfW * TreeProfile.widthAt(t)
        val spread = sin(ornament.shownBearing + spinAngle * FLAT_SWAY_SPIN) * BEARING_SPREAD +
            ornament.jitter * JITTER_SPREAD
        val u = spread.coerceIn(-ORNAMENT_INSET, ORNAMENT_INSET)
        out.x = cx + u * w
        out.y = tipY + t * treeH
        out.z = 0.0
        out.scale = 1.0
    }

    override fun placeStar(out: Placed) {
        out.x = cx.toDouble()
        out.y = (tipY - unit * STAR_LIFT).toDouble()
        out.z = 0.0
        out.scale = 1.0
    }

    override fun emitStarRays(star: Placed, breath: Float, color: Int, alpha: Float, out: DisplayList) {
        if (alpha <= 0f) return
        val sx = star.x.toFloat()
        val sy = star.y.toFloat()
        val longRay = unit * STAR_LONG_RAY * (STAR_BREATH_REST + STAR_BREATH_SPAN * breath)
        val shortRay = longRay * STAR_SHORT_RATIO
        val stroke = dp * STAR_STROKE_DP
        for (k in 0 until STAR_POINTS) {
            val angle = k * (PI / FOUR)
            val len = if (k % 2 == 0) longRay else shortRay
            val ex = sx + (len * cos(angle)).toFloat()
            val ey = sy + (len * sin(angle)).toFloat()
            out.line(sx, sy, 0f, ex, ey, 0f, color, alpha, stroke)
        }
    }

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitFlatHaze(scene, light, dim, sat, cx, (tipY + baseY) * HALF, unit, out)

    @Suppress("LongParameterList")
    override fun emitSnow(
        snowSeconds: Double,
        driftSeconds: Double,
        dim: Float,
        sat: Double,
        share: Float,
        out: DisplayList,
    ) {
        val gate = dim * share
        if (gate <= 0f) return
        val color = desaturate(TreeProfile.SNOW_COLOR, sat)
        for (i in 0 until SnowField.FLAKE_COUNT) {
            val v = (snow.v0[i] + snowSeconds * snow.speed[i]).mod(1.0)
            val sway = sin(driftSeconds * SNOW_SWAY_RATE + snow.swayPhase[i]) * SNOW_SWAY_PIXELS * dp
            val x = (snow.u[i] * width + sway).toFloat()
            val y = (v * height).toFloat()
            val radius = maxOf(dp * MIN_FLAKE_DP, unit * snow.size[i])
            val alpha = (snow.alpha[i] * gate).coerceIn(0f, 1f)
            out.sprite(x, y, 0f, radius, color, alpha, crisp = false)
        }
    }

    @Suppress("LongParameterList")
    override fun emitTree(spinAngle: Double, breath: Float, dim: Float, sat: Double, share: Float, out: DisplayList) {
        val gate = dim * share
        if (gate <= 0f) return
        val pine = desaturate(TreeProfile.PINE_COLOR, sat)
        val trunk = desaturate(TreeProfile.TRUNK_COLOR, sat)
        val garland = desaturate(TreeProfile.GARLAND_COLOR, sat)
        val boughAlpha = (TreeProfile.PINE_ALPHA * (TREE_BREATH_REST + TREE_BREATH_SPAN * breath) * gate)
            .coerceIn(0f, 1f)
        val stroke = dp * BOUGH_STROKE_DP

        // Subtle trunk at the foot of the tree.
        val trunkHalf = halfW * TRUNK_HALF_RATIO
        val trunkAlpha = (TreeProfile.TRUNK_ALPHA * gate).coerceIn(0f, 1f)
        out.line(cx - trunkHalf, baseY, 0f, cx - trunkHalf, footY, 0f, trunk, trunkAlpha, stroke * TRUNK_STROKE_SCALE)
        out.line(cx + trunkHalf, baseY, 0f, cx + trunkHalf, footY, 0f, trunk, trunkAlpha, stroke * TRUNK_STROKE_SCALE)
        out.line(cx - trunkHalf, footY, 0f, cx + trunkHalf, footY, 0f, trunk, trunkAlpha, stroke)

        // Five layered pine tiers sloping out from the spine.
        for (tier in 0 until TreeProfile.TIERS) {
            val tTop = tier.toDouble() / TreeProfile.TIERS
            val tBot = (tier + 1).toDouble() / TreeProfile.TIERS
            val yTop = (tipY + tTop * treeH).toFloat()
            val yBot = (tipY + tBot * treeH).toFloat()
            val wBot = (halfW * (TIER_CROWN + (1.0 - TIER_CROWN) * tBot)).toFloat()
            val wInner = wBot * TIER_INSET
            out.line(cx, yTop, 0f, cx - wBot, yBot, 0f, pine, boughAlpha, stroke)
            out.line(cx, yTop, 0f, cx + wBot, yBot, 0f, pine, boughAlpha, stroke)
            out.line(cx - wBot, yBot, 0f, cx - wInner, yBot - treeH * TIER_TUCK, 0f, pine, boughAlpha * HALF, stroke)
            out.line(cx + wBot, yBot, 0f, cx + wInner, yBot - treeH * TIER_TUCK, 0f, pine, boughAlpha * HALF, stroke)
        }

        // Warm draped garland swags across the tree tiers.
        val garlandAlpha = (TreeProfile.GARLAND_ALPHA * gate).coerceIn(0f, 1f)
        val garlandStroke = dp * GARLAND_STROKE_DP
        for (loop in 1..TreeProfile.GARLAND_LOOPS) {
            val tLeft = (loop - GARLAND_OFFSET) / (TreeProfile.GARLAND_LOOPS + GARLAND_PAD)
            val tRight = (loop + GARLAND_SLOPE) / (TreeProfile.GARLAND_LOOPS + GARLAND_PAD)
            val x0 = cx - (halfW * TreeProfile.widthAt(tLeft) * GARLAND_INSET).toFloat()
            val y0 = (tipY + tLeft * treeH).toFloat()
            val x1 = cx + (halfW * TreeProfile.widthAt(tRight) * GARLAND_INSET).toFloat()
            val y1 = (tipY + tRight * treeH).toFloat()
            val sag = treeH * GARLAND_SAG
            emitSwag(x0, y0, x1, y1, sag, garland, garlandAlpha, garlandStroke, out)
        }
    }

    @Suppress("LongParameterList")
    private fun emitSwag(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        sag: Float,
        color: Int,
        alpha: Float,
        stroke: Float,
        out: DisplayList,
    ) {
        var px = x0
        var py = y0
        for (s in 1..TreeProfile.GARLAND_SEGMENTS) {
            val f = s.toFloat() / TreeProfile.GARLAND_SEGMENTS
            val nx = x0 + (x1 - x0) * f
            val ny = y0 + (y1 - y0) * f + sag * FOUR_F * f * (1f - f)
            out.line(px, py, 0f, nx, ny, 0f, color, alpha, stroke)
            px = nx
            py = ny
        }
    }

    private companion object {
        const val HALF = 0.5f
        const val FOUR = 4.0
        const val FOUR_F = 4f
        const val TIP_SHARE = 0.14f
        const val BASE_SHARE = 0.86f
        const val FOOT_SHARE = 0.92f
        const val MAX_HALF_WIDTH_SHARE = 0.34f
        const val ASPECT_HALF_WIDTH = 0.44f
        const val MIN_BULB_DP = 2.0f
        const val FLAT_SWAY_SPIN = 0.3
        const val BEARING_SPREAD = 0.84
        const val JITTER_SPREAD = 0.16
        const val ORNAMENT_INSET = 0.92
        const val STAR_LIFT = 0.025f
        const val STAR_LONG_RAY = 0.068f
        const val STAR_SHORT_RATIO = 0.52f
        const val STAR_BREATH_REST = 0.9f
        const val STAR_BREATH_SPAN = 0.2f
        const val STAR_STROKE_DP = 1.6f
        const val STAR_POINTS = 8
        const val SNOW_SWAY_RATE = 0.55
        const val SNOW_SWAY_PIXELS = 12.0
        const val MIN_FLAKE_DP = 1.2f
        const val TREE_BREATH_REST = 0.9f
        const val TREE_BREATH_SPAN = 0.15f
        const val BOUGH_STROKE_DP = 1.15f
        const val TRUNK_HALF_RATIO = 0.09f
        const val TRUNK_STROKE_SCALE = 1.4f
        const val TIER_CROWN = 0.12
        const val TIER_INSET = 0.42f
        const val TIER_TUCK = 0.025f
        const val GARLAND_STROKE_DP = 0.9f
        const val GARLAND_OFFSET = 0.25
        const val GARLAND_SLOPE = 0.15
        const val GARLAND_PAD = 0.6
        const val GARLAND_INSET = 0.9
        const val GARLAND_SAG = 0.055f
    }
}

/**
 * Three-dimensional holiday tree standing on the floor due north ahead of the viewer in AR/XR space, surrounded by
 * softly falling snow. Every point stays on or above the floor and strictly inside [SpatialLayout.REACH_METERS].
 */
internal class SpatialTree : TreeSpace {
    private val snow = SnowField()

    override val unit = SpatialLayout.SIZE_METERS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val minBulb = 0f

    override fun placeOrnament(ornament: Ornament, spinAngle: Double, out: Placed) {
        val t = ornament.shownTier.coerceIn(0.0, 1.0)
        val radius = MAX_RADIUS_M * TreeProfile.widthAt(t)
        val theta = ornament.shownBearing + spinAngle
        out.x = radius * sin(theta)
        out.y = TIP_Y_M - t * TREE_H_M
        out.z = CENTER_Z_M - radius * cos(theta)
        out.scale = 1.0
    }

    override fun placeStar(out: Placed) {
        out.x = 0.0
        out.y = STAR_Y_M
        out.z = CENTER_Z_M
        out.scale = 1.0
    }

    override fun emitStarRays(star: Placed, breath: Float, color: Int, alpha: Float, out: DisplayList) {
        if (alpha <= 0f) return
        val sx = star.x.toFloat()
        val sy = star.y.toFloat()
        val sz = star.z.toFloat()
        val longRay = STAR_LONG_M * (STAR_BREATH_REST + STAR_BREATH_SPAN * breath)
        val shortRay = longRay * STAR_SHORT_RATIO
        val stroke = dp * STAR_STROKE_DP
        // Draw 8 rays in the viewer-facing XY plane plus depth rays along Z so the star reads from every angle.
        for (k in 0 until STAR_POINTS) {
            val angle = k * (PI / FOUR)
            val len = if (k % 2 == 0) longRay else shortRay
            val ex = sx + (len * cos(angle)).toFloat()
            val ey = sy + (len * sin(angle)).toFloat()
            out.line(sx, sy, sz, ex, ey, sz, color, alpha, stroke)
        }
        out.line(sx, sy, sz - shortRay, sx, sy, sz + shortRay, color, alpha, stroke)
    }

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitSpatialHaze(scene, light, dim, sat, instance, out)

    @Suppress("LongParameterList")
    override fun emitSnow(
        snowSeconds: Double,
        driftSeconds: Double,
        dim: Float,
        sat: Double,
        share: Float,
        out: DisplayList,
    ) {
        val gate = dim * share
        if (gate <= 0f) return
        val color = desaturate(TreeProfile.SNOW_COLOR, sat)
        for (i in 0 until SnowField.FLAKE_COUNT) {
            val fall = (snow.v0[i] + snowSeconds * snow.speed[i]).mod(1.0)
            val y = (SNOW_TOP_M - fall * SNOW_SPAN_M).toFloat()
            val theta = snow.u[i] * TWO_PI + sin(driftSeconds * SNOW_SWAY_RATE + snow.swayPhase[i]) * SNOW_ANGLE_SWAY
            val r = SNOW_MIN_R_M + (SNOW_MAX_R_M - SNOW_MIN_R_M) * snow.depth[i]
            val x = (r * sin(theta)).toFloat()
            val z = (-r * cos(theta)).toFloat()
            if (!SpatialLayout.inReach(x, y, z)) continue
            val radius = unit * snow.size[i] * SPATIAL_FLAKE_SCALE
            val alpha = (snow.alpha[i] * gate).coerceIn(0f, 1f)
            out.sprite(x, y, z, radius, color, alpha, crisp = false)
        }
    }

    @Suppress("LongParameterList")
    override fun emitTree(spinAngle: Double, breath: Float, dim: Float, sat: Double, share: Float, out: DisplayList) {
        val gate = dim * share
        if (gate <= 0f) return
        val pine = desaturate(TreeProfile.PINE_COLOR, sat)
        val trunk = desaturate(TreeProfile.TRUNK_COLOR, sat)
        val garland = desaturate(TreeProfile.GARLAND_COLOR, sat)
        val boughAlpha = (TreeProfile.PINE_ALPHA * (TREE_BREATH_REST + TREE_BREATH_SPAN * breath) * gate)
            .coerceIn(0f, 1f)
        val stroke = dp * BOUGH_STROKE_DP

        // Trunk cylinder standing on the floor.
        val trunkAlpha = (TreeProfile.TRUNK_ALPHA * gate).coerceIn(0f, 1f)
        for (k in 0 until TRUNK_POSTS) {
            val a = k * (TWO_PI / TRUNK_POSTS) + spinAngle
            val x = (TRUNK_RADIUS_M * sin(a)).toFloat()
            val z = (CENTER_Z_M - TRUNK_RADIUS_M * cos(a)).toFloat()
            out.line(x, TRUNK_FOOT_M, z, x, BASE_Y_M, z, trunk, trunkAlpha, stroke)
        }

        // Five 3D conical bough tiers: radial ribs + perimeter ring.
        for (tier in 0 until TreeProfile.TIERS) {
            val tTop = tier.toDouble() / TreeProfile.TIERS
            val tBot = (tier + 1).toDouble() / TreeProfile.TIERS
            val yTop = (TIP_Y_M - tTop * TREE_H_M).toFloat()
            val yBot = (TIP_Y_M - tBot * TREE_H_M).toFloat()
            val rBot = (MAX_RADIUS_M * (TIER_CROWN + (1.0 - TIER_CROWN) * tBot)).toFloat()
            var prevX = 0f
            var prevZ = 0f
            for (k in 0..TIER_RIBS) {
                val a = k * (TWO_PI / TIER_RIBS) + spinAngle + tier * TIER_TWIST
                val rx = (rBot * sin(a)).toFloat()
                val rz = (CENTER_Z_M - rBot * cos(a)).toFloat()
                if (k < TIER_RIBS) {
                    out.line(0f, yTop, CENTER_Z_M.toFloat(), rx, yBot, rz, pine, boughAlpha, stroke)
                }
                if (k > 0) {
                    out.line(prevX, yBot, prevZ, rx, yBot, rz, pine, boughAlpha * RIM_ALPHA_SCALE, stroke)
                }
                prevX = rx
                prevZ = rz
            }
        }

        // Helical warm golden garland spiraling around the 3D cone.
        val garlandAlpha = (TreeProfile.GARLAND_ALPHA * gate).coerceIn(0f, 1f)
        val garlandStroke = dp * GARLAND_STROKE_DP
        var gx = 0f
        var gy = 0f
        var gz = 0f
        for (s in 0..HELIX_SEGMENTS) {
            val frac = s.toDouble() / HELIX_SEGMENTS
            val t = HELIX_TOP + (HELIX_BOTTOM - HELIX_TOP) * frac
            val r = (MAX_RADIUS_M * TreeProfile.widthAt(t) * HELIX_INSET).toFloat()
            val a = spinAngle + frac * HELIX_TURNS * TWO_PI
            val nx = (r * sin(a)).toFloat()
            val ny = (TIP_Y_M - t * TREE_H_M).toFloat()
            val nz = (CENTER_Z_M - r * cos(a)).toFloat()
            if (s > 0) {
                out.line(gx, gy, gz, nx, ny, nz, garland, garlandAlpha, garlandStroke)
            }
            gx = nx
            gy = ny
            gz = nz
        }
    }

    private companion object {
        const val TWO_PI = 2.0 * PI
        const val FOUR = 4.0
        const val CENTER_Z_M = -2.5
        const val TIP_Y_M = 2.6
        const val BASE_Y_M = 0.3f
        const val TREE_H_M = 2.3
        const val MAX_RADIUS_M = 0.92
        const val STAR_Y_M = 2.68
        const val STAR_LONG_M = 0.16f
        const val STAR_SHORT_RATIO = 0.52f
        const val STAR_BREATH_REST = 0.9f
        const val STAR_BREATH_SPAN = 0.2f
        const val STAR_STROKE_DP = 1.6f
        const val STAR_POINTS = 8
        const val TRUNK_FOOT_M = 0.05f
        const val TRUNK_RADIUS_M = 0.09
        const val TRUNK_POSTS = 4
        const val TIER_CROWN = 0.12
        const val TIER_RIBS = 8
        const val TIER_TWIST = 0.22
        const val RIM_ALPHA_SCALE = 0.65f
        const val TREE_BREATH_REST = 0.9f
        const val TREE_BREATH_SPAN = 0.15f
        const val BOUGH_STROKE_DP = 1.15f
        const val GARLAND_STROKE_DP = 0.9f
        const val HELIX_SEGMENTS = 48
        const val HELIX_TURNS = 3.5
        const val HELIX_TOP = 0.1
        const val HELIX_BOTTOM = 0.92
        const val HELIX_INSET = 0.96
        const val SNOW_TOP_M = 3.2
        const val SNOW_SPAN_M = 3.0
        const val SNOW_MIN_R_M = 1.0
        const val SNOW_MAX_R_M = 3.6
        const val SNOW_SWAY_RATE = 0.45
        const val SNOW_ANGLE_SWAY = 0.08
        const val SPATIAL_FLAKE_SCALE = 1.6f
    }
}
