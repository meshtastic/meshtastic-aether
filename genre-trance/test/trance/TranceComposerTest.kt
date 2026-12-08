package org.meshtastic.aether.trance

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranceComposerTest {
    private val sr = 48_000
    private val tick = sr / 10L
    private val lookahead = sr * 2L / 5

    private fun moment(frame: Long) = LocalMoment(dayOfWeek = 3, minuteOfDay = 1320, epochMillis = frame * 1000L / sr)

    private fun text(from: Long, frame: Long, hops: Int = 0, kind: PacketKind = PacketKind.Text) =
        MeshEvent.PacketHeard(from, kind, 5f, -85, hopsTaken = hops, viaMqtt = false, atMillis = frame * 1000L / sr)

    /**
     * Ticks [composer] every 100 ms from [from] for [ticks] ticks, calling [before] ahead of each;
     * returns its notes.
     */
    private fun run(
        composer: TranceComposer,
        ticks: Int,
        from: Long = 0L,
        before: (Long) -> Unit = {},
    ): List<NoteEvent> {
        val notes = ArrayList<NoteEvent>()
        var frame = from
        repeat(ticks) {
            before(frame)
            notes += composer.advance(frame, lookahead, moment(frame)).notes
            frame += tick
        }
        return notes
    }

    private fun stepFrames(c: TranceComposer) = sr * 60.0 / (c.currentBpm * 4)

    /** Six nodes speaking in turn, one packet a second. */
    private fun busy(composer: TranceComposer): (Long) -> Unit = { frame ->
        val i = (frame / tick).toInt()
        if (i % 10 == 0) composer.onEvent(text(from = 1000L + (i / 10) % 6 * 7919L, frame = frame))
    }

    @Test
    fun `a silent mesh stays in the breakdown with only pads and the root`() {
        val composer = TranceComposer(seed = 1L, sampleRate = sr)
        val notes = run(composer, ticks = 300)
        assertEquals(setOf(Voice.Pad, Voice.Sub), notes.map { it.voice }.toSet())
        assertFalse(composer.driving)
        assertTrue(composer.currentBpm in 132.0..140.0)
    }

    @Test
    fun `a busy mesh fills the arp and a snare roll brings in the four on the floor`() {
        val composer = TranceComposer(seed = 2L, sampleRate = sr)
        val notes = run(composer, ticks = 600, before = busy(composer))
        assertTrue(composer.driving, "never left the breakdown with ${composer.arp.size} steps lit")
        val firstKick = notes.filter { it.voice == Voice.Kick }.minOf { it.atFrame }
        val roll = notes.filter { it.voice == Voice.Snare }
        assertTrue(roll.isNotEmpty() && roll.all { it.atFrame < firstKick }, "no snare roll before the drive")
        assertTrue(roll.last().velocity > roll.first().velocity, "the roll does not build")
        val kicks = notes.filter { it.voice == Voice.Kick }.map { it.atFrame }
        // The tempo may move at a phrase, so each gap is a beat at some tempo in range.
        val beats = (sr * 60.0 / 140.0 - 2.0)..(sr * 60.0 / 132.0 + 2.0)
        val gaps = kicks.zipWithNext { a, b -> (b - a).toDouble() }
        assertTrue(gaps.all { it in beats }, "kicks not on every beat: ${gaps.toSet()}")
        val offbeats = kicks.zipWithNext { a, b -> (a + b) / 2.0 }
        val bass = notes.filter { it.voice == Voice.Acid }.map { it.atFrame }.filter { it < kicks.last() }
        assertTrue(bass.isNotEmpty() && bass.all { b -> offbeats.any { abs(b - it) <= 2.0 } }, "bass off the offbeat")
    }

    @Test
    fun `demo mode drives from the first bar`() {
        val composer = TranceComposer(seed = 3L, sampleRate = sr, pinFormFull = true)
        val notes = run(composer, ticks = 20)
        assertTrue(composer.driving)
        assertTrue(notes.any { it.voice == Voice.Kick })
    }

    @Test
    fun `a packet sounds on the step its ripple was promised and not a lookahead later`() {
        val composer = TranceComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 37)
        val frame = 37 * tick
        val due = composer.estimateDueFrame(renderedFrames = frame - tick, tickFrames = tick, sampleRate = sr)
        composer.onEvent(text(from = 7L, frame = frame))
        val out = composer.advance(frame, lookahead, moment(frame))
        val hit = out.notes.filter { it.node == 7L }.minOf { it.atFrame }
        assertEquals(due, hit)
        assertTrue(hit - frame <= stepFrames(composer) * 1.1, "hit $hit is more than a step after the tick at $frame")
    }

    @Test
    fun `a heard node lights one arp step every bar that goes dark once it is quiet`() {
        val composer = TranceComposer(seed = 4L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(text(from = 42L, frame = 10 * tick))
        val step = assertNotNull(composer.arp.stepOf(42L))
        assertEquals(step.slot % 4, step.role)
        val notes = run(composer, ticks = 60, from = 10 * tick).filter { it.node == 42L }
        // Skip the packet hit and its echoes, an octave above the arp.
        val arpHz = notes.minOf { it.pitchHz }
        val hits = notes.filter { it.pitchHz == arpHz }.map { it.atFrame }
        val gaps = hits.zipWithNext { a, b -> ((b - a) / stepFrames(composer)).roundToInt() }.toSet()
        assertEquals(setOf(16), gaps, "arp step gaps in 16ths")
        // One packet is a quiet mesh, so the step outlasts the busy-mesh fade of about 25 s, then goes dark once the
        // longest fade has passed.
        run(composer, ticks = 600, from = 70 * tick)
        assertNotNull(composer.arp.stepOf(42L), "the step faded at the busy-mesh pace on a quiet mesh")
        run(composer, ticks = 2000, from = 670 * tick)
        assertNull(composer.arp.stepOf(42L))
    }

    @Test
    fun `nodes take different arp steps`() {
        val composer = TranceComposer(seed = 6L, sampleRate = sr)
        run(composer, ticks = 5)
        for (n in 1L..20L) composer.onEvent(text(from = n * 7919L, frame = 5 * tick))
        assertEquals(16, composer.arp.size)
        val slots = (1L..20L).mapNotNull { composer.arp.stepOf(it * 7919L)?.slot }
        assertEquals(slots.size, slots.toSet().size, "two nodes share a step: $slots")
    }

    @Test
    fun `a node's role picks its family and its hardware picks the voice`() {
        val composer = TranceComposer(seed = 7L, sampleRate = sr)
        run(composer, ticks = 5)
        val routers = (1L..6L).map { n ->
            val seen = MeshEvent.NodeSeen(n, null, null, false, atMillis = 0L, role = "ROUTER", hardware = "HELTEC_V3")
            composer.onEvent(seen)
            composer.onEvent(text(from = n, frame = 5 * tick))
            assertNotNull(composer.arp.stepOf(n)).voice
        }
        assertEquals(1, routers.toSet().size, "same role and hardware gave different voices: $routers")
        assertTrue(routers.first() in TrancePatterns.family(NodeKind.Router))
    }

    @Test
    fun `the same seed and events give the same notes`() {
        fun play(): List<NoteEvent> {
            val c = TranceComposer(seed = 9L, sampleRate = sr)
            return run(c, ticks = 300, before = busy(c))
        }
        assertEquals(play(), play())
    }

    @Test
    fun `the genre registers as trance with a tempo headline`() {
        assertEquals("trance", TranceGenre.id)
        val options = ComposerOptions(pinFormFull = true)
        val composer = TranceGenre.createComposer(seed = 3L, sampleRate = sr, options = options)
        composer.advance(0L, lookahead, moment(0L))
        val status = composer.statusAt(0L, moment(0L))
        assertTrue("BPM" in status.headline, status.headline)
        assertTrue("drive" in status.section, status.section)
    }

    // MIDI outputs carry the tempo as a tempo meta event and a clock, so it must land on a bar line, once per change.
    @Test
    fun `the tempo is sent on a beat when the groove starts and each time it changes`() {
        val composer = TranceComposer(seed = 1L, sampleRate = sr)
        val tempos = ArrayList<ControlEvent.SetTempo>()
        var frame = 0L
        repeat(1200) {
            val out = composer.advance(frame, lookahead, moment(frame))
            tempos += out.controls.filterIsInstance<ControlEvent.SetTempo>()
            frame += tick
        }
        assertTrue(tempos.isNotEmpty())
        assertTrue(tempos.first().atFrame <= sr, "first tempo at ${tempos.first().atFrame}")
        for ((a, b) in tempos.zipWithNext()) {
            assertTrue(a.bpm != b.bpm && b.atFrame > a.atFrame)
            val bars = (b.atFrame - a.atFrame) / (sr * 240.0 / a.bpm)
            assertTrue(kotlin.math.abs(bars - kotlin.math.round(bars)) * sr * 240.0 / a.bpm <= 2.0, "$bars bars apart")
        }
        assertEquals(composer.currentBpm, tempos.last().bpm)
    }
}
