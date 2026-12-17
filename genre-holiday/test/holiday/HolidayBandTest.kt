package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Mode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HolidayBandTest {
    private fun plan(kind: SectionKind, feel: Feel, bar: JazzChord, next: JazzChord) = BarPlan().apply {
        this.kind = kind
        this.part = "A1"
        this.feel = feel
        barInPhrase = 1
        for (b in 0 until BEATS_PER_BAR) {
            beats[b] = bar
            nextBeats[b] = next
        }
    }

    /** Bars of a form, with the plan copied out of the reused [BarPlan]. */
    private class Bar(val kind: SectionKind, val part: String, val beats: List<JazzChord>, val next: List<JazzChord>)

    private fun bars(seed: Long, pinned: Boolean, count: Int, mode: Mode = Mode.Ionian): List<Bar> {
        val form = HolidayForm(seed, pinned)
        val plan = BarPlan()
        return (0 until count).map {
            form.advance(mode, activity = 0.6, tension = 0.4, out = plan)
            Bar(plan.kind, plan.part, plan.beats.map { it!! }, plan.nextBeats.map { it!! })
        }
    }

    @Test
    fun `every comping voicing holds the chord's third and seventh`() {
        for (q in Quality.entries) {
            for (root in 0 until 12) {
                val chord = JazzChord(root, q)
                for (shell in listOf(false, true)) {
                    val v = HolidayComp.voicing(chord, keyPc = 3, prev = intArrayOf(4, 7, 11, 14), shell = shell)
                    val pcs = v.map { it.mod(12) }.toSet()
                    assertTrue(
                        chord.pc(3, Quality.THIRD) in pcs,
                        "$q on $root shell=$shell lost its third: ${v.toList()}",
                    )
                    assertTrue(chord.pc(3, Quality.SEVENTH) in pcs, "$q on $root shell=$shell lost its seventh")
                    assertTrue(
                        v.toList().zipWithNext().all { (a, b) -> b > a },
                        "voicing not stacked upward: ${v.toList()}",
                    )
                }
            }
        }
    }

    private fun assertDyadsBelow(q: Quality, pitch: Int, dyads: List<Int>) {
        for (d in dyads) {
            if (d != MelNote.NO_DYAD) assertTrue(pitch - d in setOf(3, 4, 8, 9), "$q: dyad ${pitch - d} below")
        }
    }

    @Test
    fun `a melody dyad is the scale's third below or its sixth below`() {
        for (q in Quality.entries) {
            val chord = JazzChord(5, q)
            for (pitch in 12..31) {
                if (!chord.inScale(0, pitch)) continue
                val third = chord.step(0, pitch, -2)
                val sixth = chord.step(0, pitch, -5)
                val asThird = HolidayMelody.dyadBelow(chord, 0, pitch, sixth = false)
                val asSixth = HolidayMelody.dyadBelow(chord, 0, pitch, sixth = true)
                if (pitch - third in 3..4) assertEquals(third, asThird, "$q at $pitch: third below")
                if (pitch - sixth in 8..9) assertEquals(sixth, asSixth, "$q at $pitch: sixth below")
                assertDyadsBelow(q, pitch, listOf(asThird, asSixth))
            }
        }
    }

    @Test
    fun `a walking bass walks toward the next root and approaches it by a half step or its fifth`() {
        val ii = JazzChord(2, Quality.Min7)
        val v = JazzChord(7, Quality.Dom9)
        repeat(40) { seed ->
            val bass = HolidayBass(seed.toLong())
            val notes = ArrayList<BassNote>()
            bass.bar(plan(SectionKind.Solo, Feel.Swing, ii, v), keyPc = 0, notes)
            val beats = notes.filter { !it.ghost }.map { it.pitch }
            assertEquals(4, beats.size)
            assertTrue(beats[2] != beats[0], "seed $seed: the line fell back to beat one's note: $beats")
            val toRoot = (beats[3] - v.rootPc(0)).mod(12)
            assertTrue(toRoot == 1 || toRoot == 11 || toRoot == 7, "seed $seed: beat four ${beats[3]} misses root G")
            beats.zipWithNext().forEach { (a, b) -> assertTrue(abs(b - a) <= 7, "seed $seed: bass leapt ${b - a}") }
        }
    }

    @Test
    fun `the form plays whole AABA tunes and always knows the next bar's chords`() {
        val played = bars(seed = 5L, pinned = false, count = 300)
        val kinds = played.map { it.kind }.toSet()
        val expected = setOf(
            SectionKind.Intro,
            SectionKind.Head,
            SectionKind.Solo,
            SectionKind.HeadOut,
            SectionKind.Tag,
            SectionKind.Fermata,
        )
        assertTrue(kinds.containsAll(expected), "visited only $kinds")
        val headParts = played.filter { it.kind == SectionKind.Head }.map { it.part }.distinct().take(4)
        assertEquals(listOf("A1", "A2", "B", "A3"), headParts)
        played.zipWithNext().forEachIndexed { i, (a, b) ->
            assertEquals(b.beats, a.next, "bar $i looked ahead to the wrong chords")
        }
        assertTrue(played.count { it.kind == SectionKind.Intro } >= 8, "only one tune in 300 bars")
    }

    @Test
    fun `the changes leave the key and resolve dominants down a fifth`() {
        for (seed in 1L..4L) {
            val chords = ArrayList<JazzChord>()
            for (bar in bars(seed, pinned = false, count = 64)) {
                for (c in bar.beats) if (chords.lastOrNull() != c) chords += c
            }
            assertTrue(chords.toSet().size >= 6, "seed $seed: only ${chords.toSet()}")
            val diatonicMajor = setOf(0, 2, 4, 5, 7, 9, 11)
            assertTrue(chords.any { it.root !in diatonicMajor }, "seed $seed: no chord outside the key")
            val resolutions = chords.zipWithNext().count { (a, b) ->
                a.quality.dominant && ((a.root - b.root).mod(12) == 7 || (a.root - b.root).mod(12) == 1)
            }
            assertTrue(resolutions >= 4, "seed $seed: only $resolutions dominant resolutions")
        }
    }

    @Test
    fun `different sessions open with different music`() {
        for (pinned in listOf(false, true)) {
            val openings = (1L..6L).map { seed -> bars(seed, pinned, count = 8).flatMap { it.beats } }
            assertTrue(
                openings.toSet().size >= 3,
                "pinned=$pinned: six sessions share ${openings.toSet().size} openings",
            )
        }
    }

    @Test
    fun `a head melody leans on chord tones of the chord sounding`() {
        var strong = 0
        for (seed in 1L..4L) {
            val form = HolidayForm(seed, pinned = true)
            val melody = HolidayMelody(seed)
            val plan = BarPlan()
            val out = ArrayList<MelNote>()
            repeat(32) {
                form.advance(Mode.Ionian, activity = 0.5, tension = 0.5, out = plan)
                if (plan.tuneStart) melody.newTune()
                melody.bar(plan, keyPc = 0, activity = 0.5, out = out)
                for (n in out.filter { it.step % 6 == 0 }) {
                    strong++
                    val chord = plan.chordAtStep(n.step)
                    assertTrue(chord.isChordTone(0, n.pitch), "seed $seed: ${n.pitch} on ${n.step} is not in $chord")
                    assertTrue(n.pitch in 11..31, "head note ${n.pitch} out of range")
                }
            }
        }
        assertTrue(strong > 40, "only $strong strong-beat notes")
    }

    @Test
    fun `a head melody keeps its contour without octave jumps`() {
        for (seed in 1L..4L) {
            val form = HolidayForm(seed, pinned = true)
            val melody = HolidayMelody(seed)
            val plan = BarPlan()
            val out = ArrayList<MelNote>()
            var prev: Int? = null
            repeat(32) {
                form.advance(Mode.Ionian, activity = 0.5, tension = 0.5, out = plan)
                if (plan.tuneStart) melody.newTune()
                melody.bar(plan, keyPc = 0, activity = 0.5, out = out)
                if (plan.barInPhrase % 2 == 0) prev = null
                for (n in out.sortedBy { it.step }) {
                    prev?.let { assertTrue(abs(n.pitch - it) < 10, "seed $seed: leap of ${n.pitch - it} in a phrase") }
                    prev = n.pitch
                }
            }
        }
    }

    @Test
    fun `a tune's tag ends the melody on the key's root`() {
        for (seed in 1L..3L) {
            val form = HolidayForm(seed, pinned = false)
            val melody = HolidayMelody(seed)
            val plan = BarPlan()
            val out = ArrayList<MelNote>()
            var last: MelNote? = null
            var tags = 0
            repeat(200) {
                form.advance(Mode.Ionian, activity = 0.6, tension = 0.4, out = plan)
                if (plan.tuneStart) melody.newTune()
                melody.bar(plan, keyPc = 2, activity = 0.6, out = out)
                if (plan.kind == SectionKind.Tag) out.maxByOrNull { it.step }?.let { last = it }
                val ended = last
                if (plan.kind == SectionKind.Fermata && ended != null) {
                    assertEquals(2, ended.pitch.mod(12), "seed $seed: the tag ended on ${ended.pitch}")
                    last = null
                    tags++
                }
            }
            assertTrue(tags >= 1, "seed $seed: no tag in 200 bars")
        }
    }
}
