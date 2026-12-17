package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Mode

/** Which jazz mode the day suggests, and whether a tune in it draws from the minor strains. */
internal object HolidayModes {
    private const val PENTATONIC_THRESHOLD = 0.65
    private const val LEAN_THRESHOLD = 0.35
    private val JAZZ_MODES = listOf(Mode.Aeolian, Mode.Dorian, Mode.Mixolydian, Mode.Ionian, Mode.Lydian)

    /** Warm Ionian, Lydian or Mixolydian by day, velvety Dorian or Aeolian at night; never Phrygian. */
    fun jazzMode(dayMode: Mode, modeLean: Double, pentatonicBias: Double): Mode {
        val base = if (dayMode == Mode.Phrygian) Mode.Dorian else dayMode
        val idx = JAZZ_MODES.indexOf(base)
        return when {
            pentatonicBias >= PENTATONIC_THRESHOLD ->
                if (isMinor(base)) Mode.MinorPentatonic else Mode.MajorPentatonic

            idx < 0 -> base

            else -> {
                val step = when {
                    modeLean > LEAN_THRESHOLD -> 1
                    modeLean < -LEAN_THRESHOLD -> -1
                    else -> 0
                }
                JAZZ_MODES[(idx + step).coerceIn(0, JAZZ_MODES.lastIndex)]
            }
        }
    }

    private val LABELS = Mode.entries.map { m -> m.name.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase() }

    /** The mode's name in words, such as `major pentatonic`. */
    fun label(mode: Mode): String = LABELS[mode.ordinal]

    fun isMinor(mode: Mode): Boolean =
        mode == Mode.Dorian || mode == Mode.Aeolian || mode == Mode.Phrygian || mode == Mode.MinorPentatonic
}
