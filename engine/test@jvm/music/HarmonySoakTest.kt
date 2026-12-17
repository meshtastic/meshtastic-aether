package org.meshtastic.aether.music

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Progressions are too many chords for the Wasm runner's 30 s limit, so they live in the JVM tests; `HarmonyTest`
 * keeps the tuning, which depends on platform floating point, and the short progression checks for every platform.
 */
class HarmonySoakTest {
    /** [n] + 1 chords as the composer plays them; the placeholder before the first [Harmony.next] never sounds. */
    private fun run(mode: Mode, seed: Long, n: Int): List<Chord> {
        val h = Harmony(seed, mode)
        return List(n + 1) { h.next(mode) }
    }

    private fun assertWithinThreeOctaves(mode: Mode, seed: Long, chord: Chord) {
        chord.voiceSemitones.forEach { assertTrue(it in -5..40, "${mode.name} seed $seed drifted to $it") }
    }

    private fun assertStepsWithinOne(mode: Mode, seed: Long, a: Chord, b: Chord) {
        a.voicing.zip(b.voicing).forEach { (x, y) ->
            assertTrue(abs(x - y) <= 1, "${mode.name} seed $seed moved $x to $y")
        }
    }

    private val diatonic = Mode.entries.filter { it.size == 7 }

    /** [ratio] folded into one octave, 1 <= r < 2. */
    private fun fold(ratio: Double): Double {
        var r = ratio
        while (r >= 2.0) r /= 2.0
        while (r < 1.0) r *= 2.0
        return r
    }

    private fun assertPentatonicStep(mode: Mode, seed: Long, a: Chord, b: Chord) {
        assertTrue(a.rootStep != b.rootStep)
        assertStepsWithinOne(mode, seed, a, b)
        b.voiceSemitones.forEach { assertTrue(it.mod(12) in mode.semitones, "${mode.name} has no $it") }
    }

    private fun assertWolfFree(mode: Mode, chord: Chord, wolves: List<Double>) {
        val r = chord.voiceSemitones.map { chord.ratio(it) }
        for (i in r.indices) {
            for (j in i + 1 until r.size) {
                val interval = fold(maxOf(r[i], r[j]) / minOf(r[i], r[j]))
                assertTrue(
                    wolves.none { abs(interval - it) < 1e-6 },
                    "${mode.name} root ${chord.rootStep} voicing ${chord.voicing} has wolf $interval",
                )
            }
        }
    }

    @Test
    fun `voicing stays within three octaves over a long progression in every mode`() {
        for (mode in Mode.entries) {
            for (seed in 1L..4L) {
                run(mode, seed, 1500).forEach { chord ->
                    assertWithinThreeOctaves(mode, seed, chord)
                }
            }
        }
    }

    @Test
    fun `every voice either holds or moves exactly one scale step over many seeds`() {
        for (mode in Mode.entries) {
            for (seed in 1L..5L) {
                run(mode, seed, 300).zipWithNext().forEach { (a, b) ->
                    assertStepsWithinOne(mode, seed, a, b)
                }
            }
        }
    }

    @Test
    fun `consecutive chords hold a common tone over many seeds`() {
        for (mode in Mode.entries) {
            for (seed in 1L..5L) {
                run(mode, seed, 200).zipWithNext().forEach { (a, b) ->
                    val held = a.voiceSemitones.zip(b.voiceSemitones).count { (x, y) -> x == y }
                    assertTrue(held >= 1, "${mode.name} seed $seed held none")
                }
            }
        }
    }

    // Without a pull home the tonic was one candidate in five or six and the key went unconfirmed for long spans.
    // Ten changes is about one 20-60 minute section at 2-8 minutes a chord.
    @Test
    fun `the tonic chord returns every few changes`() {
        for (mode in Mode.entries.filter { it.size == 7 }) {
            for (seed in 1L..5L) {
                val harmony = Harmony(seed, mode)
                var longest = 0
                var run = 0
                repeat(301) {
                    run = if (harmony.next(mode).rootStep == 0) 0 else run + 1
                    longest = maxOf(longest, run)
                }
                assertTrue(longest <= 10, "${mode.name} seed $seed went $longest chords without the tonic")
            }
        }
    }

    @Test
    fun `every chord tone lies in the mode`() {
        for (mode in Mode.entries) {
            run(mode, 7L, 200).forEach { chord ->
                chord.voiceSemitones.forEach { s -> assertTrue(s.mod(12) in mode.semitones, "${mode.name} has no $s") }
            }
        }
    }

    @Test
    fun `chord roots always carry a perfect fifth so no diminished triad sounds`() {
        for (mode in diatonic) {
            run(mode, 11L, 300).forEach { chord ->
                val root = chord.roleSemitone(0)
                assertEquals(7, (chord.roleSemitone(2) - root).mod(12), "${mode.name} root step ${chord.rootStep}")
            }
        }
    }

    // Regression: the seven note wrap in the voice-leading search found no root in a five note scale and the
    // progression stalled or threw.
    @Test
    fun `a pentatonic progression keeps every voice within one step and every tone in the scale`() {
        for (mode in listOf(Mode.MajorPentatonic, Mode.MinorPentatonic)) {
            for (seed in 1L..5L) {
                run(mode, seed, 300).zipWithNext().forEach { (a, b) -> assertPentatonicStep(mode, seed, a, b) }
            }
        }
    }

    @Test
    fun `suspended voicings appear in diatonic modes and stay wolf free`() {
        val wolves = listOf(40.0 / 27, 27.0 / 20, 32.0 / 27, 27.0 / 16)
        var suspendedCount = 0
        for (mode in listOf(Mode.Ionian, Mode.Dorian, Mode.Lydian, Mode.Mixolydian)) {
            val chords = run(mode, 42L, 200)
            for (chord in chords) {
                val rel = chord.voicing.map { (it - chord.rootStep).mod(7) }.toSet()
                if (2 !in rel) suspendedCount++
                assertWolfFree(mode, chord, wolves)
            }
        }
        assertTrue(suspendedCount > 10, "expected suspended voicings, saw $suspendedCount")
    }
}
