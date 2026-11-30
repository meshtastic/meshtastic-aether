package org.meshtastic.aether.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

/**
 * The brightness slider, 0 to 1 in 5% stops, and the scene's light at each level. Three key levels carry colors from
 * the standards palette: [DARK] at [BLACK_UNTIL], [MID] at [DEFAULT] and [BRIGHT] at the top. Between two of them the
 * colors blend, so every color stays on the standards neutral ramp. Below [BLACK_UNTIL] the colors hold at [DARK] and
 * only the light falls, to [MIN_GAIN] at the bottom, with the field's lower edge pure black so an OLED pixel there
 * stays off (`docs/brand.md`, Brightness).
 */
object Brightness {
    /** The stops between the ends: 21 positions in all. */
    const val STEPS = 19

    private const val LAST_STOP = STEPS + 1

    /** Where the slider starts with nothing saved: a dark room. */
    const val DEFAULT = 0.65f

    /** Where a fullscreen launch starts with nothing saved: a projector or a lit room wants the top. */
    const val FULLSCREEN = 1f

    /** Up to this level the field's lower edge is pure black and the scene is drawn without dither. */
    const val BLACK_UNTIL = 0.3f

    /** The light at the bottom of the slider, as a share of the light at [BLACK_UNTIL]. */
    private const val MIN_GAIN = 0.7

    /** The stop [level] sits on, 0 to 20. */
    fun stop(level: Float): Int = (level.coerceIn(0f, 1f) * LAST_STOP).roundToInt()

    /** The scene's light at [level], or the blacked-out scene: [DARK] with no light, so every pixel is off. */
    fun light(level: Float, blackout: Boolean = false): SceneLight {
        if (blackout) return DARK.copy(gain = 0.0)
        val l = level.coerceIn(0f, 1f)
        return when {
            l <= BLACK_UNTIL -> DARK.copy(gain = MIN_GAIN + (1 - MIN_GAIN) * l / BLACK_UNTIL)
            l <= DEFAULT -> blend(DARK, MID, (l - BLACK_UNTIL) / (DEFAULT - BLACK_UNTIL))
            else -> blend(MID, BRIGHT, (l - DEFAULT) / (1f - DEFAULT))
        }
    }

    private fun blend(a: SceneLight, b: SceneLight, t: Float): SceneLight = SceneLight(
        backgroundTop = mix(a.backgroundTop, b.backgroundTop, t),
        backgroundBottom = mix(a.backgroundBottom, b.backgroundBottom, t),
        haze = mix(a.haze, b.haze, t),
        edge = mix(a.edge, b.edge, t),
        anchor = mix(a.anchor, b.anchor, t),
        text = mix(a.text, b.text, t),
        dimFloor = a.dimFloor + (b.dimFloor - a.dimFloor) * t,
        keepBlack = false,
    )

    private fun mix(a: Int, b: Int, t: Float): Int = lerp(Color(a), Color(b), t).toArgb()

    /**
     * The bottom of the colors: Neutral 950 over true black (standards section 2 allows pure black in dark mode) and a
     * deep dim at night.
     */
    internal val DARK = SceneLight(
        backgroundTop = Brand.Neutral950.toArgb(),
        backgroundBottom = Color.Black.toArgb(),
        haze = Brand.Neutral400.toArgb(),
        edge = Brand.Neutral400.toArgb(),
        anchor = Brand.Accent.toArgb(),
        text = Brand.Neutral200.toArgb(),
        dimFloor = 0.25,
        keepBlack = true,
    )

    /** The default: Neutral 900 at the top, down to Neutral 950. */
    internal val MID = SceneLight(
        backgroundTop = Brand.Neutral900.toArgb(),
        backgroundBottom = Brand.Neutral950.toArgb(),
        haze = Brand.Neutral100.toArgb(),
        edge = Brand.Neutral300.toArgb(),
        anchor = Brand.Accent.toArgb(),
        text = Brand.Neutral100.toArgb(),
        dimFloor = 0.65,
    )

    /**
     * The top: a brighter field and a high dim floor, since a projector washes a dark picture out and a lit room adds
     * to it.
     */
    internal val BRIGHT = SceneLight(
        backgroundTop = Brand.Primary.toArgb(),
        backgroundBottom = Brand.Neutral900.toArgb(),
        haze = Brand.Neutral100.toArgb(),
        edge = Brand.Neutral200.toArgb(),
        anchor = Brand.Accent.toArgb(),
        text = Brand.Neutral100.toArgb(),
        dimFloor = 0.8,
    )
}
