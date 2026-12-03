package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Flat-screen holiday tree in pixels, centered in the viewport. The bough table is revolved and seen from the side:
 * a bearing lands at the triangle wave of itself so boughs spread evenly across the width, and those facing away draw
 * first and dimmer.
 */
internal class FlatTree : TreeSpace() {
    private val snow = SnowField()
    private val pa = Placed()
    private val pb = Placed()
    private var width = 0f
    private var height = 0f
    private var phase = 0.0

    var cx = 0f
        private set
    var tipY = 0f
        private set
    var treeH = 0f
        private set
    var halfW = 0f
        private set

    override var unit = 0f
        private set
    override var dp = 1f
        private set
    override var minBulb = 0f
        private set
    override val area get() = treeH * halfW
    override val reach get() = halfW
    override val layered = true
    override val needleSpread = 0.0
    override val lineGain = 1f
    override val groundT = (FOOT_SHARE - TIP_SHARE) / (BASE_SHARE - TIP_SHARE)

    fun begin(width: Float, height: Float, dp: Float) {
        this.width = width
        this.height = height
        this.dp = dp
        cx = width * HALF
        tipY = height * TIP_SHARE
        treeH = height * (BASE_SHARE - TIP_SHARE)
        halfW = minOf(width * MAX_HALF_WIDTH_SHARE, treeH * ASPECT_HALF_WIDTH)
        unit = minOf(width, height) * HALF
        minBulb = dp
    }

    override fun turn(spin: Double, sway: Double) {
        phase = SWAY_AMPLITUDE * sin(sway * SWAY_RATE)
    }

    override fun project(rad: Float, angle: Double, t: Float, out: Placed) {
        val u = asin(sin(angle + phase)) * 2.0 / PI
        out.x = cx + rad * halfW * u
        out.y = tipY + t * treeH.toDouble()
        out.z = 0.0
        out.scale = 1.0
    }

    override fun facing(angle: Double): Double = cos(angle + phase)

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitFlatHaze(scene, light, dim, sat, cx, tipY + treeH * HALF, unit, out)

    override fun emitSnow(look: TreeLook, out: DisplayList) {
        if (look.gate <= 0f) return
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        for (i in 0 until SnowField.FLAKE_COUNT) {
            val v = (snow.v0[i] + look.snowSeconds * snow.speed[i]).mod(1.0)
            val sway = sin(look.driftSeconds * SNOW_SWAY_RATE + snow.swayPhase[i]) * SNOW_SWAY_PIXELS * dp
            val x = (snow.u[i] * width + sway).toFloat()
            val y = (v * height).toFloat()
            val radius = maxOf(dp * MIN_FLAKE_DP, unit * snow.size[i])
            out.sprite(x, y, 0f, radius, color, (snow.alpha[i] * look.gate).coerceIn(0f, 1f), crisp = false)
        }
    }

    override fun emitTrunk(look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.TRUNK_COLOR, look.sat)
        val alpha = (TRUNK_ALPHA * look.gate).coerceIn(0f, 1f)
        project(0f, 0.0, TRUNK_TOP_T, pa)
        project(0f, 0.0, groundT, pb)
        val half = halfW * TRUNK_WIDTH
        val x = pa.x.toFloat()
        for (side in 0 until 2) {
            val sx = if (side == 0) x - half else x + half
            out.line(sx, pa.y.toFloat(), 0f, sx, pb.y.toFloat(), 0f, color, alpha, dp * TRUNK_BARK_DP)
        }
        out.line(x, pa.y.toFloat(), 0f, x, pb.y.toFloat(), 0f, color, alpha * TRUNK_FILL, half * 2f)
    }

    override fun emitGround(snow: TreeSnow, look: TreeLook, out: DisplayList) {
        val color = desaturate(TreeProfile.SNOW_COLOR, look.sat)
        val baseY = tipY + groundT * treeH
        val binW = GROUND_SPAN * 2f * halfW / (TreeSnow.GROUND_BINS - 1)
        var px = 0f
        var py = 0f
        for (i in 0 until TreeSnow.GROUND_BINS) {
            val u = (i.toFloat() / (TreeSnow.GROUND_BINS - 1) * 2f - 1f) * GROUND_SPAN
            val d = snow.ground[i]
            val mound = MOUND_BASE + MOUND_GAIN * exp(-(u / MOUND_WIDTH) * (u / MOUND_WIDTH))
            val edge = (1f - kotlin.math.abs(u) / GROUND_SPAN).coerceIn(0f, 1f)
            val h = d * mound * edge * GROUND_HEIGHT * treeH
            val x = cx + u * halfW
            val alpha = (d * look.gate).coerceIn(0f, 1f)
            if (h > MIN_FILL_PX) {
                out.line(x, baseY, 0f, x, baseY - h, 0f, color, alpha * GROUND_FILL_ALPHA, binW)
                val soft = alpha * GROUND_SOFT_ALPHA
                out.sprite(x, baseY - h * HALF, 0f, binW * GROUND_SPRITE, color, soft, crisp = false)
            }
            if (i > 0) out.line(px, py, 0f, x, baseY - h, 0f, color, alpha * GROUND_EDGE_ALPHA, dp * GROUND_EDGE_DP)
            px = x
            py = baseY - h
        }
    }

    private companion object {
        const val HALF = 0.5f
        const val MIN_FILL_PX = 0.5f
        const val TIP_SHARE = 0.14f
        const val BASE_SHARE = 0.86f
        const val FOOT_SHARE = 0.92f
        const val MAX_HALF_WIDTH_SHARE = 0.34f
        const val ASPECT_HALF_WIDTH = 0.44f
        const val SWAY_AMPLITUDE = 0.14
        const val SWAY_RATE = 0.4
        const val SNOW_SWAY_RATE = 0.55
        const val SNOW_SWAY_PIXELS = 12.0
        const val MIN_FLAKE_DP = 1.2f
        const val TRUNK_TOP_T = 0.97f
        const val TRUNK_WIDTH = 0.035f
        const val TRUNK_BARK_DP = 3f
        const val TRUNK_FILL = 0.35f
        const val TRUNK_ALPHA = 0.9f
        const val GROUND_SPAN = 1.15f
        const val GROUND_HEIGHT = 0.05f
        const val MOUND_BASE = 0.55f
        const val MOUND_GAIN = 0.9f
        const val MOUND_WIDTH = 0.25f
        const val GROUND_FILL_ALPHA = 0.25f
        const val GROUND_SOFT_ALPHA = 0.1f
        const val GROUND_SPRITE = 1.2f
        const val GROUND_EDGE_ALPHA = 0.3f
        const val GROUND_EDGE_DP = 1f
    }
}
