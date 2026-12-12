package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.TAU
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Three-dimensional holiday tree standing on the floor due north ahead of the viewer in AR/XR space, turning slowly
 * and surrounded by falling snow. Every point stays on or above the floor and inside [SpatialLayout.REACH_METERS].
 */
internal class SpatialTree : TreeSpace() {
    private val snow = SnowField()
    private var spin = 0.0

    override val unit = SpatialLayout.SIZE_METERS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val minBulb = SpatialLayout.METERS_PER_DP.toFloat()
    override val area = (TREE_H_M * MAX_RADIUS_M).toFloat()
    override val reach = MAX_RADIUS_M.toFloat()
    override val layered = false
    override val needleSpread = NEEDLE_SPREAD
    override val lineGain = LINE_GAIN
    override val poolGain = POOL_GAIN
    override val groundT = ((TIP_Y_M - GROUND_Y_M) / TREE_H_M).toFloat()

    override fun turn(spin: Double, sway: Double) {
        this.spin = spin
    }

    override fun project(rad: Float, angle: Double, t: Float, out: Placed) {
        val theta = angle + spin
        val r = rad * reach
        out.x = r * sin(theta)
        out.y = TIP_Y_M - t * TREE_H_M
        out.z = CENTER_Z_M - r * cos(theta)
        out.scale = 1.0
    }

    override fun facing(angle: Double): Double = cos(angle + spin)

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

    override fun emitSnow(look: TreeLook, out: DisplayList) {
        if (look.gate <= 0f) return
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        for (i in 0 until SnowField.FLAKE_COUNT) {
            val fall = (snow.v0[i] + look.snowSeconds * snow.speed[i]).mod(1.0)
            val y = (SNOW_TOP_M - fall * SNOW_SPAN_M).toFloat()
            val sway = sin(look.driftSeconds * SNOW_SWAY_RATE + snow.swayPhase[i]) * SNOW_ANGLE_SWAY
            val theta = snow.u[i] * TAU + sway
            val r = SNOW_MIN_R_M + (SNOW_MAX_R_M - SNOW_MIN_R_M) * snow.depth[i]
            val x = (r * sin(theta)).toFloat()
            val z = (-r * cos(theta)).toFloat()
            if (!SpatialLayout.inReach(x, y, z)) continue
            val radius = unit * snow.size[i] * SPATIAL_FLAKE_SCALE
            out.sprite(x, y, z, radius, color, (snow.alpha[i] * look.gate).coerceIn(0f, 1f), crisp = false)
        }
    }

    override fun emitTrunk(look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.TRUNK_COLOR, look.sat)
        val alpha = (TRUNK_ALPHA * look.gate).coerceIn(0f, 1f)
        val z = CENTER_Z_M.toFloat()
        out.line(0f, TRUNK_TOP_M, z, 0f, GROUND_Y_M.toFloat(), z, color, alpha, reach * TRUNK_WIDTH)
    }

    override fun emitGround(snow: TreeSnow, look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        for (n in 0 until LUMPS) {
            val h = Rng.mix(LUMP_SALT + n)
            val bin = n % TreeSnow.GROUND_BINS
            val d = snow.ground[bin]
            val a = (bin + SceneModel.unit(h)) * (TAU / TreeSnow.GROUND_BINS)
            val r = LUMP_MIN_R_M + (LUMP_MAX_R_M - LUMP_MIN_R_M) * SceneModel.unit(Rng.mix(h + 1L)).pow(LUMP_SPREAD)
            val size = LUMP_MIN_M + LUMP_SPAN_M * SceneModel.unit(Rng.mix(h + 2L)).toFloat()
            val x = (r * sin(a)).toFloat()
            val z = (CENTER_Z_M - r * cos(a)).toFloat()
            val y = (GROUND_Y_M + d * size * LUMP_HEIGHT).toFloat()
            out.sprite(x, y, z, size * d, color, (d * look.gate * LUMP_ALPHA).coerceIn(0f, 1f), crisp = true)
        }
    }

    companion object {
        const val NEEDLE_SPREAD = 0.3
        const val LINE_GAIN = 0.55f
        const val POOL_GAIN = 0.3f
        const val CENTER_Z_M = -2.5
        const val TIP_Y_M = 2.6
        const val TREE_H_M = 2.3
        const val MAX_RADIUS_M = 0.92
        const val GROUND_Y_M = 0.04
        const val TRUNK_TOP_M = 0.45f
        const val TRUNK_WIDTH = 0.2f
        const val TRUNK_ALPHA = 0.7f
        const val LUMPS = 160
        const val LUMP_SALT = 7600L
        const val LUMP_MIN_R_M = 0.2
        const val LUMP_MAX_R_M = 1.5
        const val LUMP_SPREAD = 0.7
        const val LUMP_MIN_M = 0.012f
        const val LUMP_SPAN_M = 0.03f
        const val LUMP_HEIGHT = 0.5f
        const val LUMP_ALPHA = 0.7f
        const val SNOW_TOP_M = 3.2
        const val SNOW_SPAN_M = 3.0
        const val SNOW_MIN_R_M = 1.0
        const val SNOW_MAX_R_M = 3.6
        const val SNOW_SWAY_RATE = 0.45
        const val SNOW_ANGLE_SWAY = 0.08
        const val SPATIAL_FLAKE_SCALE = 1.6f
    }
}
