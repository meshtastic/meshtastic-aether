package org.meshtastic.aether.visual

import org.meshtastic.aether.visual.DisplayList.Companion.alpha
import org.meshtastic.aether.visual.DisplayList.Companion.argb
import org.meshtastic.aether.visual.DisplayList.Companion.blue
import org.meshtastic.aether.visual.DisplayList.Companion.green
import org.meshtastic.aether.visual.DisplayList.Companion.red
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

// The HSV and HSL hexcone: six 60-degree sectors of hue, red at 0, then yellow, green, cyan, blue and magenta.
internal const val HUE_SECTORS = 6.0
internal const val SECTOR_DEG = 60.0
internal const val FULL_TURN_DEG = 360.0
internal const val RED_SECTOR = 0
internal const val YELLOW_SECTOR = 1
internal const val GREEN_SECTOR = 2
internal const val CYAN_SECTOR = 3
internal const val BLUE_SECTOR = 4

/** A channel spread below this is grey, with no hue. */
internal const val GREY_EPSILON = 1e-12

/** The largest 8-bit channel value. */
internal const val CHANNEL_MAX = 255

// Rec. 709 luma weights.
private const val LUMA_RED = 0.2126f
private const val LUMA_GREEN = 0.7152f
private const val LUMA_BLUE = 0.0722f

/** ARGB [c] pulled toward its own grey by [saturation] (1 unchanged, 0 grey). */
fun desaturate(c: Int, saturation: Double): Int {
    if (saturation >= 1.0) return c
    val r = red(c)
    val g = green(c)
    val b = blue(c)
    val grey = LUMA_RED * r + LUMA_GREEN * g + LUMA_BLUE * b
    val k = saturation.toFloat().coerceIn(0f, 1f)
    return argb(grey + (r - grey) * k, grey + (g - grey) * k, grey + (b - grey) * k, alpha(c))
}

/** ARGB [c] with its hue rotated by [hueDeg], saturation scaled by [saturation] and brightness by [value]. */
fun shiftColor(c: Int, hueDeg: Double, saturation: Double, value: Double): Int {
    if (hueDeg == 0.0 && saturation == 1.0 && value == 1.0) return c
    val r = red(c).toDouble()
    val g = green(c).toDouble()
    val b = blue(c).toDouble()
    val hi = max(r, max(g, b))
    val lo = min(r, min(g, b))
    val d = hi - lo
    val h = (hueDegrees(r, g, b, hi, d) + hueDeg).mod(FULL_TURN_DEG)
    val s = (if (hi < GREY_EPSILON) 0.0 else d / hi) * saturation
    val v = hi * value
    val hp = h / SECTOR_DEG
    val chroma = v * s
    val x = chroma * (1 - abs(hp.mod(2.0) - 1))
    val m = v - chroma
    var r1 = 0.0
    var g1 = 0.0
    var b1 = 0.0
    when (hp.toInt()) {
        RED_SECTOR -> {
            r1 = chroma
            g1 = x
        }
        YELLOW_SECTOR -> {
            r1 = x
            g1 = chroma
        }
        GREEN_SECTOR -> {
            g1 = chroma
            b1 = x
        }
        CYAN_SECTOR -> {
            g1 = x
            b1 = chroma
        }
        BLUE_SECTOR -> {
            r1 = x
            b1 = chroma
        }
        else -> {
            r1 = chroma
            b1 = x
        }
    }
    return argb(
        (r1 + m).toFloat().coerceIn(0f, 1f),
        (g1 + m).toFloat().coerceIn(0f, 1f),
        (b1 + m).toFloat().coerceIn(0f, 1f),
        alpha(c),
    )
}

private fun hueDegrees(r: Double, g: Double, b: Double, hi: Double, d: Double): Double = when {
    d < GREY_EPSILON -> 0.0
    hi == r -> ((g - b) / d).mod(HUE_SECTORS)
    hi == g -> (b - r) / d + GREEN_SECTOR
    else -> (r - g) / d + BLUE_SECTOR
} * SECTOR_DEG

private const val TIME_HUE_SWING_DEG = 12.0
private const val DAWN_MINUTE = 360
private const val MINUTES_PER_DAY = 1440.0

/** Degrees of background hue offset by the local time of day: 0 at 06:00 and 18:00, +12 at noon, -12 at midnight. */
fun timeHueOffset(minuteOfDay: Int): Double =
    TIME_HUE_SWING_DEG * sin(2 * PI * (minuteOfDay - DAWN_MINUTE) / MINUTES_PER_DAY)

/** The cool blue a far or MQTT-heard orb is pulled toward. */
private val COOL_TINT = argb(0.55f, 0.70f, 1.0f)

/** ARGB [c] pulled toward a cool blue by [mix] 0..1. */
fun cool(c: Int, mix: Float): Int =
    if (mix <= 0f) {
        c
    } else {
        val r = red(c)
        val g = green(c)
        val b = blue(c)
        argb(
            r + (red(COOL_TINT) - r) * mix,
            g + (green(COOL_TINT) - g) * mix,
            b + (blue(COOL_TINT) - b) * mix,
            alpha(c),
        )
    }

/** ARGB [c] at opacity [alpha] 0..1. */
fun withAlpha(c: Int, alpha: Float): Int = argb(red(c), green(c), blue(c), alpha)

/** The 8-bit channels of ARGB [c]. */
fun rgbOf(c: Int): Rgb =
    Rgb(
        round(red(c) * CHANNEL_MAX).toInt(),
        round(green(c) * CHANNEL_MAX).toInt(),
        round(blue(c) * CHANNEL_MAX).toInt(),
    )
