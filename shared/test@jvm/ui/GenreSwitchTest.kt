package org.meshtastic.aether.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.audio.FrameTime
import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.MeshSource
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.MusicSynth
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A synth that renders a constant [level] on every channel of [layout]. */
private class LevelSynth(
    private val level: Float,
    override val layout: ChannelLayout = ChannelLayout.Stereo,
) : MusicSynth {
    override var headphones = false
    override val droppedNotes = 0
    var rendered = 0L
    var skipped = 0L

    override fun schedule(output: ComposerOutput) = Unit

    override fun render(out: FloatArray, frames: Int) {
        out.fill(level, 0, layout.channels * frames)
        rendered += frames
    }

    override fun skip(frames: Long) {
        skipped += frames
    }
}

/** A composer that only records what it was told. */
private class RecordingComposer : MusicComposer {
    override var origin: GeoPoint? = null
    val events = ArrayList<MeshEvent>()

    override fun onEvent(e: MeshEvent) {
        events += e
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment) =
        ComposerOutput(emptyList(), emptyList())

    override fun moodSnapshot() = MoodSnapshot.NEUTRAL

    override fun params() = ParamValues.NEUTRAL

    override fun statusAt(nowFrame: Long, moment: LocalMoment) = MusicStatus("C", "Ionian", "1")
}

/** A genre whose synth renders a constant [level], keeping the composers and synths it made. */
private class LevelGenre(override val id: String, private val level: Float) : MusicGenre {
    override val name = id.replaceFirstChar { it.uppercase() }
    override val description = "constant $level"
    val composers = ArrayList<RecordingComposer>()
    val synths = ArrayList<LevelSynth>()

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        RecordingComposer().also { composers += it }

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth =
        LevelSynth(level, layout).also { synths += it }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GenreSwitchTest {
    private val base = 1_700_000_000_000L

    // Equal power: the two gains' squares sum to one all the way across, so the loudness holds through the fade.
    @Test
    fun `a fade keeps equal power and ends on the new synth alone`() {
        val fade = GenreFade(4_800)
        val pair = SynthPair(LevelSynth(1f), LevelSynth(1f))
        val newOnly = SynthPair(LevelSynth(1f), LevelSynth(0f))
        val oldOnly = SynthPair(LevelSynth(0f), LevelSynth(1f))
        val out = FloatArray(2 * 4_800)
        val gIn = FloatArray(4_800)
        val gOut = FloatArray(4_800)
        GenreFade(4_800).render(newOnly, out, 4_800)
        for (i in 0 until 4_800) gIn[i] = out[2 * i]
        GenreFade(4_800).render(oldOnly, out, 4_800)
        for (i in 0 until 4_800) gOut[i] = out[2 * i]
        assertTrue(gIn.first() < 0.01f && gOut.first() > 0.99f, "starts on the old synth")
        for (i in gIn.indices) {
            val power = gIn[i] * gIn[i] + gOut[i] * gOut[i]
            assertTrue(abs(power - 1f) < 1e-3f, "power $power at $i")
        }
        fade.render(pair, out, 4_800)
        assertSame(pair, fade.finished)
        fade.render(pair, out, 100)
        assertEquals(1f, out[0], "after the fade only the new synth sounds")
        val mid = sqrt(0.5f)
        assertTrue(abs(gIn[2_400] - mid) < 1e-3f && abs(gOut[2_400] - mid) < 1e-3f, "both at -3 dB halfway")
    }

    @Test
    fun `a fade mixes the same at any block size`() {
        val whole = FloatArray(2 * 3_000)
        GenreFade(3_000).render(SynthPair(LevelSynth(0.25f), LevelSynth(1f)), whole, 3_000)
        val pieces = FloatArray(2 * 3_000)
        val fade = GenreFade(3_000)
        val pair = SynthPair(LevelSynth(0.25f), LevelSynth(1f))
        val block = FloatArray(2 * 1_000)
        for (k in 0 until 3) {
            fade.render(pair, block, 1_000)
            block.copyInto(pieces, 2 * 1_000 * k)
        }
        for (i in whole.indices) assertTrue(abs(whole[i] - pieces[i]) < 1e-3f, "differs at $i")
    }

    // Regression: a fade written for two channels would mix only the front pair of a surround frame and smear the rest.
    @Test
    fun `a surround fade takes every channel through the same gains`() {
        val layout = ChannelLayout.Surround71
        val n = 2_000
        val out = FloatArray(layout.channels * n)
        GenreFade(
            n.toLong(),
            layout.channels
        ).render(SynthPair(LevelSynth(0.25f, layout), LevelSynth(1f, layout)), out, n)
        val stereo = FloatArray(2 * n)
        GenreFade(n.toLong()).render(SynthPair(LevelSynth(0.25f), LevelSynth(1f)), stereo, n)
        for (i in 0 until n) {
            for (c in 0 until layout.channels) {
                assertEquals(stereo[2 * i], out[layout.channels * i + c], 1e-6f, "frame $i channel $c")
            }
        }
    }

    @Test
    fun `silence still runs a fade to its end`() {
        val fade = GenreFade(1_000)
        val pair = SynthPair(LevelSynth(1f), LevelSynth(1f))
        fade.skip(pair, 600)
        assertNull(fade.finished)
        fade.skip(pair, 600)
        assertSame(pair, fade.finished)
    }

    // Regression: a synth made mid-session counted from frame zero while its notes came on the engine's frame, so a new
    // genre stayed silent for as long as the session had run.
    @Test
    fun `a synth that joins mid-session starts on the engine clock`() {
        val fade = GenreFade(1_000)
        val first = LevelSynth(0f)
        val out = FloatArray(2 * 500)
        val start = SynthPair(first, null)
        fade.render(start, out, 500)
        fade.skip(start, 300)
        fade.render(start, out, 200)
        assertEquals(300L, first.skipped, "the first synth only skips the silence")
        val second = LevelSynth(1f)
        val switched = SynthPair(second, first)
        fade.render(switched, out, 100)
        assertEquals(1_000L, second.skipped, "the new synth skips to the frame the engine has reached")
        assertEquals(300L, first.skipped, "the leaving synth keeps its own clock")
        fade.render(SynthPair(second, null), out, 100)
        assertEquals(1_000L, second.skipped, "dropping the leaving synth does not move the new one")
    }

    @Test
    fun `silence moves both synths of a fade on`() {
        val fade = GenreFade(1_000)
        val active = LevelSynth(1f)
        val fading = LevelSynth(1f)
        val pair = SynthPair(active, fading)
        fade.render(pair, FloatArray(2 * 10), 10)
        val joined = active.skipped
        fade.skip(pair, 400)
        assertEquals(joined + 400, active.skipped)
        assertEquals(400L, fading.skipped)
    }

    // A composer that joins mid-session must know the nodes, but greet none of them as new.
    @Test
    fun `the recall warms a new composer up on what is known`() {
        val recall = MeshRecall()
        recall.onEvent(MeshEvent.Connection(ConnectionState.Connected, base))
        recall.onEvent(MeshEvent.Self(1L, "Home", null, base))
        recall.onEvent(MeshEvent.NodeSeen(2L, "a", null, firstThisSession = true, atMillis = base))
        recall.onEvent(MeshEvent.NodeSeen(3L, "b", null, firstThisSession = true, atMillis = base))
        recall.onEvent(MeshEvent.NodeGone(3L, base))
        recall.onEvent(MeshEvent.Neighbors(2L, listOf(1L), base))
        val c = RecordingComposer()
        recall.replayInto(c, base + 1)
        assertEquals(MeshEvent.Connection(ConnectionState.WarmingUp, base + 1), c.events.first())
        assertEquals(MeshEvent.Connection(ConnectionState.Connected, base + 1), c.events.last())
        val seen = c.events.filterIsInstance<MeshEvent.NodeSeen>()
        assertEquals(listOf(2L), seen.map { it.node })
        assertTrue(seen.none { it.firstThisSession })
        assertEquals(1, c.events.filterIsInstance<MeshEvent.Self>().size)
        assertEquals(1, c.events.filterIsInstance<MeshEvent.Neighbors>().size)
    }

    private class FakeSink : AudioSink {
        override val sampleRate = 48_000
        var renderer: BlockRenderer? = null
        var frame = 0L

        override fun start(renderer: BlockRenderer) {
            this.renderer = renderer
        }

        override fun stop() = Unit

        override fun playbackFrame(): Long = frame

        override fun playbackTimestamp() = FrameTime(frame, frame * 1_000_000_000L / sampleRate)
    }

    private class FlowSource(override val events: Flow<MeshEvent>) : MeshSource

    @Test
    fun `switching genres fades from one to the other and then drops the old one`() = runTest {
        val first = LevelGenre("first", 0f)
        val second = LevelGenre("second", 1f)
        val sink = FakeSink()
        val source = flow {
            emit(MeshEvent.Connection(ConnectionState.Connected, base))
            emit(MeshEvent.NodeSeen(7L, "n", null, firstThisSession = true, atMillis = base))
            awaitCancellation()
        }
        val e = AmbientEngine(
            FlowSource(source),
            sink,
            seed = 1L,
            timing = EngineTiming(
                400,
                now = { base + currentTime },
                composerContext = StandardTestDispatcher(testScheduler)
            ),
            EngineOptions(genre = first),
        )
        e.volume = 1f
        val job = launch { e.run() }
        val block = FloatArray(2 * 4_800)
        val levels = ArrayList<Float>()
        val driver = launch {
            while (true) {
                delay(100)
                sink.renderer?.render(block, 4_800)
                sink.frame += 4_800
                levels += block[2 * 4_799]
            }
        }
        advanceTimeBy(2_000)
        assertEquals("first", e.status.genreId)
        e.headphones = true
        e.genre = second
        advanceTimeBy(1_000)
        assertEquals("second", e.status.genreId)
        assertEquals("Second", e.status.genreName)
        assertTrue(second.synths.single().headphones, "the new synth keeps the headphone mix")
        val replayed = second.composers.single().events.filterIsInstance<MeshEvent.NodeSeen>()
        assertEquals(listOf(7L), replayed.map { it.node }, "the new composer knows the node already heard")
        val firstSynth = first.synths.single()
        advanceTimeBy(GENRE_FADE_SECONDS.toLong() * 1_000 + 1_000)
        val stoppedAt = firstSynth.rendered
        advanceTimeBy(2_000)
        assertEquals(stoppedAt, firstSynth.rendered, "the old synth is no longer rendered")
        val rising = levels.drop(20)
        assertTrue(rising.zipWithNext().all { (a, b) -> b >= a - 1e-4f }, "the level only rises: $rising")
        assertTrue(abs(levels.last() - 1f) < 1e-3f, "ends at the new genre's level")
        assertTrue(levels.count { it > 0.01f && it < 0.99f } >= 60, "the change took several seconds")
        driver.cancel()
        job.cancel()
    }
}
