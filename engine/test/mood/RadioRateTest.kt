package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.MeshEvent
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadioRateTest {
    private fun stats(rx: Long, dupe: Long, uptime: Long, at: Long) =
        MeshEvent.Stats(null, null, rx, dupe, 0, null, uptime, at)

    private val activityScale = ln(1.0 + 20.0)

    @Test
    fun `the first report seeds the activity from the unique packets since boot`() {
        // 3514 unique packets in 61 h is 0.96 a minute; each is heard 4.4 times, so rx counts 15462 copies.
        val m = MeshMood()
        m.onEvent(stats(rx = 15_462, dupe = 11_948, uptime = 219_600, at = 0))
        val s = m.advance(0)
        assertEquals(ln(1.0 + 0.96) / activityScale, s.activity, 2e-3)
        assertEquals(1.0, s.activityConfidence, 1e-9)
    }

    @Test
    fun `a short uptime seeds with low confidence`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 10, dupe = 0, uptime = 600, at = 0))
        val s = m.advance(0)
        assertEquals(ln(2.0) / activityScale, s.activity, 1e-9)
        assertEquals(600.0 / 1800.0, s.activityConfidence, 1e-9)
    }

    @Test
    fun `a later report reads the live rate from the change in the counters`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 600, dupe = 0, uptime = 36_000, at = 0))
        m.advance(0)
        // 300 more packets over 1800 s of uptime is 10 a minute.
        m.onEvent(stats(rx = 900, dupe = 0, uptime = 37_800, at = 1_800_000))
        assertEquals(ln(11.0) / activityScale, m.advance(1_800_000).activity, 1e-9)
    }

    @Test
    fun `an uptime reset is read as a new baseline and never a negative rate`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 36_000, dupe = 0, uptime = 36_000, at = 0))
        m.onEvent(stats(rx = 0, dupe = 0, uptime = 0, at = 60_000))
        // 5 packets in the 20 s after the reboot is 15 a minute.
        m.onEvent(stats(rx = 5, dupe = 0, uptime = 20, at = 80_000))
        val s = m.advance(80_000)
        assertEquals(ln(16.0) / activityScale, s.activity, 1e-9)
        assertTrue(s.allFinite())
    }

    @Test
    fun `a settled phone pace of 20 a minute and a radio rate of 10 read as 15`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 6_000, dupe = 0, uptime = 36_000, at = 0))
        val end = 30 * MINUTE
        for (at in 0L..end step 3_000L) m.onEvent(packet(1L + at % 5, at))
        assertEquals(ln(16.0) / activityScale, m.advance(end).activity, 5e-3)
    }

    @Test
    fun `the first packets after the seed do not pull the activity down`() {
        // The radio's mean is one packet a minute and the phone then hears exactly that.
        val m = MeshMood()
        m.onEvent(stats(rx = 600, dupe = 0, uptime = 36_000, at = 0))
        val seeded = m.advance(0).activity
        for (i in 1..4) {
            m.onEvent(packet(i.toLong(), i * MINUTE))
            assertEquals(seeded, m.advance(i * MINUTE).activity, 0.03, "at packet $i")
            assertEquals(seeded, m.advance(i * MINUTE + 59_000).activity, 0.03, "before packet ${i + 1}")
        }
    }

    @Test
    fun `a lull reads quiet while the radio's average stays busy`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 12_000, dupe = 0, uptime = 36_000, at = 0))
        for (at in 0L..5 * MINUTE step 3_000L) m.onEvent(packet(1L + at % 5, at))
        assertTrue(!m.advance(5 * MINUTE).quiet, "20 packets a minute is not quiet")
        assertTrue(m.advance(10 * MINUTE).quiet, "five silent minutes are")
    }

    @Test
    fun `confidence rises with the uptime the reports cover`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 10, dupe = 0, uptime = 600, at = 0))
        assertEquals(600.0 / 1800.0, m.advance(0).activityConfidence, 1e-9)
        m.onEvent(stats(rx = 25, dupe = 0, uptime = 1500, at = 900_000))
        assertEquals(1500.0 / 1800.0, m.advance(900_000).activityConfidence, 1e-9)
    }

    @Test
    fun `a report at zero uptime drops the rate from before the reboot`() {
        val m = MeshMood()
        m.onEvent(stats(rx = 36_000, dupe = 0, uptime = 36_000, at = 0))
        m.onEvent(stats(rx = 0, dupe = 0, uptime = 0, at = 60_000))
        val s = m.advance(60_000)
        assertEquals(MoodSignal.NEUTRAL.value, s.activity)
        assertEquals(0.0, s.activityConfidence)
    }
}
