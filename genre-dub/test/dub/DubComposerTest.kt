package org.meshtastic.aether.dub

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DubComposerTest {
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
        composer: DubComposer,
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

    private fun stepFrames(c: DubComposer) = sr * 60.0 / (c.currentBpm * 4)

    @Test
    fun `a silent mesh plays only the soft pulse and the chord bed`() {
        val composer = DubComposer(seed = 1L, sampleRate = sr)
        val notes = run(composer, ticks = 300)
        assertEquals(setOf(Voice.Kick, Voice.Sub, Voice.Pad), notes.map { it.voice }.toSet())
        val kicks = notes.filter { it.voice == Voice.Kick }.map { it.atFrame }
        val gaps = kicks.zipWithNext { a, b -> b - a }
        val beat = stepFrames(composer) * 4
        assertTrue(gaps.all { kotlin.math.abs(it - beat) <= 2.0 }, "kicks not on every beat: ${gaps.toSet()}")
        assertTrue(composer.currentBpm in 108.0..118.0)
        assertTrue(notes.all { it.node == null })
    }

    @Test
    fun `no clap or snare ever plays whatever the mesh sends`() {
        val composer = DubComposer(seed = 2L, sampleRate = sr)
        val kinds = PacketKind.entries
        val notes = run(composer, ticks = 200) { frame ->
            val i = (frame / tick).toInt()
            composer.onEvent(text(from = 100L + i % 7, frame = frame, hops = i % 4, kind = kinds[i % kinds.size]))
        }
        assertFalse(notes.any { it.voice == Voice.Clap || it.voice == Voice.Snare })
    }

    @Test
    fun `a packet sounds on the step its ripple was promised and not a lookahead later`() {
        val composer = DubComposer(seed = 5L, sampleRate = sr)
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
    fun `a heard node keeps a loop of its own length that fades once it goes quiet`() {
        val composer = DubComposer(seed = 3L, sampleRate = sr)
        run(composer, ticks = 10)
        composer.onEvent(text(from = 42L, frame = 10 * tick))
        val loop = composer.loops.loopOf(42L)!!
        val notes = run(composer, ticks = 60, from = 10 * tick).filter { it.node == 42L && it.voice == loop.voice }
        val step = stepFrames(composer)
        val loopHits = notes.drop(1).map { it.atFrame }
        val gaps = loopHits.zipWithNext { a, b -> ((b - a) / step).roundToInt() }.toSet()
        val allowed = if (loop.offsets.size == 2) {
            setOf(loop.length / 2, loop.length - loop.length / 2)
        } else {
            setOf(loop.length)
        }
        assertTrue(gaps.isNotEmpty(), "the loop never repeated")
        assertEquals(allowed, gaps, "gaps in 16ths for a loop of ${loop.length}")
        // One packet is a quiet mesh, so the loop outlasts the busy-mesh fade of about 25 s...
        run(composer, ticks = 900, from = 70 * tick)
        assertNotNull(composer.loops.loopOf(42L), "the loop faded at the busy-mesh pace on a quiet mesh")
        // ...and is gone once the longest fade has passed.
        run(composer, ticks = 1700, from = 970 * tick)
        assertNull(composer.loops.loopOf(42L))
    }

    @Test
    fun `loop lengths differ between nodes so loops phase against each other`() {
        val composer = DubComposer(seed = 4L, sampleRate = sr)
        run(composer, ticks = 5)
        for (n in 1L..10L) composer.onEvent(text(from = n * 7919L, frame = 5 * tick))
        val lengths = (1L..10L).mapNotNull { composer.loops.loopOf(it * 7919L)?.length }.toSet()
        assertTrue(lengths.size >= 3, "loop lengths $lengths")
        assertTrue(lengths.none { it % 4 == 0 && it <= 8 }, "a loop length sits on the beat: $lengths")
    }

    @Test
    fun `a node's role picks its family and its hardware picks the voice`() {
        val composer = DubComposer(seed = 6L, sampleRate = sr)
        run(composer, ticks = 5)
        val routers = (1L..6L).map { n ->
            val seen = MeshEvent.NodeSeen(n, null, null, false, atMillis = 0L, role = "ROUTER", hardware = "HELTEC_V3")
            composer.onEvent(seen)
            composer.onEvent(text(from = n, frame = 5 * tick))
            composer.loops.loopOf(n)!!.voice
        }
        assertEquals(1, routers.toSet().size, "same role and hardware gave different voices: $routers")
        assertTrue(routers.first() in DubPatterns.family(NodeKind.Router))
    }

    @Test
    fun `the same seed and events give the same notes`() {
        fun play(): List<NoteEvent> {
            val c = DubComposer(seed = 9L, sampleRate = sr)
            return run(c, ticks = 120) { frame ->
                if (frame % (7 * tick) == 0L) c.onEvent(text(from = frame / tick, frame = frame))
            }
        }
        assertEquals(play(), play())
    }

    @Test
    fun `the genre registers as dub with a tempo headline`() {
        assertEquals("dub", DubGenre.id)
        val composer = DubGenre.createComposer(
            seed = 3L,
            sampleRate = sr,
            options = ComposerOptions(pinFormFull = true)
        )
        composer.advance(0L, lookahead, moment(0L))
        val status = composer.statusAt(0L, moment(0L))
        assertTrue("BPM" in status.headline, status.headline)
        assertTrue("loops" in status.section, status.section)
    }

    // MIDI outputs carry the tempo as a tempo meta event and a clock, so it must land on a bar line, once per change.
    @Test
    fun `the tempo is sent on a beat when the groove starts and each time it changes`() {
        val composer = DubComposer(seed = 1L, sampleRate = sr)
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
