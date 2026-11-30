package org.meshtastic.aether.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.meshtastic.aether.ambient.AmbientGenre
import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.audio.FrameTime
import org.meshtastic.aether.dub.DubGenre
import org.meshtastic.aether.house.HouseGenre
import org.meshtastic.aether.mesh.DemoMeshSource
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.trance.TranceGenre
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The real genres switched in Demo Mode a minute into the session: the new genre's synth starts on the engine's clock,
 * so its first notes sound once the fade begins rather than a whole session later.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GenreSwitchDemoTest {
    private val base = 1_700_000_000_000L

    private class Sink : AudioSink {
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

    /** The RMS level of the last [seconds] after switching from [from] to [to] at [switchAt] seconds in. */
    private fun levelAfterSwitch(from: MusicGenre, to: MusicGenre, switchAt: Long = 60): Double {
        var rms = 0.0
        runTest {
            val sink = Sink()
            val engine = AmbientEngine(
                DemoMeshSource({ base + currentTime }),
                sink,
                seed = 1L,
                timing = EngineTiming(
                    400,
                    now = { base + currentTime },
                    composerContext = StandardTestDispatcher(testScheduler),
                ),
                EngineOptions(genre = from, pinFormFull = true),
            )
            engine.volume = 1f
            val job = launch { engine.run() }
            val block = FloatArray(2 * 4_800)
            var sum = 0.0
            var count = 0L
            var measuring = false
            val driver = launch {
                while (true) {
                    delay(100)
                    sink.renderer?.render(block, 4_800)
                    sink.frame += 4_800
                    if (measuring) {
                        for (s in block) sum += s.toDouble() * s
                        count += block.size
                    }
                }
            }
            advanceTimeBy(switchAt * 1_000)
            engine.genre = to
            // Past the fade, so only the new genre is left to hear.
            advanceTimeBy(GENRE_FADE_SECONDS.toLong() * 1_000 + 2_000)
            measuring = true
            advanceTimeBy(MEASURE_SECONDS * 1_000)
            rms = sqrt(sum / count.coerceAtLeast(1))
            driver.cancel()
            job.cancel()
        }
        return rms
    }

    private fun assertPlays(from: MusicGenre, to: MusicGenre) {
        val rms = levelAfterSwitch(from, to)
        assertTrue(rms > AUDIBLE_RMS, "${from.id} -> ${to.id}: the new genre is silent after the fade, rms=$rms")
    }

    @Test
    fun `ambient to dub plays dub once the fade ends`() = assertPlays(AmbientGenre, DubGenre)

    @Test
    fun `ambient to trance plays trance once the fade ends`() = assertPlays(AmbientGenre, TranceGenre)

    @Test
    fun `ambient to house plays house once the fade ends`() = assertPlays(AmbientGenre, HouseGenre)

    @Test
    fun `dub to ambient plays ambient once the fade ends`() = assertPlays(DubGenre, AmbientGenre)

    private companion object {
        const val MEASURE_SECONDS = 10L

        // About -60 dBFS: far below any genre at full volume, far above a synth with nothing to play.
        const val AUDIBLE_RMS = 0.001
    }
}
