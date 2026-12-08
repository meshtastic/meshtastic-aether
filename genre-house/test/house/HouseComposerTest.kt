package org.meshtastic.aether.house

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
import kotlin.test.assertTrue

class HouseComposerTest {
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
        composer: HouseComposer,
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

    private fun stepFrames(c: HouseComposer) = sr * 60.0 / (c.currentBpm * 4)

    @Test
    fun `a silent mesh plays only the groove and the pads`() {
        val composer = HouseComposer(seed = 1L, sampleRate = sr)
        val notes = run(composer, ticks = 300)
        assertEquals(
            setOf(Voice.Kick, Voice.HiHatClosed, Voice.Clap, Voice.Acid, Voice.Pad),
            notes.map { it.voice }.toSet(),
        )
        val kicks = notes.filter { it.voice == Voice.Kick }.map { it.atFrame }
        val beat = stepFrames(composer) * 4
        val gaps = kicks.zipWithNext { a, b -> b - a }
        assertTrue(gaps.all { abs(it - beat) <= 2.0 }, "kicks not on every beat: ${gaps.toSet()}")
        assertTrue(composer.currentBpm in 118.0..124.0)
        assertTrue(notes.all { it.node == null })
    }

    @Test
    fun `a packet sounds on the step its ripple was promised and not a lookahead later`() {
        val composer = HouseComposer(seed = 5L, sampleRate = sr)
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
    fun `a packet's note repeats every two bars once and fades`() {
        val composer = HouseComposer(seed = 3L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(text(from = 42L, frame = 10 * tick))
        val notes = run(composer, ticks = 120, from = 10 * tick).filter { it.node == 42L }
        val hz = notes.first().pitchHz
        val repeats = notes.filter { it.pitchHz == hz }
        val gaps = repeats.map { it.atFrame }.zipWithNext { a, b -> ((b - a) / stepFrames(composer)).roundToInt() }
        // The packet's dotted-8th echoes come first, then the loop every 32 16ths.
        assertTrue(gaps.count { it == 32 } >= 2, "loop gaps in 16ths: $gaps")
        assertTrue(gaps.none { it in 4..31 }, "the note repeated inside the loop: $gaps")
        val loopHits = repeats.drop(1 + gaps.indexOfFirst { it == 32 })
        assertTrue(loopHits.zipWithNext().all { (a, b) -> b.velocity < a.velocity }, "the loop does not fade")
    }

    @Test
    fun `a run of packets walks the scale a step or two at a time`() {
        val composer = HouseComposer(seed = 4L, sampleRate = sr)
        run(composer, ticks = 10)
        val degrees = (0 until 12).map { i ->
            val frame = (10L + i * 3) * tick
            composer.onEvent(text(from = 100L + i, frame = frame))
            composer.advance(frame, lookahead, moment(frame))
            composer.melody.noteOf(100L + i)!!.degree
        }
        val moves = degrees.zipWithNext { a, b -> abs(b - a) }
        assertTrue(moves.all { it in 1..2 }, "degrees $degrees")
        assertTrue(degrees.all { it in 0..9 }, "degrees $degrees")
    }

    @Test
    fun `a node's role picks its family and its hardware picks the voice`() {
        val composer = HouseComposer(seed = 6L, sampleRate = sr)
        run(composer, ticks = 5)
        val voices = (1L..6L).map { n ->
            val seen = MeshEvent.NodeSeen(n, null, null, false, atMillis = 0L, role = "ROUTER", hardware = "HELTEC_V3")
            composer.onEvent(seen)
            composer.onEvent(text(from = n, frame = 5 * tick))
            composer.advance(5 * tick, lookahead, moment(5 * tick))
            composer.melody.noteOf(n)!!.voice
        }
        assertEquals(1, voices.toSet().size, "same role and hardware gave different voices: $voices")
        assertTrue(voices.first() in HousePatterns.family(NodeKind.Router))
    }

    @Test
    fun `the same seed and events give the same notes`() {
        fun play(): List<NoteEvent> {
            val c = HouseComposer(seed = 9L, sampleRate = sr)
            return run(c, ticks = 200) { frame ->
                if (frame % (7 * tick) == 0L) c.onEvent(text(from = frame / tick, frame = frame))
            }
        }
        assertEquals(play(), play())
    }

    @Test
    fun `the genre registers as house with a tempo headline`() {
        assertEquals("house", HouseGenre.id)
        assertEquals("Melodic House", HouseGenre.name)
        val options = ComposerOptions(pinFormFull = true)
        val composer = HouseGenre.createComposer(seed = 3L, sampleRate = sr, options = options)
        composer.advance(0L, lookahead, moment(0L))
        val status = composer.statusAt(0L, moment(0L))
        assertTrue("BPM" in status.headline, status.headline)
        assertTrue("melody" in status.section, status.section)
    }

    // MIDI outputs carry the tempo as a tempo meta event and a clock, so it must land on a bar line, once per change.
    @Test
    fun `the tempo is sent on a beat when the groove starts and each time it changes`() {
        val composer = HouseComposer(seed = 1L, sampleRate = sr)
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
