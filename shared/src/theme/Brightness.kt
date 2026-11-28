package org.meshtastic.aether.theme

import kotlin.math.roundToInt

/**
 * The brightness slider, 0 to 1 in 5% stops, run through the three looks: OLED night on the bottom third, Standard in
 * the middle and Projector on the top. Each look sits at the top of its third at full light and dims toward the bottom
 * of it, so a step across a boundary changes little. Every color stays a standards palette value; only the scene's
 * light is scaled (`docs/brand.md`, Looks and brightness).
 */
object Brightness {
    /** The stops between the ends: 21 positions in all. */
    const val STEPS = 19

    /** The stops in each look's third. */
    private const val BAND_STOPS = 7

    /** The light lost on each stop below a look's top. */
    private const val GAIN_PER_STOP = 0.05

    private const val LAST_STOP = STEPS + 1

    /** The stop [level] sits on, 0 to 20. */
    fun stop(level: Float): Int = (level.coerceIn(0f, 1f) * LAST_STOP).roundToInt()

    /** The look in force at [level]. */
    fun look(level: Float): PaletteChoice = when (stop(level) / BAND_STOPS) {
        0 -> PaletteChoice.OledNight
        1 -> PaletteChoice.Standard
        else -> PaletteChoice.Projector
    }

    /** Where [choice] sits on the slider at full light: the top of its third. */
    fun preset(choice: PaletteChoice): Float {
        val band = when (choice) {
            PaletteChoice.OledNight -> 0
            PaletteChoice.Standard -> 1
            PaletteChoice.Projector -> 2
        }
        return ((band + 1) * BAND_STOPS - 1).toFloat() / LAST_STOP
    }

    /** The scene's light at [level]: 1.0 at a look's top stop, 0.7 at its bottom one. */
    fun gain(level: Float): Double {
        val belowTop = BAND_STOPS - 1 - stop(level) % BAND_STOPS
        return 1.0 - belowTop * GAIN_PER_STOP
    }

    /** The palette at [level], or the blacked-out scene: OLED night with no light, so every pixel is off. */
    fun palette(level: Float, blackout: Boolean = false): AmbientPalette =
        if (blackout) PaletteChoice.OledNight.palette.copy(gain = 0.0) else look(level).palette.copy(gain = gain(level))
}
