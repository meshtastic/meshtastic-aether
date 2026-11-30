package org.meshtastic.aether.audio

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SinkWatchdogTest {
    // An output that keeps taking audio, however slowly, must never be restarted.
    @Test
    fun `a sink that keeps pulling frames never stalls`() {
        val watchdog = SinkWatchdog(stallMillis = 10_000)
        for (second in 0..60) assertFalse(watchdog.stalled(frames = second * 512L, nowMillis = second * 1_000L))
    }

    // A hung sound card freezes the pulled count: the watchdog fires at the stall time and not a moment before.
    @Test
    fun `a frozen frame count stalls only once the stall time has passed`() {
        val watchdog = SinkWatchdog(stallMillis = 10_000)
        assertFalse(watchdog.stalled(frames = 4_800, nowMillis = 1_000))
        assertFalse(watchdog.stalled(frames = 4_800, nowMillis = 10_999))
        assertTrue(watchdog.stalled(frames = 4_800, nowMillis = 11_000))
    }

    // A sink that never pulls a single frame (an output that failed to start) must still be caught.
    @Test
    fun `a sink that never pulls is caught one stall time after the first look`() {
        val watchdog = SinkWatchdog(stallMillis = 10_000)
        assertFalse(watchdog.stalled(frames = 0, nowMillis = 500))
        assertTrue(watchdog.stalled(frames = 0, nowMillis = 10_500))
    }

    // Progress after a long pause restarts the count rather than leaving the earlier quiet to add up.
    @Test
    fun `progress restarts the count`() {
        val watchdog = SinkWatchdog(stallMillis = 10_000)
        watchdog.stalled(frames = 0, nowMillis = 0)
        assertFalse(watchdog.stalled(frames = 0, nowMillis = 9_000))
        assertFalse(watchdog.stalled(frames = 512, nowMillis = 9_500))
        assertFalse(watchdog.stalled(frames = 512, nowMillis = 19_000))
        assertTrue(watchdog.stalled(frames = 512, nowMillis = 19_500))
    }
}
