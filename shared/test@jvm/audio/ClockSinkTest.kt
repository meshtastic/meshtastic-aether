package org.meshtastic.aether.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClockSinkTest {
    private var nanos = 5_000_000_000L
    private var rendered = 0L
    private val renderer = BlockRenderer { _, frames -> rendered += frames }

    private fun sink(rate: Int = 48_000) = ClockSink(rate, aheadMillis = 250, nanos = { nanos }, ownThread = false)

    @Test
    fun `the playback frame counts wall time from start in frames`() {
        val s = sink()
        assertEquals(0L, s.playbackFrame())
        assertNull(s.playbackTimestamp())
        s.start(renderer)
        assertEquals(0L, s.playbackFrame())
        nanos += 1_500_000_000L
        assertEquals(72_000L, s.playbackFrame())
        val t = s.playbackTimestamp()!!
        assertEquals(72_000L, t.frame)
        assertEquals(nanos, t.nanos)
    }

    // Regression guard: frames as nanoseconds times the rate overflow a Long after about two days at 48 kHz.
    @Test
    fun `a week of playing counts frames without overflow`() {
        val s = sink()
        s.start(renderer)
        val week = 7L * 24 * 3600
        nanos += week * 1_000_000_000L + 500_000_000L
        assertEquals(week * 48_000 + 24_000, s.playbackFrame())
    }

    // The engine schedules from the frames rendered; they must lead playback by the buffer, as a sound card's do.
    @Test
    fun `fill keeps the renderer a quarter second ahead in whole blocks`() {
        val s = sink()
        s.start(renderer)
        s.fill()
        assertTrue(rendered >= 12_000, "rendered $rendered")
        assertTrue(rendered < 12_000 + PUMP_BLOCK_FRAMES)
        assertEquals(0L, rendered % PUMP_BLOCK_FRAMES)
        nanos += 1_000_000_000L
        s.fill()
        assertTrue(rendered >= 60_000 && rendered < 60_000 + PUMP_BLOCK_FRAMES, "rendered $rendered")
    }

    @Test
    fun `a stopped sink reads frame zero again`() {
        val s = sink()
        s.start(renderer)
        nanos += 1_000_000_000L
        s.stop()
        assertEquals(0L, s.playbackFrame())
        assertNull(s.playbackTimestamp())
    }
}
