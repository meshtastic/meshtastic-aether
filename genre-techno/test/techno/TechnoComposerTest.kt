package org.meshtastic.aether.techno

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TechnoComposerTest {
    private val sr = 48_000
    private val lookahead = 24_000L

    private fun moment(epochMs: Long, dayOfWeek: Int = 3, minuteOfDay: Int = 1320): LocalMoment =
        LocalMoment(dayOfWeek, minuteOfDay, epochMs)

    private fun drive(
        composer: TechnoComposer,
        seconds: Int,
        startEpochMs: Long = 0L,
        dayOfWeek: Int = 3,
        minuteOfDay: Int = 1320,
    ): Pair<List<NoteEvent>, List<ControlEvent>> {
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        val stepFrames = sr / 10L
        var frame = 0L
        val end = seconds.toLong() * sr
        while (frame < end) {
            val epoch = startEpochMs + frame * 1000L / sr
            val out = composer.advance(frame, lookahead, moment(epoch, dayOfWeek, minuteOfDay))
            notes += out.notes
            controls += out.controls
            frame += stepFrames
        }
        return notes to controls
    }

    @Test
    fun `zero packets still produce a complete rhythmic groove with kicks hats acid and textures`() {
        val composer = TechnoComposer(seed = 1L, sampleRate = sr, pinFormFull = true)
        val (notes, controls) = drive(composer, seconds = 12)
        val voices = notes.map { it.voice }.toSet()
        assertTrue(Voice.Kick in voices, "missing kick")
        assertTrue(Voice.HiHatClosed in voices || Voice.HiHatOpen in voices, "missing hi-hats")
        assertTrue(Voice.Acid in voices, "missing acid bassline")
        assertTrue(Voice.Sub in voices, "missing sub bass")
        assertTrue(controls.isNotEmpty(), "missing texture controls")
        assertTrue(notes.all { it.pitchHz.isFinite() && it.pitchHz > 0.0 && it.velocity.isFinite() })
    }

    @Test
    fun `same seed and events produce identical notes and controls`() {
        fun runOnce(): Pair<List<NoteEvent>, List<ControlEvent>> {
            val c = TechnoComposer(seed = 42L, sampleRate = sr)
            c.onEvent(MeshEvent.NodeSeen(100L, "Alpha", GeoPoint(40.0, -74.0), firstThisSession = true, atMillis = 100L))
            c.onEvent(MeshEvent.PacketHeard(100L, PacketKind.Text, snr = 6f, rssi = -80, hopsTaken = 1, viaMqtt = false, atMillis = 500L))
            c.onEvent(MeshEvent.PacketHeard(200L, PacketKind.Position, snr = -4f, rssi = -100, hopsTaken = 3, viaMqtt = true, atMillis = 1200L))
            return drive(c, seconds = 8)
        }
        assertEquals(runOnce(), runOnce())
    }

    @Test
    fun `packets during warmup emit no node-tagged triggers`() {
        val composer = TechnoComposer(seed = 5L, sampleRate = sr)
        composer.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, atMillis = 0L))
        for (i in 1..20) {
            composer.onEvent(MeshEvent.NodeSeen(i.toLong(), "N$i", null, firstThisSession = true, atMillis = i * 10L))
            composer.onEvent(MeshEvent.PacketHeard(i.toLong(), PacketKind.Text, snr = 5f, rssi = -85, hopsTaken = 0, viaMqtt = false, atMillis = i * 20L))
        }
        val (notes, _) = drive(composer, seconds = 4)
        assertTrue(notes.none { it.node != null }, "warmup leaked node-tagged notes")
    }

    @Test
    fun `a burst of 200 packets in one second stays bounded and expires old packets`() {
        val composer = TechnoComposer(seed = 9L, sampleRate = sr)
        for (i in 0 until 200) {
            composer.onEvent(
                MeshEvent.PacketHeard(
                    from = (i % 30 + 1).toLong(),
                    kind = PacketKind.Position,
                    snr = 2f,
                    rssi = -90,
                    hopsTaken = 0,
                    viaMqtt = false,
                    atMillis = i * 5L,
                ),
            )
        }
        val (notes, _) = drive(composer, seconds = 6)
        val nodeNotes = notes.filter { it.node != null }
        assertTrue(nodeNotes.isNotEmpty(), "burst produced no mesh notes")
        assertTrue(nodeNotes.size < 120, "burst produced too many mesh notes: ${nodeNotes.size}")
    }

    @Test
    fun `an unknown node with null position SNR and hops plays safely centred at mid velocity`() {
        val composer = TechnoComposer(seed = 11L, sampleRate = sr)
        composer.onEvent(MeshEvent.PacketHeard(999L, PacketKind.Position, snr = null, rssi = null, hopsTaken = null, viaMqtt = false, atMillis = 100L))
        val (notes, _) = drive(composer, seconds = 2)
        val hit = notes.firstOrNull { it.node == 999L && it.voice == Voice.Perc }
        assertTrue(hit != null, "missing hit for unknown node")
        assertEquals(0f, hit.pan, 1e-6f)
        assertEquals(Ornaments.velocityFor(null), hit.velocity, 1e-5f)
    }

    @Test
    fun `text packets emit dub stabs and encrypted packets emit pitchless breaths`() {
        val composer = TechnoComposer(seed = 13L, sampleRate = sr)
        composer.onEvent(MeshEvent.PacketHeard(10L, PacketKind.Text, snr = 8f, rssi = -75, hopsTaken = 0, viaMqtt = false, atMillis = 100L))
        composer.onEvent(MeshEvent.PacketHeard(20L, PacketKind.Encrypted, snr = 0f, rssi = -95, hopsTaken = 0, viaMqtt = false, atMillis = 200L))
        val (notes, _) = drive(composer, seconds = 3)
        assertTrue(notes.any { it.node == 10L && it.voice == Voice.Stab }, "text did not emit Stab")
        val breath = notes.firstOrNull { it.node == 20L && it.voice == Voice.Breath }
        assertTrue(breath != null, "encrypted packet did not emit Breath")
        assertEquals(Ornaments.BREATH_HZ, breath.pitchHz, 1e-6)
    }

    @Test
    fun `day rollover changes key cleanly on a bar boundary and never selects Locrian`() {
        val composer = TechnoComposer(seed = 17L, sampleRate = sr)
        composer.advance(0L, lookahead, LocalMoment(dayOfWeek = 1, minuteOfDay = 23 * 60 + 59, epochMillis = 0L))
        val before = composer.statusAt(0L, LocalMoment(dayOfWeek = 1, minuteOfDay = 23 * 60 + 59, epochMillis = 0L))
        val barFrames = (sr * 60.0 / TechnoPatterns.NEUTRAL_BPM * 4.0).toLong()
        composer.advance(barFrames, lookahead, LocalMoment(dayOfWeek = 2, minuteOfDay = 0, epochMillis = 60_000L))
        val after = composer.statusAt(barFrames, LocalMoment(dayOfWeek = 2, minuteOfDay = 0, epochMillis = 60_000L))
        assertTrue(before.key != after.key, "key did not change across weekday rollover: $before -> $after")
        assertFalse(before.mode.equals("Locrian", ignoreCase = true))
        assertFalse(after.mode.equals("Locrian", ignoreCase = true))
    }

    @Test
    fun `genre factory metadata status headline and due frame quantization are consistent`() {
        assertEquals("techno", TechnoGenre.id)
        assertEquals("Techno", TechnoGenre.name)
        assertTrue(TechnoGenre.description.isNotBlank())
        val composer = TechnoGenre.createComposer(seed = 3L, sampleRate = sr, options = ComposerOptions(pinFormFull = true))
        composer.advance(0L, lookahead, moment(0L))
        val status = composer.statusAt(0L, moment(0L))
        assertTrue("BPM" in status.headline, "headline missing BPM: ${status.headline}")
        assertTrue("bar" in status.section, "section missing bar: ${status.section}")
        val due = composer.estimateDueFrame(renderedFrames = 10_000L, tickFrames = 4_800L, sampleRate = sr)
        assertTrue(due >= 14_800L, "due frame $due before earliest 14800")
    }

    private fun text(from: Long, atMillis: Long) =
        MeshEvent.PacketHeard(from, PacketKind.Text, snr = 5f, rssi = -85, hopsTaken = 0, viaMqtt = false, atMillis = atMillis)

    /** Ticks [composer] every 100 ms for [ticks] ticks from frame zero; returns the next tick's frame. */
    private fun warm(composer: TechnoComposer, ticks: Int): Long {
        var frame = 0L
        repeat(ticks) {
            composer.advance(frame, lookahead, moment(frame * 1000L / sr))
            frame += sr / 10L
        }
        return frame
    }

    // Regression: packets waited for the next unscheduled step, a lookahead after their ripple.
    @Test
    fun `a packet sounds on the step its ripple was promised and not a lookahead later`() {
        val composer = TechnoComposer(seed = 5L, sampleRate = sr, pinFormFull = true)
        val tick = sr / 10L
        val frame = warm(composer, ticks = 37)
        val due = composer.estimateDueFrame(renderedFrames = frame - tick, tickFrames = tick, sampleRate = sr)
        composer.onEvent(text(from = 7L, atMillis = frame * 1000L / sr))
        val out = composer.advance(frame, lookahead, moment(frame * 1000L / sr))
        val hit = out.notes.filter { it.node == 7L }.minOf { it.atFrame }
        assertEquals(due, hit)
        val stepFrames = sr * 60.0 / (composer.currentBpm * 4)
        assertTrue(hit - frame <= stepFrames * 1.1, "hit $hit is more than a step after the tick at $frame")
    }

    @Test
    fun `a burst of packets rolls over the next steps three to a step`() {
        val composer = TechnoComposer(seed = 9L, sampleRate = sr, pinFormFull = true)
        val frame = warm(composer, ticks = 20)
        for (i in 1..7) composer.onEvent(text(from = 1000L + i, atMillis = frame * 1000L / sr))
        val out = composer.advance(frame, lookahead, moment(frame * 1000L / sr))
        val hits = out.notes.filter { it.node != null && it.node!! > 1000L && it.voice == Voice.Stab }
            .groupBy { it.node }.mapValues { (_, n) -> n.minOf { it.atFrame } }
        val byFrame = hits.values.groupingBy { it }.eachCount().entries.sortedBy { it.key }
        assertEquals(listOf(3, 3, 1), byFrame.map { it.value }, "hits per step: $byFrame")
        assertTrue(byFrame.first().key >= frame)
    }
}
