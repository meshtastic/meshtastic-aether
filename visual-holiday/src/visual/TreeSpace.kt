package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.TAU

/** Per-frame inputs the tree and snow are drawn with, reused every frame. */
internal class TreeLook {
    /** Night dim times handover share: scales every alpha. */
    var gate = 0f
    var sat = 1.0
    var breath = 0f
    var snowSeconds = 0.0
    var driftSeconds = 0.0
}

/** Shared deterministic snowflake table in three depth layers, allocated once per view. */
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
            val layer = (i % LAYERS).toFloat() / (LAYERS - 1)
            u[i] = SceneModel.unit(h).toFloat()
            v0[i] = SceneModel.unit(Rng.mix(h + 1L)).toFloat()
            val speedBase = MIN_SPEED + (MAX_SPEED - MIN_SPEED) * SceneModel.unit(Rng.mix(h + 2L))
            speed[i] = (speedBase * (FAR_SPEED + (1f - FAR_SPEED) * layer)).toFloat()
            val sizeBase = MIN_SIZE + (MAX_SIZE - MIN_SIZE) * SceneModel.unit(Rng.mix(h + SIZE_SALT))
            size[i] = (sizeBase * (FAR_SIZE + (1f - FAR_SIZE) * layer)).toFloat()
            swayPhase[i] = (TAU * SceneModel.unit(Rng.mix(h + SWAY_SALT))).toFloat()
            val alphaBase = MIN_ALPHA + (MAX_ALPHA - MIN_ALPHA) * SceneModel.unit(Rng.mix(h + ALPHA_SALT))
            alpha[i] = (alphaBase * (FAR_ALPHA + (1f - FAR_ALPHA) * layer)).toFloat()
            depth[i] = SceneModel.unit(Rng.mix(h + DEPTH_SALT)).toFloat() * DEPTH_BAND + (1f - layer) * DEPTH_BAND
        }
    }

    companion object {
        const val FLAKE_COUNT = 160
        private const val LAYERS = 3
        private const val SNOW_SEED = 1225L
        private const val SIZE_SALT = 3L
        private const val SWAY_SALT = 4L
        private const val ALPHA_SALT = 5L
        private const val DEPTH_SALT = 6L
        private const val DEPTH_BAND = 0.5f
        private const val FAR_SPEED = 0.6f
        private const val FAR_SIZE = 0.55f
        private const val FAR_ALPHA = 0.55f
        private const val MIN_SPEED = 0.022
        private const val MAX_SPEED = 0.055
        private const val MIN_SIZE = 0.0028
        private const val MAX_SIZE = 0.0072
        private const val MIN_ALPHA = 0.14
        private const val MAX_ALPHA = 0.42
    }
}

/** Shared pine silhouette and palette. */
internal object TreeProfile {
    const val PINE_LIGHT = 0xFF4F9A6E.toInt()
    const val PINE_DARK = 0xFF2A6849.toInt()
    const val BODY_COLOR = 0xFF1B4A34.toInt()
    const val TRUNK_COLOR = 0xFF52402F.toInt()
    const val SNOW_COLOR = 0xFFE6EEF8.toInt()

    private const val CROWN_RADIUS = 0.03

    /** Normalized half-width (0..1) of the pine silhouette at height [t] (0 leader tip .. 1 lowest bough tips). */
    fun widthAt(t: Double): Double = CROWN_RADIUS + (1.0 - CROWN_RADIUS) * t.coerceIn(0.0, 1.0)
}

/**
 * Geometry and drawing for the holiday tree in flat pixel space ([FlatTree]) or 3D metres ([SpatialTree]). The bough
 * table, needles and snow are shared; a space only says where a (radius, bearing, height) in the tree lands.
 */
@Suppress("TooManyFunctions")
internal abstract class TreeSpace {
    /** One scene radius, for scaling ornament and ring radii. */
    abstract val unit: Float

    /** One dp of stroke width. */
    abstract val dp: Float

    /** Smallest ornament core radius so nodes stay legible. */
    abstract val minBulb: Float

    /** Sideways turn of every other needle off its bough in radians: none on a flat tree, where it would fold back. */
    protected abstract val needleSpread: Double

    /** Scales bough and needle alpha: a spatial tree adds its lines onto the field, so it needs less of each. */
    protected abstract val lineGain: Float

    /** Silhouette area ornaments hang over, in this space's squared units. */
    abstract val area: Float

    /** Widest radius of the tree in this space's units. */
    protected abstract val reach: Float

    /** True when the view is flat, so boughs facing away draw first and dimmer. */
    abstract val layered: Boolean

    private val pa = Placed()
    private val pb = Placed()
    private val bp = Array(BOUGH_POINTS) { Placed() }

    /** Sets the turn: [spin] wraps and turns a spatial tree, [sway] never wraps and shimmers a flat one. */
    abstract fun turn(spin: Double, sway: Double)

    /** Puts the point at [rad] (0..1 of the reach), bearing [angle] and height [t] of the tree into [out]. */
    abstract fun project(rad: Float, angle: Double, t: Float, out: Placed)

    /** Cosine of how much a point at [angle] faces the viewer. */
    abstract fun facing(angle: Double): Double

    /** Scales the soft pools ornaments throw on the needles: a spatial tree adds them onto the field, so far less. */
    abstract val poolGain: Float

    /** Height the ground snow sits at, in tree height units. */
    protected abstract val groundT: Float

    protected abstract fun emitTrunk(look: TreeLook, out: DisplayList)

    protected abstract fun emitGround(snow: TreeSnow, look: TreeLook, out: DisplayList)

    @Suppress("LongParameterList")
    abstract fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    )

    /** Emits drifting snowflakes into the background pass. */
    abstract fun emitSnow(look: TreeLook, out: DisplayList)

    /** Hangs [ornament] on its bough into [out]; `scale` eases from 1 facing us to [BACK_SCALE] facing away. */
    fun placeOrnament(ornament: Ornament, out: Placed) {
        project(ornament.rad, ornament.angle, ornament.height, out)
        out.scale = if (layered) BACK_SCALE + (1.0 - BACK_SCALE) * depth(facing(ornament.angle)) else 1.0
    }

    /** Alpha share 1 facing us easing to [FADE_BACK] facing away, so ornaments dim as they pass behind the tree. */
    fun fadeAt(angle: Double): Float =
        if (layered) FADE_BACK + (1f - FADE_BACK) * depth(facing(angle)).toFloat() else 1f

    /** Places the anchor, our own node, on the leader tip. */
    fun placeAnchor(out: Placed) = project(0f, 0.0, ANCHOR_T, out)

    /** Emits the evergreen body, boughs, trunk and the snow gathered on them and at the foot into the edges pass. */
    fun emitTree(look: TreeLook, snow: TreeSnow, out: DisplayList) {
        if (look.gate <= 0f) return
        emitBody(look, out)
        emitTrunk(look, out)
        emitGround(snow, look, out)
        emitLeader(look, out)
        val passes = if (layered) 2 else 1
        for (pass in 0 until passes) {
            for (idx in 0 until BoughTable.COUNT) {
                val k = idx / BoughTable.PER_WHORL
                val a = BoughTable.angle(k, idx % BoughTable.PER_WHORL)
                val back = layered && facing(a) < 0.0
                if (!layered || back == (pass == 0)) emitBough(idx, a, back, snow, look, out)
            }
        }
        emitClumps(snow, look, out)
    }

    private fun emitBody(look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.BODY_COLOR, look.sat)
        val alpha = (BODY_ALPHA * look.gate).coerceIn(0f, 1f)
        for (n in 0 until BODY_SPRITES) {
            val t = (n + HALF) / BODY_SPRITES
            project(0f, 0.0, t, pa)
            val radius = reach * BODY_RADIUS * TreeProfile.widthAt(t.toDouble()).toFloat()
            out.sprite(pa, radius, color, alpha, crisp = false)
        }
    }

    private fun emitLeader(look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.PINE_LIGHT, look.sat)
        project(0f, 0.0, LEADER_BASE_T, pa)
        project(0f, 0.0, ANCHOR_T, pb)
        out.line(pa, pb, color, (LEADER_ALPHA * look.gate).coerceIn(0f, 1f), dp * LEADER_STROKE_DP)
    }

    @Suppress("LongMethod", "LongParameterList")
    private fun emitBough(idx: Int, a: Double, back: Boolean, snow: TreeSnow, look: TreeLook, out: DisplayList) {
        val k = idx / BoughTable.PER_WHORL
        val rTip = BoughTable.tipR[idx]
        val fade = if (back) BACK_ALPHA else 1f
        val shaded = DisplayList.mix(TreeProfile.PINE_DARK, TreeProfile.PINE_LIGHT, BoughTable.shade[idx])
        val color = desaturate(shaded, look.sat)
        val alpha = (BOUGH_ALPHA * lineGain * fade * look.gate).coerceIn(0f, 1f)
        val size = BOUGH_SIZE_MIN + (1f - BOUGH_SIZE_MIN) * BoughTable.tipT[k]
        for (s in 0 until BOUGH_POINTS) {
            val f = s.toFloat() / SEGMENTS
            project(rTip * f, a, BoughTable.heightAt(idx, f), bp[s])
        }
        for (s in 0 until SEGMENTS) {
            val taper = TAPER_BASE + (TAPER_TIP - TAPER_BASE) * s / (SEGMENTS - 1)
            out.line(bp[s], bp[s + 1], color, alpha, dp * taper * size)
        }
        project(rTip * TIP_REACH, a, BoughTable.heightAt(idx, 1f) - TIP_LIFT, pa)
        out.line(bp[SEGMENTS], pa, color, alpha, dp * TAPER_TIP * size)
        val needleAlpha = alpha * NEEDLE_ALPHA
        val spots = if (back) BACK_NEEDLE_SPOTS else NEEDLE_SPOTS
        for (n in 0 until spots) {
            val f = (n + 1f) / (spots + 1f) * NEEDLE_SPAN + (1f - NEEDLE_SPAN)
            val t0 = BoughTable.heightAt(idx, f)
            project(rTip * f, a, t0, pa)
            val dr = NEEDLE_RADIUS * size * (1f - NEEDLE_TAPER * f)
            val dt = NEEDLE_DROP * size
            for (side in 0 until 2) {
                val spread = if (side == 0) {
                    0.0
                } else if (n % 2 == 0) {
                    needleSpread
                } else {
                    -needleSpread
                }
                val long = if (side == 0) 1f else NEEDLE_SHORT
                project(rTip * f + dr * long, a + spread, t0 + dt * (NEEDLE_SHORT + 1f - long), pb)
                out.line(pa, pb, color, needleAlpha, dp * NEEDLE_STROKE_DP)
            }
        }
        val depth = snow.bough[idx]
        if (depth > SNOW_MIN) emitBoughSnow(idx, a, rTip, depth, fade, look, out)
    }

    @Suppress("LongParameterList")
    private fun emitBoughSnow(
        idx: Int,
        a: Double,
        rTip: Float,
        depth: Float,
        fade: Float,
        look: TreeLook,
        out: DisplayList,
    ) {
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        val alpha = (SNOW_BOUGH_ALPHA * lineGain * depth * fade * look.gate).coerceIn(0f, 1f)
        val size = BOUGH_SIZE_MIN + (1f - BOUGH_SIZE_MIN) * BoughTable.tipT[idx / BoughTable.PER_WHORL]
        for (s in 0..SEGMENTS) {
            val f = s.toFloat() / SEGMENTS
            project(rTip * f, a, BoughTable.heightAt(idx, f) - SNOW_LIFT * size, bp[s])
        }
        for (s in 0 until SEGMENTS) {
            val width = dp * (SNOW_WIDTH_MIN + SNOW_WIDTH_GAIN * depth) * size * (1f - SNOW_TAPER * s / SEGMENTS)
            out.line(bp[s], bp[s + 1], color, alpha, width)
        }
        val tip = dp * (SNOW_TIP_MIN + SNOW_TIP_GAIN * depth) * size
        out.sprite(bp[SEGMENTS], tip, color, alpha * SNOW_TIP_ALPHA, crisp = false)
    }

    private fun emitClumps(snow: TreeSnow, look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        for (c in 0 until TreeSnow.CLUMPS) {
            val age = snow.clumpAge[c]
            if (age < 0f) continue
            val k = snow.clumpBough[c] / BoughTable.PER_WHORL
            val i = snow.clumpBough[c] % BoughTable.PER_WHORL
            val f = snow.clumpAlong[c]
            val t = (BoughTable.heightAt(snow.clumpBough[c], f) + CLUMP_GRAVITY * age * age).coerceAtMost(groundT)
            project(BoughTable.tipR[snow.clumpBough[c]] * f, BoughTable.angle(k, i), t, pa)
            val life = 1f - age / TreeSnow.CLUMP_LIFE
            val alpha = (CLUMP_ALPHA * life * look.gate).coerceIn(0f, 1f)
            out.sprite(pa, dp * CLUMP_RADIUS_DP, color, alpha, crisp = false)
        }
    }

    companion object {
        /** 0 facing away .. 1 facing us, from a [facing] cosine. */
        fun depth(facing: Double): Double = HALF * (1.0 + facing)

        /** Height of the anchor in tree height units: on the leader tip. */
        const val ANCHOR_T = 0f
        const val BACK_SCALE = 0.8
        const val FADE_BACK = 0.6f
        const val BACK_ALPHA = 0.6f
        const val BODY_ALPHA = 0.4f
        const val BOUGH_ALPHA = 0.55f
        private const val HALF = 0.5f
        private const val BOUGH_POINTS = 4
        private const val SEGMENTS = BOUGH_POINTS - 1
        private const val BODY_SPRITES = 14
        private const val BODY_RADIUS = 0.7f
        private const val LEADER_BASE_T = 0.1f
        private const val LEADER_ALPHA = 0.75f
        private const val LEADER_STROKE_DP = 3f
        private const val BOUGH_SIZE_MIN = 0.55f
        private const val TAPER_BASE = 4.2f
        private const val TAPER_TIP = 1.5f
        private const val TIP_REACH = 1.04f
        private const val TIP_LIFT = 0.014f
        private const val NEEDLE_SPOTS = 6
        private const val BACK_NEEDLE_SPOTS = 3
        private const val NEEDLE_SPAN = 0.85f
        private const val NEEDLE_ALPHA = 0.85f
        private const val NEEDLE_RADIUS = 0.11f
        private const val NEEDLE_TAPER = 0.5f
        private const val NEEDLE_DROP = 0.045f
        private const val NEEDLE_SHORT = 0.5f
        private const val NEEDLE_STROKE_DP = 1.2f
        private const val SNOW_MIN = 0.03f
        private const val SNOW_LIFT = 0.016f
        private const val SNOW_BOUGH_ALPHA = 0.8f
        private const val SNOW_WIDTH_MIN = 1.5f
        private const val SNOW_WIDTH_GAIN = 3.5f
        private const val SNOW_TAPER = 0.4f
        private const val SNOW_TIP_MIN = 2f
        private const val SNOW_TIP_GAIN = 4f
        private const val SNOW_TIP_ALPHA = 0.6f
        private const val CLUMP_GRAVITY = 0.6f
        private const val CLUMP_RADIUS_DP = 3f
        private const val CLUMP_ALPHA = 0.8f
    }
}
