package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.Rng
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HolidayLinesTest {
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

    @Test
    fun `a ballad bar holds a chord from its downbeat even after a push`() {
        val i = JazzChord(0, Quality.Maj7)
        val v = JazzChord(7, Quality.Dom9)
        repeat(20) { seed ->
            val comp = HolidayComp(seed.toLong())
            val hits = ArrayList<CompHit>()
            repeat(40) { bar ->
                val (now, next) = if (bar % 2 == 0) i to v else v to i
                comp.bar(plan(SectionKind.Head, Feel.Ballad, now, next), keyPc = 0, melodyRests = true, hits)
                val held = hits.any { it.step == 0 && it.steps >= STEPS_PER_BAR / 2 }
                assertTrue(held, "seed $seed bar $bar: no chord held from the downbeat")
            }
        }
    }

    @Test
    fun `a walking bass never leaps more than a fifth whatever the changes`() {
        repeat(30) { seed ->
            val bass = HolidayBass(seed.toLong())
            val roots = Rng.stream(seed.toLong(), 99)
            val notes = ArrayList<BassNote>()
            var last: Int? = null
            var chord = JazzChord(0, Quality.Min7)
            repeat(64) { bar ->
                val next = JazzChord(roots.nextInt(12), if (bar % 2 == 0) Quality.Dom9 else Quality.Min7)
                bass.bar(plan(SectionKind.Solo, Feel.Swing, chord, next), keyPc = 0, notes)
                for (n in notes.filter { !it.ghost }) {
                    last?.let { assertTrue(abs(n.pitch - it) <= 7, "seed $seed bar $bar: leapt ${n.pitch - it}") }
                    last = n.pitch
                }
                chord = next
            }
        }
    }

    @Test
    fun `the bass keeps time in two under a drum break so the trio never drops out`() {
        val chord = JazzChord(2, Quality.Min7)
        val plan = plan(SectionKind.Trades, Feel.Swing, chord, JazzChord(7, Quality.Dom9)).apply { barInPhrase = 4 }
        assertTrue(plan.drumBreak)
        repeat(10) { seed ->
            val notes = ArrayList<BassNote>()
            HolidayBass(seed.toLong()).bar(plan, keyPc = 0, notes)
            val onsets = notes.filter { !it.ghost }.map { it.step }
            assertEquals(listOf(0, STEPS_PER_BAR / 2), onsets, "seed $seed")
            assertEquals(chord.rootPc(0), notes.first { it.step == 0 }.pitch.mod(12), "seed $seed: not on the root")
        }
    }

    @Test
    fun `a solo on a busy mesh keeps most of the rests it takes on a quiet one`() {
        val theme = Theme(intArrayOf(0, 3, 6, 9), intArrayOf(2, 2, 2, 2), intArrayOf(0, 1, -1, 2), startRole = 0)
        val plan = plan(SectionKind.Solo, Feel.Swing, JazzChord(2, Quality.Min7), JazzChord(7, Quality.Dom9))
        fun restingBeats(activity: Double): Int {
            var rests = 0
            repeat(20) { seed ->
                val solo = HolidaySolo(Rng.stream(seed.toLong(), 7))
                val notes = ArrayList<MelNote>()
                repeat(40) {
                    notes.clear()
                    solo.bar(plan, keyPc = 0, activity, theme, notes)
                    rests += (0 until BEATS_PER_BAR).count { b ->
                        notes.none { it.step < (b + 1) * STEPS_PER_BEAT && it.step + it.steps > b * STEPS_PER_BEAT }
                    }
                }
            }
            return rests
        }
        val quiet = restingBeats(0.0)
        val busy = restingBeats(1.0)
        assertTrue(busy * 10 >= quiet * 7, "busy $busy resting beats against quiet $quiet")
    }

    @Test
    fun `a tritone sub replaces only a dominant that resolves down a fifth`() {
        var subs = 0
        for (seed in 1L..60L) {
            val form = HolidayForm(seed, pinned = false)
            // A backdoor dominant (bVII7 to I) does not resolve down a fifth: no sub, no altered color.
            val backdoor = form.reharmonize(chart("10:9:4 0:maj7:4"), after = 0, false, Mode.Ionian, tension = 1.0)
            assertTrue(backdoor.none { it.chord.root == 4 }, "seed $seed: subbed a backdoor dominant: $backdoor")
            assertTrue(backdoor.filter { it.chord.root == 10 }.all { it.chord.quality == Quality.Dom9 })
            // A strain-ending V resolves to the next strain's first root, not always to I.
            val toFour = form.reharmonize(chart("7:9:4"), after = 5, false, Mode.Ionian, tension = 1.0)
            assertTrue(toFour.none { it.chord.root == 1 }, "seed $seed: subbed a V that moves to IV: $toFour")
            val toOne = form.reharmonize(chart("7:9:4"), after = 0, false, Mode.Ionian, tension = 1.0)
            if (toOne.any { it.chord.root == 1 && it.chord.quality == Quality.Dom7s11 }) subs++
        }
        assertTrue(subs >= 3, "a V resolving to I took a tritone sub only $subs times in 60")
    }

    @Test
    fun `a split ii sits a fifth above its dominant and never follows a written ii`() {
        var splits = 0
        for (seed in 1L..60L) {
            val form = HolidayForm(seed, pinned = false)
            val written = form.reharmonize(chart("2:m7:4 7:9:4 0:maj7:4"), 0, false, Mode.Ionian, tension = 1.0)
            assertEquals(3, written.size, "seed $seed: split a V that already has its ii: $written")
            val bare = form.reharmonize(chart("9:m7:4 7:9:4 0:maj7:4"), 0, false, Mode.Ionian, tension = 1.0)
            val v = bare.indexOfFirst { it.chord.quality.dominant }
            if (bare.size == 4) {
                splits++
                val ii = bare[v - 1].chord
                val dom = bare[v].chord
                assertEquals(2, ii.root, "seed $seed: ii is not a fifth above its V: $bare")
                val dark = dom.quality == Quality.Dom7b9 || dom.quality == Quality.Altered
                assertEquals(if (dark) Quality.HalfDim else Quality.Min7, ii.quality, "seed $seed: $bare")
                assertEquals(2, bare[v].beats, "seed $seed: split halves uneven: $bare")
            }
        }
        assertTrue(splits >= 3, "only $splits splits in 60")
    }

    @Test
    fun `a solo's chromatic approach lands a half step away on the next triplet`() {
        var approaches = 0
        for (seed in 1L..20L) {
            val form = HolidayForm(seed, pinned = false)
            val solo = HolidaySolo(Rng.stream(seed, 32))
            val theme = HolidayMelody(seed).theme
            val plan = BarPlan()
            val out = ArrayList<MelNote>()
            var pending: Int? = null
            repeat(120) { bar ->
                form.advance(Mode.Ionian, activity = 0.9, tension = 0.5, out = plan)
                out.clear()
                solo.bar(plan, keyPc = 0, activity = 0.9, theme = theme, out = out)
                val notes = out.sortedBy { it.step }
                pending?.let { from ->
                    val first = notes.firstOrNull()
                    assertTrue(first != null, "seed $seed bar $bar: approach across the bar line met an empty bar")
                    assertEquals(0, first.step, "seed $seed bar $bar: approach across the bar line went nowhere")
                    assertEquals(1, abs(first.pitch - from), "seed $seed bar $bar: approach from $from")
                }
                pending = null
                val chromatic = notes.withIndex().filter { (_, n) ->
                    n.steps == 1 &&
                        !plan.chordAtStep(n.step).inScale(0, n.pitch) &&
                        !plan.chordAcross(n.step + 1).inScale(0, n.pitch)
                }
                for ((k, n) in chromatic) {
                    approaches++
                    val next = notes.getOrNull(k + 1)
                    if (next == null) {
                        if (n.step == STEPS_PER_BAR - 1) pending = n.pitch
                        continue
                    }
                    assertEquals(n.step + 1, next.step, "seed $seed bar $bar: approach at ${n.step} led to a rest")
                    assertEquals(
                        1,
                        abs(next.pitch - n.pitch),
                        "seed $seed bar $bar: approach ${n.pitch} to ${next.pitch}",
                    )
                }
            }
        }
        assertTrue(approaches > 20, "only $approaches chromatic approaches")
    }
}
