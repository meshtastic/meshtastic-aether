package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Where a view puts the sky: a flat frame's pixels ([FlatSky]) or a dome of metres around a viewer ([DomeSky]). */
internal interface Sky {
    /** One scene radius. */
    val unit: Float

    /** One dp of stroke. */
    val dp: Float

    /** No star's core is drawn smaller than this. */
    val minCore: Float

    /** Places the unit-disc point ([x] east, [y] south) into [out]. */
    fun place(x: Double, y: Double, out: Placed)

    /** Places our own node, the anchor, into [out]. */
    fun anchor(out: Placed)

    /** Adds encrypted-traffic haze in this view's space when visible. */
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
}

/** The flat sky: the disc stretched to fill most of the frame, so a wide window shows a wide sky. */
internal class FlatSky : Sky {
    private var cx = 0f
    private var cy = 0f
    private var rx = 0f
    private var ry = 0f

    override var unit = 0f
        private set
    override var dp = 1f
        private set
    override var minCore = 0f
        private set

    fun begin(width: Float, height: Float, dp: Float) {
        cx = width / 2
        cy = height / 2
        rx = width / 2 * FILL
        ry = height / 2 * FILL
        unit = minOf(rx, ry)
        this.dp = dp
        minCore = MIN_CORE_DP * dp
    }

    override fun place(x: Double, y: Double, out: Placed) {
        out.x = (cx + x * rx)
        out.y = (cy + y * ry)
        out.z = 0.0
        out.scale = 1.0
    }

    override fun anchor(out: Placed) = place(0.0, 0.0, out)

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitFlatHaze(scene, light, dim, sat, cx, cy, unit, out)

    private companion object {
        const val FILL = 0.9f
        const val MIN_CORE_DP = 1.2f
    }
}

/**
 * The sky as a dome around a viewer standing on the anchor ([SpatialLayout]'s axes: x east, y up, north at -z): a
 * near star sits high, a far one low toward the horizon, each at its true bearing.
 */
internal class DomeSky : Sky {
    override val unit = SpatialLayout.SIZE_METERS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val minCore = 0f

    override fun place(x: Double, y: Double, out: Placed) {
        val r = hypot(x, y).coerceIn(0.0, 1.0)
        val bearing = atan2(x, -y)
        val elevation = LOW + (HIGH - LOW) * (1 - r)
        val across = RADIUS * cos(elevation)
        out.x = across * sin(bearing)
        out.y = SpatialLayout.EYE_METERS + RADIUS * sin(elevation) - LIFT
        out.z = -across * cos(bearing)
        out.scale = 1.0
    }

    override fun anchor(out: Placed) {
        out.x = 0.0
        out.y = 0.0
        out.z = 0.0
        out.scale = 1.0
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

    private companion object {
        const val RADIUS = 4.0
        const val LOW = 4 * PI / 180
        const val HIGH = 55 * PI / 180
        const val LIFT = 0.3
    }
}
