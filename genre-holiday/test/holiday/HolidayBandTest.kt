package org.meshtastic.aether.holiday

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
        for (b in 0 until BEATS_PER_BAR) beats[b] = bar
        nextDownbeat = next
    }

    @Test
    fun `every comping voicing holds the chord's third and seventh`() {
        for (q in Quality.entries) {
            for (root in 0 until 12) {
                val chord = JazzChord(root, q)
                for (shell in listOf(false, true)) {
                    val v = HolidayComp.voicing(chord, keyPc = 3, prev = intArrayOf(4, 7, 11, 14), shell = shell)
                    val pcs = v.map { it.mod(12) }.toSet()
                    assertTrue(chord.pc(3, Quality.THIRD) in pcs, "$q on $root shell=$shell lost its third: ${v.toList()}")
                    assertTrue(chord.pc(3, Quality.SEVENTH) in pcs, "$q on $root shell=$shell lost its seventh")
                    assertTrue(v.toList().zipWithNext().all { (a, b) -> b > a }, "voicing not stacked upward: ${v.toList()}")
                }
            }
        }
    }

    @Test
    fun `a melody dyad is a third or sixth below`() {
        var found = 0
        for (q in Quality.entries) {
            val chord = JazzChord(5, q)
            for (pitch in 12..31) {
                if (!chord.inScale(0, pitch)) continue
                for (sixth in listOf(false, true)) {
                    val d = HolidayMelody.dyadBelow(chord, 0, pitch, sixth)
                    if (d == MelNote.NO_DYAD) continue
                    found++
                    assertTrue(pitch - d in setOf(3, 4, 8, 9), "$q: dyad ${pitch - d} semitones below $pitch")
                }
            }
        }
        assertTrue(found > 100, "only $found dyads")
    }

    @Test
    fun `a walking bass approaches the next root by a half step or its fifth`() {
        val ii = JazzChord(2, Quality.Min7)
        val v = JazzChord(7, Quality.Dom9)
        repeat(40) { seed ->
            val bass = HolidayBass(seed.toLong())
            val notes = ArrayList<BassNote>()
            bass.bar(plan(SectionKind.Solo, Feel.Swing, ii, v), keyPc = 0, notes)
            val beats = notes.filter { !it.ghost }
            assertEquals(4, beats.size)
            val lastBeat = beats.last().pitch
            val nextRoot = v.rootPc(0)
            val toRoot = (lastBeat - nextRoot).mod(12)
            assertTrue(toRoot == 1 || toRoot == 11 || toRoot == 7, "beat four $lastBeat does not lead to root $nextRoot")
            beats.zipWithNext().forEach { (a, b) ->
                assertTrue(abs(b.pitch - a.pitch) <= 7, "bass leapt ${b.pitch - a.pitch} in seed $seed")
            }
        }
    }

    @Test
    fun `the form plays a whole tune and starts another`() {
        val form = HolidayForm(seed = 5L, pinned = false)
        val plan = BarPlan()
        val kinds = LinkedHashSet<SectionKind>()
        var tuneStarts = 0
        repeat(260) {
            form.advance(minorKey = false, activity = 0.6, tension = 0.3, out = plan)
            kinds += plan.kind
            if (plan.tuneStart) tuneStarts++
        }
        val expected = setOf(
            SectionKind.Intro, SectionKind.Head, SectionKind.Solo,
            SectionKind.HeadOut, SectionKind.Tag, SectionKind.Fermata,
        )
        assertTrue(kinds.containsAll(expected), "visited only $kinds")
        assertTrue(tuneStarts >= 2, "only $tuneStarts tunes in 260 bars")
    }

    @Test
    fun `the changes leave the key and resolve dominants down a fifth`() {
        val form = HolidayForm(seed = 9L, pinned = false)
        val plan = BarPlan()
        val chords = ArrayList<JazzChord>()
        repeat(64) {
            form.advance(minorKey = false, activity = 0.6, tension = 0.5, out = plan)
            for (b in 0 until BEATS_PER_BAR) if (chords.lastOrNull() != plan.chord(b)) chords += plan.chord(b)
        }
        assertTrue(chords.toSet().size >= 6, "only ${chords.toSet()}")
        val diatonicMajor = setOf(0, 2, 4, 5, 7, 9, 11)
        assertTrue(chords.any { it.root !in diatonicMajor }, "no chord outside the key")
        val resolutions = chords.zipWithNext().count { (a, b) ->
            a.quality.dominant && ((a.root - b.root).mod(12) == 7 || (a.root - b.root).mod(12) == 1)
        }
        assertTrue(resolutions >= 4, "only $resolutions dominant resolutions")
    }

    @Test
    fun `different sessions open with different tunes`() {
        val openings = (1L..6L).map { seed ->
            val form = HolidayForm(seed, pinned = true)
            val plan = BarPlan()
            (0 until 8).map {
                form.advance(minorKey = false, activity = 0.5, tension = 0.3, out = plan)
                plan.chord(0)
            }
        }
        assertTrue(openings.toSet().size >= 3, "six sessions share ${openings.toSet().size} openings")
    }

    @Test
    fun `a head melody moves mostly by step with few wide leaps`() {
        var steps = 0
        var leaps = 0
        var moves = 0
        for (seed in 1L..4L) {
            val form = HolidayForm(seed, pinned = true)
            val melody = HolidayMelody(seed)
            val plan = BarPlan()
            val out = ArrayList<MelNote>()
            var prev: Int? = null
            repeat(32) {
                form.advance(minorKey = false, activity = 0.5, tension = 0.3, out = plan)
                if (plan.tuneStart) melody.newTune()
                melody.bar(plan, keyPc = 0, activity = 0.5, out = out)
                for (n in out.sortedBy { it.step }) {
                    assertTrue(n.pitch in 11..31, "head note ${n.pitch} out of range")
                    prev?.let {
                        moves++
                        if (abs(n.pitch - it) <= 2) steps++
                        if (abs(n.pitch - it) >= 10) leaps++
                    }
                    prev = n.pitch
                }
            }
        }
        assertTrue(steps * 10 >= moves * 4, "only $steps of $moves moves are steps")
        assertTrue(leaps * 100 <= moves * 3, "$leaps of $moves moves leap a seventh or more")
    }
}
