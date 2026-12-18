package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ComposerTest : ComposerTestBase() {

    @Test
    fun `an hour with zero packets still produces notes and textures`() {
        val run = malletComposer(1L, sr).drive(0, 3600)
        assertTrue(run.notes.size > 50, "only ${run.notes.size} notes")
        assertTrue(run.controls.filterIsInstance<ControlEvent.SetTexture>().size > 100)
        assertTrue(run.notes.any { it.atFrame > 30L * 60 * sr }, "silent after thirty minutes")
        for (n in run.notes) {
            assertTrue(n.pitchHz.isFinite() && n.pitchHz > 0.0)
            assertTrue(n.velocity in 0f..1f && n.reverbSend in 0f..1f && n.brightness in 0f..1f && n.pan in -1f..1f)
            assertTrue(n.durationFrames > 0)
        }
        for (c in run.controls.filterIsInstance<ControlEvent.SetTexture>()) {
            val t = c.texture
            listOf(
                t.brightness,
                t.reverbSize,
                t.reverbWet,
                t.detune,
                t.shimmer,
                t.noise,
            ).forEach { assertTrue(it in 0f..1f) }
            assertTrue(t.layerLevels.values.all { it in 0f..1f })
            assertTrue(t.rootHz.isFinite() && t.rootHz > 0.0)
        }
    }

    @Test
    fun `the autonomous piece plays only bed voices when no packet arrives`() {
        val run = malletComposer(2L, sr).drive(0, 1800)
        assertTrue(run.notes.all { it.voice in setOf(Voice.Drone, Voice.Pad, Voice.Shimmer) })
    }

    @Test
    fun `the same seed events and calls give the same output`() {
        fun go(seed: Long): Run {
            val c = malletComposer(seed, sr)
            val run = c.drive(0, 60)
            for (i in 1L..30L) c.onEvent(heard(i, atMs = t0 + 60_000 + i * 100))
            return c.drive(60L * sr, 60, run)
        }
        val a = go(5L)
        val b = go(5L)
        assertEquals(a.notes, b.notes)
        assertEquals(a.controls, b.controls)
        assertNotEquals(a.notes, go(6L).notes)
    }

    // A sender over its rate limit stays alive and counts toward the mood but must not sound.
    @Test
    fun `limited packets play nothing yet move the mood like the same packets played`() {
        fun go(limited: Boolean): Pair<Run, Double> {
            val c = malletComposer(4L, sr)
            val run = c.drive(0, 60)
            for (i in 0L until 60L) c.onEvent(heard(7L, atMs = t0 + 60_000 + i * 1000).copy(limited = limited))
            c.drive(60L * sr, 60, run)
            return run to c.moodSnapshot().activity
        }
        val (muted, mutedActivity) = go(true)
        val (played, playedActivity) = go(false)
        assertTrue(muted.notes.none { it.node == 7L }, "a limited packet sounded")
        assertTrue(played.notes.any { it.node == 7L })
        assertEquals(playedActivity, mutedActivity)
    }

    @Test
    fun `two hundred packets in one second never exceed the slot cap`() {
        val c = malletComposer(3L, sr)
        c.advance(0, lookahead, moment(0))
        for (i in 0 until 200) c.onEvent(heard(100L + i, atMs = t0 + i * 5L))
        val orn = c.drive(sr / 4L, 12).notes.filter { it.voice in ornamentVoices }
        assertTrue(orn.isNotEmpty())
        assertEquals(Ornaments.SLOT_CAP, maxSounding(orn), "cap should bind in this burst")
    }

    @Test
    fun `each note starts within two seconds of its own packet's arrival and never queues for the next burst`() {
        val c = malletComposer(3L, sr)
        c.advance(0, lookahead, moment(0))
        for (i in 0 until 200) c.onEvent(heard(100L + i, atMs = t0))
        for (i in 0 until 200) c.onEvent(heard(400L + i, atMs = t0 + 3000))
        val orn = c.drive(sr / 4L, 12).notes.filter { it.voice in ornamentVoices }
        val first = orn.filter { it.atFrame < 5L * sr / 2 }
        val second = orn.filter { it.atFrame >= 5L * sr / 2 }
        assertTrue(first.isNotEmpty() && second.isNotEmpty())
        assertTrue(first.all { it.atFrame <= 2L * sr }, "a first burst note started at ${first.maxOf { it.atFrame }}")
        assertTrue(
            second.all { it.atFrame <= 5L * sr },
            "a second burst note started at ${second.maxOf { it.atFrame }}",
        )
    }

    /** Ornament notes of a steady stream, and how long after the call that scheduled it each one starts. */
    private class Stream(val notes: MutableList<NoteEvent> = ArrayList(), val waits: MutableList<Double> = ArrayList())

    private fun Composer.drivePackets(perSecond: Int, seconds: Int, kind: PacketKind, hops: Int? = null): Stream {
        advance(0, lookahead, moment(0))
        val notes = Stream()
        val total = perSecond * seconds
        var n = 0
        var f = step
        while (f < (seconds + 4L) * sr) {
            val until = t0 + f * 1000 / sr
            while (n < total && t0 + n * 1000L / perSecond <= until) {
                onEvent(heard(1000L + n, kind, atMs = t0 + n * 1000L / perSecond, hops = hops))
                n++
            }
            for (note in advance(f, lookahead, moment(f)).notes.filter { it.voice in ornamentVoices }) {
                notes.notes += note
                notes.waits += (note.atFrame - f) / sr.toDouble()
            }
            f += step
        }
        return notes
    }

    @Test
    fun `a slow trickle of packets is not thinned and every packet sounds its note and one echo`() {
        val stream = malletComposer(3L, sr).drivePackets(2, 10, PacketKind.Routing)
        // Only the first few packets meet a quiet mesh and play a 3 to 4 note motif instead of one note.
        assertTrue(stream.notes.size in 2 * 20..2 * 20 + 6 * 3, "${stream.notes.size} notes for 20 packets")
    }

    // Regression: a thinning threshold no LoRa channel can reach (25 a second) never thins.
    @Test
    fun `eight packets a second is thinned to roughly half`() {
        val stream = malletComposer(3L, sr).drivePackets(8, 10, PacketKind.Routing)
        assertTrue(stream.notes.size < 130, "${stream.notes.size} notes for 80 packets of two notes each")
        assertTrue(stream.notes.size > 40, "${stream.notes.size} notes: thinning must keep a sample")
    }

    // A broker's traffic is mostly encrypted; its pitchless breaths must not crowd out the notes.
    @Test
    fun `encrypted packets thin harder than packets with a pitch`() {
        val breaths = malletComposer(3L, sr).drivePackets(8, 10, PacketKind.Encrypted).notes.size
        val notes = malletComposer(3L, sr).drivePackets(8, 10, PacketKind.Routing).notes.size
        assertTrue(breaths * 2 < notes, "$breaths breath notes against $notes routing notes for 80 packets each")
        assertTrue(breaths > 0, "thinning must keep a sample")
    }

    @Test
    fun `a sustained storm is thinned to a sample that keeps sounding every second rather than dropped past a limit`() {
        val stream = malletComposer(3L, sr).drivePackets(100, 10, PacketKind.Routing, hops = 0)
        val notes = stream.notes
        for (second in 1..9) {
            val inSecond = notes.count { it.atFrame in (second * sr.toLong())..((second + 1) * sr.toLong() - 1) }
            assertTrue(inSecond >= 2, "second $second sounded $inSecond notes")
        }
        assertTrue(notes.size < 450, "nothing was thinned: ${notes.size} notes for 1000 packets")
        assertTrue(
            stream.waits.average() < 1.0,
            "notes waited ${stream.waits.average()} s: the slot queue is pinned at its TTL",
        )
    }

    @Test
    fun `thirty packets in a tenth of a second stay at or under the slot cap`() {
        val c = malletComposer(4L, sr)
        c.advance(0, lookahead, moment(0))
        for (i in 0 until 30) c.onEvent(heard(10L + i, atMs = t0 + i * 3L))
        val orn = c.drive(sr / 4L, 8).notes.filter { it.voice in ornamentVoices }
        assertTrue(orn.size > Ornaments.SLOT_CAP)
        assertEquals(Ornaments.SLOT_CAP, maxSounding(orn))
    }

    @Test
    fun `a packet at unknown distance gets one echo while a direct one gets none and a far one two`() {
        fun notesFor(hops: Int?): Int {
            val c = malletComposer(7L, sr)
            c.advance(0, lookahead, moment(0))
            c.onEvent(heard(42L, atMs = t0, hops = hops))
            return c.drive(sr / 4L, 6).notes.count { it.voice in ornamentVoices }
        }
        val motif = Motifs.of(42L).size
        assertEquals(0, notesFor(0) - motif)
        assertEquals(1, notesFor(null) - motif)
        assertEquals(2, notesFor(8) - motif)
    }

    @Test
    fun `a node with no name position SNR or hops sounds at middle distance centre pan and mid velocity`() {
        val c = malletComposer(8L, sr)
        c.advance(0, lookahead, moment(0))
        c.onEvent(heard(77L, snr = null, hops = null))
        val n = c.drive(sr / 4L, 3).notes.first { it.voice == Voice.Mallet }
        assertEquals(0f, n.pan)
        assertEquals(0.425f, n.velocity, 1e-6f)
        assertEquals(0.5f, n.reverbSend, 1e-6f)
        assertTrue(n.pitchHz.isFinite() && n.pitchHz > 0.0)
    }

    @Test
    fun `a direct packet is drier than an unknown one and a far one wetter`() {
        fun sendFor(hops: Int?): Float {
            val c = malletComposer(9L, sr)
            c.advance(0, lookahead, moment(0))
            c.onEvent(heard(5L, hops = hops))
            return c.drive(sr / 4L, 3).notes.first { it.voice == Voice.Mallet }.reverbSend
        }
        assertTrue(sendFor(0) < sendFor(null))
        assertTrue(sendFor(null) < sendFor(7))
    }

    @Test
    fun `encrypted packets give the same pitchless breath whatever the node`() {
        val c = malletComposer(10L, sr)
        c.advance(0, lookahead, moment(0))
        for (node in listOf(1L, 2L, 3L)) c.onEvent(heard(node, PacketKind.Encrypted, atMs = t0 + node * 400))
        val breaths = c.drive(sr / 4L, 6).notes.filter { it.voice == Voice.Breath }
        assertEquals(3, breaths.size)
        assertEquals(setOf(Ornaments.BREATH_HZ), breaths.map { it.pitchHz }.toSet())
    }
}
