package org.meshtastic.aether.lofi

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LofiComposerTest {
    private val sr = 48_000
    private val tick = sr / 10L
    private val lookahead = sr * 2L / 5

    private fun moment(frame: Long) = LocalMoment(dayOfWeek = 3, minuteOfDay = 1320, epochMillis = frame * 1000L / sr)

    private fun text(from: Long, frame: Long, hops: Int = 0, kind: PacketKind = PacketKind.Text) =
        MeshEvent.PacketHeard(from, kind, 5f, -85, hopsTaken = hops, viaMqtt = false, atMillis = frame * 1000L / sr)

    private fun run(
        composer: LofiComposer,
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

    private fun stepFrames(c: LofiComposer) = sr * 60.0 / (c.currentBpm * 4)

    @Test
    fun `a silent mesh plays the swung broken beat and warm chords`() {
        val composer = LofiComposer(seed = 1L, sampleRate = sr)
        val notes = run(composer, ticks = 300)
        assertEquals(
            setOf(Voice.Kick, Voice.Snare, Voice.HiHatClosed, Voice.Sub, Voice.Pad),
            notes.map { it.voice }.toSet(),
        )
        assertTrue(composer.currentBpm in LofiPatterns.MIN_BPM..LofiPatterns.MAX_BPM)
        assertTrue(notes.all { it.node == null })
    }

    @Test
    fun `a packet sounds on the step its ripple was promised`() {
        val composer = LofiComposer(seed = 5L, sampleRate = sr)
        run(composer, ticks = 37)
        val frame = 37 * tick
        val due = composer.estimateDueFrame(renderedFrames = frame - tick, tickFrames = tick, sampleRate = sr)
        composer.onEvent(text(from = 7L, frame = frame))
        val out = composer.advance(frame, lookahead, moment(frame))
        val hit = out.notes.filter { it.node == 7L }.minOf { it.atFrame }
        assertEquals(due, hit)
        assertTrue(hit - frame <= stepFrames(composer) * 1.3, "hit $hit too far from tick $frame")
    }

    @Test
    fun `a heard node claims a chop that repeats every two bars and fades`() {
        val composer = LofiComposer(seed = 3L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(MeshEvent.NodeSeen(42L, "Node", GeoPoint(40.0, -74.0), false, atMillis = 0L))
        composer.origin = GeoPoint(40.0, -75.0)
        composer.onEvent(text(from = 42L, frame = 10 * tick))
        val notes = run(composer, ticks = 220, from = 10 * tick).filter { it.node == 42L }
        assertTrue(composer.chops.chopOf(42L) != null)
        // Loop chops carry the node's azimuth for surround playback.
        val chopNotes = notes.drop(1)
        assertTrue(chopNotes.size >= 2, "expected repeating chop notes, got ${chopNotes.size}")
        assertTrue(chopNotes.all { it.azimuth.isFinite() }, "chop notes must carry finite azimuth")
        assertTrue(chopNotes.last().velocity < chopNotes.first().velocity, "chop should fade over loops")
    }

    @Test
    fun `a node role picks its family and its hardware picks the voice`() {
        val composer = LofiComposer(seed = 6L, sampleRate = sr)
        run(composer, ticks = 5)
        val voices = (1L..6L).map { n ->
            val seen = MeshEvent.NodeSeen(n, null, null, false, atMillis = 0L, role = "ROUTER", hardware = "HELTEC_V3")
            composer.onEvent(seen)
            composer.onEvent(text(from = n, frame = 5 * tick))
            composer.advance(5 * tick, lookahead, moment(5 * tick))
            composer.chops.chopOf(n)!!.voice
        }
        assertEquals(1, voices.toSet().size, "same role and hardware gave different voices: $voices")
        assertTrue(voices.first() in LofiPatterns.family(NodeKind.Router))
    }

    @Test
    fun `encrypted packets sound as pitchless breath without claiming a chop`() {
        val composer = LofiComposer(seed = 8L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(text(from = 99L, frame = 10 * tick, kind = PacketKind.Encrypted))
        val notes = composer.advance(10 * tick, lookahead, moment(10 * tick)).notes.filter { it.node == 99L }
        assertTrue(notes.isNotEmpty() && notes.all { it.voice == Voice.Breath })
        assertEquals(0, composer.chops.size)
    }

    @Test
    fun `the same seed and events give the same notes`() {
        fun play(): List<NoteEvent> {
            val c = LofiComposer(seed = 9L, sampleRate = sr)
            return run(c, ticks = 200) { frame ->
                if (frame % (7 * tick) == 0L) c.onEvent(text(from = frame / tick, frame = frame))
            }
        }
        assertEquals(play(), play())
    }

    @Test
    fun `the genre registers as lofi with a tempo headline`() {
        assertEquals("lofi", LofiGenre.id)
        assertEquals("Lo-Fi", LofiGenre.name)
        assertFalse(LofiGenre.experimental)
        val composer = LofiGenre.createComposer(
            seed = 3L,
            sampleRate = sr,
            options = ComposerOptions(pinFormFull = true),
        )
        composer.advance(0L, lookahead, moment(0L))
        val status = composer.statusAt(0L, moment(0L))
        assertTrue("BPM" in status.headline, status.headline)
        assertTrue("chops" in status.section, status.section)
    }

    @Test
    fun `the tempo is sent on a beat when the groove starts and each time it changes`() {
        val composer = LofiComposer(seed = 1L, sampleRate = sr)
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
            assertTrue(abs(bars - round(bars)) * sr * 240.0 / a.bpm <= 2.0, "$bars bars apart")
        }
        assertEquals(composer.currentBpm, tempos.last().bpm)
    }
}
