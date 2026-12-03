package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.Rng
import kotlin.math.abs

/**
 * Vince Guaraldi-inspired winter jazz harmony: warm maj9, min9, ii-V-I turnarounds and floating major-7th ballads
 * with smooth voice-leading and look-ahead root awareness for walking upright bass approach tones.
 */
internal class HolidayHarmony(seed: Long) {
    private val rng = Rng.stream(seed, HARMONY_STREAM)

    var current: Chord = Chord(Mode.Ionian, 0, INITIAL_VOICING)
        private set

    private var phrase: IntArray = MAJOR_STANDARDS[0]
    private var phraseStep = 0
    private var started = false

    /** Advances to the next jazz chord in [mode], leading inner voices smoothly in the warm piano mid-register. */
    fun next(mode: Mode): Chord {
        val n = mode.size
        val prev = rescaled(current, n)
        if (!started) {
            started = true
            phrase = pickPhrase(mode)
            phraseStep = 1
            current = Chord(mode, 0, lead(prev.voicing, 0, n))
            return current
        }
        if (phraseStep >= phrase.size) {
            phrase = pickPhrase(mode)
            phraseStep = 0
        }
        val rawRoot = phrase[phraseStep++].mod(n)
        val root = safeRoot(mode, rawRoot, n)
        current = Chord(mode, root, lead(prev.voicing, root, n))
        return current
    }

    /** Semitone above the key root of the upcoming chord's root, so the walking bass can aim its beat-4 approach. */
    fun nextRootSemitone(mode: Mode): Int {
        val n = mode.size
        val nextDegree = if (phraseStep < phrase.size) phrase[phraseStep] else 0
        val root = safeRoot(mode, nextDegree.mod(n), n)
        return mode.semitoneOfStep(root)
    }

    /**
     * Jazz piano left-hand voicing semitones above the key root: warm 3rd-5th-7th-9th (or rootless shell) centered in
     * the piano's cozy mid-register (roughly C3 to G4).
     */
    fun pianoVoicingSemitones(): IntArray {
        val tones = current.voiceSemitones
        val ninth = current.roleSemitone(NINTH_ROLE) + SEMITONES_PER_OCTAVE
        val out = IntArray(tones.size)
        for (i in tones.indices) {
            // Swap the doubled/lowest voice to the color 9th on upper voicings for lush maj9/min9 jazz piano color.
            out[i] = if (i == tones.lastIndex) ninth else tones[i]
        }
        return out
    }

    /** Picks a cozy jazz mode from [dayMode]: warm Ionian/Lydian/Mixolydian by day, velvety Dorian/Aeolian at night. */
    fun jazzMode(dayMode: Mode, modeLean: Double, pentatonicBias: Double): Mode {
        val base = if (dayMode == Mode.Phrygian) Mode.Dorian else dayMode
        val idx = JAZZ_MODES.indexOf(base)
        return when {
            pentatonicBias >= PENTATONIC_THRESHOLD ->
                if (isMinorFamily(dayMode)) Mode.MinorPentatonic else Mode.MajorPentatonic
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

    private fun pickPhrase(mode: Mode): IntArray {
        val bank = when {
            mode.size == PENTATONIC_NOTES -> PENTATONIC_STANDARDS
            isMinorFamily(mode) -> MINOR_STANDARDS
            else -> MAJOR_STANDARDS
        }
        return bank[rng.nextInt(bank.size)]
    }

    private fun isMinorFamily(mode: Mode): Boolean =
        mode == Mode.Dorian || mode == Mode.Aeolian || mode == Mode.Phrygian || mode == Mode.MinorPentatonic

    private fun safeRoot(mode: Mode, root: Int, n: Int): Int {
        if (n != DIATONIC_NOTES) return root
        val fifth = (mode.semitoneOfStep(root + FIFTH_DEGREE) - mode.semitoneOfStep(root)).mod(SEMITONES_PER_OCTAVE)
        return if (fifth == PERFECT_FIFTH_SEMITONES) root else (root + 1).mod(n)
    }

    private fun rescaled(chord: Chord, n: Int): Chord {
        val old = chord.mode.size
        if (old == n) return chord
        fun step(s: Int): Int = kotlin.math.round(s * n / old.toDouble()).toInt()
        return Chord(chord.mode, step(chord.rootStep).mod(n), chord.voicing.map(::step))
    }

    private fun lead(prev: List<Int>, root: Int, n: Int): List<Int> {
        val scale = n / DIATONIC_NOTES.toDouble()
        val reach = n / 2
        val targets = IntArray(VOICES) { (root + 2 * it).mod(n) }
        var best = prev
        var bestCost = Double.MAX_VALUE
        for (perm in PERMUTATIONS) {
            var cost = 0.0
            val out = ArrayList<Int>(VOICES)
            for (i in 0 until VOICES) {
                val t = targets[perm[i]]
                val step = (-reach..reach).map { prev[i] + it }.first { it.mod(n) == t }
                cost += abs(step - prev[i])
                cost += WANDER * maxOf(0.0, abs(step - CENTRE * scale) - BAND * scale)
                out += step
            }
            if (cost < bestCost) {
                bestCost = cost
                best = out
            }
        }
        return best
    }

    private companion object {
        const val HARMONY_STREAM = 1
        const val VOICES = 4
        const val DIATONIC_NOTES = 7
        const val PENTATONIC_NOTES = 5
        const val FIFTH_DEGREE = 4
        const val NINTH_ROLE = 4
        const val SEMITONES_PER_OCTAVE = 12
        const val PERFECT_FIFTH_SEMITONES = 7
        const val CENTRE = 7.5
        const val BAND = 3.5
        const val WANDER = 2.0
        const val PENTATONIC_THRESHOLD = 0.65
        const val LEAN_THRESHOLD = 0.35

        // Warm middle-register jazz piano shell around C3-B3.
        val INITIAL_VOICING = listOf(4, 6, 8, 10)
        val JAZZ_MODES = listOf(Mode.Aeolian, Mode.Dorian, Mode.Mixolydian, Mode.Ionian, Mode.Lydian)

        // Classic Vince Guaraldi / winter jazz standard progressions (0=I, 1=ii, 2=iii, 3=IV, 4=V, 5=vi).
        val MAJOR_STANDARDS = listOf(
            intArrayOf(0, 5, 1, 4, 2, 5, 1, 4), // I - vi - ii - V - iii - vi - ii - V (classic holiday turnaround)
            intArrayOf(0, 3, 0, 3, 1, 4, 0, 4), // floating Imaj9 - IVmaj7 ballad + ii - V - I
            intArrayOf(3, 2, 1, 4, 0, 5, 1, 4), // IV - iii - ii - V - I descending snowfall cadence
            intArrayOf(0, 0, 1, 4, 0, 3, 1, 4), // gentle cozy jazz ballad
        )

        // Candlelit Dorian / minor winter jazz standards.
        val MINOR_STANDARDS = listOf(
            intArrayOf(0, 3, 0, 3, 5, 6, 0, 4), // Dorian i9 - IV13 vamp + cadence
            intArrayOf(0, 5, 3, 4, 0, 2, 3, 4), // warm minor jazz ballad
            intArrayOf(0, 6, 5, 4, 0, 3, 6, 4), // wintry minor turnaround
        )

        val PENTATONIC_STANDARDS = listOf(
            intArrayOf(0, 3, 2, 4, 0, 3, 1, 4),
            intArrayOf(0, 2, 3, 0),
        )

        val PERMUTATIONS: List<IntArray> = buildList {
            fun go(prefix: List<Int>) {
                if (prefix.size == VOICES) {
                    add(prefix.toIntArray())
                } else {
                    for (i in 0 until VOICES) if (i !in prefix) go(prefix + i)
                }
            }
            go(emptyList())
        }
    }
}
