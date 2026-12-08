package org.meshtastic.aether.music

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Long progressions are too many chords for the Wasm runner's 30 s limit, so the soaks live in the JVM tests;
 * `HarmonyTest` keeps a short run of each for every platform.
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

    @Test
    fun `voicing stays within three octaves over a long progression in every mode`() {
        for (mode in Mode.entries) for (seed in 1L..4L) run(mode, seed, 1500).forEach { chord ->
            assertWithinThreeOctaves(mode, seed, chord)
        }
    }

    @Test
    fun `every voice either holds or moves exactly one scale step over many seeds`() {
        for (mode in Mode.entries) for (seed in 1L..5L) run(mode, seed, 300).zipWithNext().forEach { (a, b) ->
            assertStepsWithinOne(mode, seed, a, b)
        }
    }

    @Test
    fun `consecutive chords hold a common tone over many seeds`() {
        for (mode in Mode.entries) for (seed in 1L..5L) run(mode, seed, 200).zipWithNext().forEach { (a, b) ->
            val held = a.voiceSemitones.zip(b.voiceSemitones).count { (x, y) -> x == y }
            assertTrue(held >= 1, "${mode.name} seed $seed held none")
        }
    }

    // Without a pull home the tonic was one candidate in five or six and the key went unconfirmed for long spans.
    // Ten changes is about one 20-60 minute section at 2-8 minutes a chord.
    @Test
    fun `the tonic chord returns every few changes`() {
        for (mode in Mode.entries.filter { it.size == 7 }) for (seed in 1L..5L) {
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
