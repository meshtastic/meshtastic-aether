package org.meshtastic.aether.fireplace

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertTrue

class FireplaceHearthTest {
    private val sr = 48_000
    private val seconds = 600
    private val rate = FireplacePatterns.CRACKLE_RATE

    private fun crackles(seed: Long = 1L): List<NoteEvent> {
        val notes = ArrayList<NoteEvent>()
        FireplaceHearth(Rng(seed), sr).emit(0L, seconds * sr.toLong(), rate, notes)
        return notes.filter { it.voice == Voice.Clap }.sortedBy { it.atFrame }
    }

    // Chadwick and James 2011: crackle is doubly stochastic. A flat Poisson stream has a count variance equal to its
    // mean (Fano 1), so a hearth that falls back to Poisson fails the clustering bound.
    @Test
    fun `crackle counts per second are overdispersed like a bursty process`() {
        val counts = IntArray(seconds)
        for (n in crackles()) counts[(n.atFrame / sr).toInt()]++
        val mean = counts.average()
        val fano = counts.map { (it - mean) * (it - mean) }.average() / mean
        assertTrue(fano > 2.0, "Fano factor $fano")
    }

    // Design: bursts of 3 to 8 snaps over 50 to 300 ms. A Poisson stream at the same rate puts 1 - e^(-rate * 0.03) of
    // its gaps under 30 ms; a bursty hearth puts at least 10 points more there.
    @Test
    fun `a heavy share of crackle gaps are under thirty milliseconds`() {
        val frames = crackles().map { it.atFrame }
        val gaps = frames.zipWithNext { a, b -> (b - a).toDouble() / sr }
        val short = gaps.count { it < 0.03 }.toDouble() / gaps.size
        val poisson = 1 - exp(-rate * 0.03)
        assertTrue(short > poisson + 0.1, "$short of the gaps are under 30 ms against $poisson for Poisson")
    }

    // Design: a burst is 3 to 8 snaps inside 300 ms, with gaps of about 40 ms. A Poisson stream of n crackles gives
    // n (1 - p) p^2 runs of three or more with gaps under 30 ms, where p = 1 - e^(-rate * 0.03); a bursty hearth gives
    // at least twice that.
    @Test
    fun `bursts of three or more snaps within three hundred milliseconds occur`() {
        val frames = crackles().map { it.atFrame }
        var clusters = 0
        var i = 0
        while (i < frames.size) {
            var j = i
            while (j + 1 < frames.size && frames[j + 1] - frames[j] < 0.03 * sr) j++
            if (j - i + 1 >= 3) clusters++
            i = j + 1
        }
        val p = 1 - exp(-rate * 0.03)
        val poisson = frames.size * (1 - p) * p * p
        assertTrue(clusters >= 2 * poisson, "$clusters clusters of three or more against $poisson for Poisson")
    }

    // Design: about 55% ticks, 33% snaps and 12% pops, told apart by how long the note holds.
    @Test
    fun `crackle classes split about fifty five thirty three and twelve percent`() {
        val notes = crackles()
        val hold = notes.map { it.durationFrames.toDouble() / sr }
        val ticks = hold.count { it <= TICK_MAX_HOLD_SEC }.toDouble() / hold.size
        val pops = hold.count { it > SNAP_MAX_HOLD_SEC }.toDouble() / hold.size
        assertTrue(ticks in 0.49..0.61, "ticks $ticks")
        assertTrue(pops in 0.07..0.17, "pops $pops")
    }

    // Design: crackles spread across the stereo field, not one side.
    @Test
    fun `crackles spread to both sides of the stereo field`() {
        val pans = crackles().map { it.pan }
        assertTrue(pans.count { it < -0.2f }.toDouble() / pans.size > 0.25)
        assertTrue(pans.count { it > 0.2f }.toDouble() / pans.size > 0.25)
    }
}
