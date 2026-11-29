package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.MeshEvent
import kotlin.test.Test
import kotlin.test.assertEquals

/** LocalStats deltas; expected shares are hand computed from the counters. */
class LocalSignalsTest {
    private fun stats(
        at: Long,
        uptime: Long,
        rx: Long,
        dupe: Long,
        bad: Long,
        noise: Int? = null,
        online: Int? = null,
        total: Int? = null,
    ) = MeshEvent.Stats(online, total, rx, dupe, bad, noise, uptime, at)

    @Test
    fun `without LocalStats every signal is neutral at zero confidence`() {
        assertEquals(LocalSignals.NEUTRAL, LocalStatsReader().read(HOUR))
    }

    @Test
    fun `the duplicate and bad shares come from the change between two reports`() {
        val r = LocalStatsReader()
        r.onStats(stats(0, 100, rx = 1000, dupe = 300, bad = 10))
        r.onStats(stats(MINUTE, 160, rx = 1100, dupe = 340, bad = 35))
        val s = r.read(MINUTE)
        assertEquals(40.0 / 100.0, s.duplication, 1e-9)
        assertEquals(1.0, s.duplicationConfidence)
        assertEquals(25.0 / 125.0, s.interference, 1e-9)
    }

    // A reboot zeroes the counters: the drop must not read as a negative or a huge share.
    @Test
    fun `a report after a reboot starts a new baseline instead of a share`() {
        val r = LocalStatsReader()
        r.onStats(stats(0, 5000, rx = 100, dupe = 10, bad = 0))
        // Rebooted and already past the old counts: only the uptime shows the counters restarted.
        r.onStats(stats(MINUTE, 30, rx = 400, dupe = 390, bad = 0))
        assertEquals(0.0, r.read(MINUTE).duplicationConfidence)
        r.onStats(stats(2 * MINUTE, 90, rx = 500, dupe = 410, bad = 0))
        assertEquals(20.0 / 100.0, r.read(2 * MINUTE).duplication, 1e-9)
    }

    @Test
    fun `the noise floor spans quiet at minus 120 dBm to loud at minus 90 and joins the bad share`() {
        val r = LocalStatsReader()
        r.onStats(stats(0, 10, rx = 0, dupe = 0, bad = 0, noise = -105))
        assertEquals(0.5, r.read(0).interference, 1e-9)
        assertEquals(1.0, r.read(0).interferenceConfidence)
    }

    @Test
    fun `the online share is the nodes heard lately over the node database`() {
        val r = LocalStatsReader()
        r.onStats(stats(0, 10, rx = 0, dupe = 0, bad = 0, online = 12, total = 48))
        assertEquals(0.25, r.read(0).online, 1e-9)
    }

    @Test
    fun `a report older than two hours is no longer trusted`() {
        val r = LocalStatsReader()
        r.onStats(stats(0, 10, rx = 0, dupe = 0, bad = 0, noise = -100, online = 1, total = 2))
        assertEquals(LocalSignals.NEUTRAL, r.read(2 * HOUR + 1))
    }
}
