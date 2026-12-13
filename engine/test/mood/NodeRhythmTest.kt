package org.meshtastic.aether.mood

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 900 s is the design's example beacon; 2200 and 3290 s stand for slower timers. */
class NodeRhythmTest {
    private fun beacon(r: NodeRhythm, node: Long, kind: Int, periodS: Long, packets: Int): Long {
        var t = 0L
        repeat(packets) {
            r.onPacket(node, kind, t)
            t += periodS * 1000
        }
        return t - periodS * 1000
    }

    @Test
    fun `a node beaconing every 900 s learns a 900 s period after four gaps and not before`() {
        val r = NodeRhythm()
        beacon(r, 1L, 3, 900, 4)
        assertEquals(0.0, r.periodSeconds(1L))
        beacon(r, 2L, 3, 900, 5)
        assertEquals(900.0, r.periodSeconds(2L))
        assertEquals(1.0, r.regularity(2L))
    }

    @Test
    fun `the other real periods are learned too and one lost packet does not move the period`() {
        val r = NodeRhythm()
        beacon(r, 1L, 3, 2200, 6)
        assertEquals(2200.0, r.periodSeconds(1L))
        var t = 0L
        for (gap in longArrayOf(3290, 3290, 6580, 3290, 3290, 3290)) {
            r.onPacket(2L, 3, t)
            t += gap * 1000
        }
        r.onPacket(2L, 3, t)
        assertEquals(3290.0, r.periodSeconds(2L))
    }

    @Test
    fun `a node mixing a 60 s and a 900 s timer in one kind is not treated as beaconing`() {
        val r = NodeRhythm()
        var t = 0L
        r.onPacket(1L, 3, t)
        for (gap in longArrayOf(60, 900, 62, 880, 58, 910, 65)) {
            t += gap * 1000
            r.onPacket(1L, 3, t)
        }
        assertEquals(0.0, r.periodSeconds(1L))
        assertEquals(0.0, r.overdue(1L, t + 100_000_000L))
        assertEquals(1.0, r.fade(1L, t + 100_000_000L))
    }

    @Test
    fun `each packet kind is its own clock so a regular timer survives an irregular one on the same node`() {
        val r = NodeRhythm()
        val jitter = longArrayOf(61, 640, 95, 2000, 130, 25, 800, 310)
        var t = 0L
        for (i in 0..7) {
            r.onPacket(1L, 3, i * 900_000L)
            t += jitter[i] * 1000
            r.onPacket(1L, 7, t)
        }
        assertEquals(900.0, r.periodSeconds(1L))
    }

    @Test
    fun `overdue counts periods since the last packet and the fade starts at two and floors at three`() {
        val r = NodeRhythm()
        val last = beacon(r, 1L, 3, 900, 6)
        assertEquals(1.0, r.overdue(1L, last + 900_000L), 1e-9)
        assertEquals(1.0, r.fade(1L, last + 1_800_000L))
        assertEquals(0.675, r.fade(1L, last + 2_250_000L), 1e-9)
        assertEquals(OVERDUE_FADE_FLOOR, r.fade(1L, last + 2_700_000L), 1e-9)
        assertEquals(OVERDUE_FADE_FLOOR, r.fade(1L, last + 20_000_000L), 1e-9)
    }

    @Test
    fun `a node back after three periods returns once and one lost beacon is not a return`() {
        val r = NodeRhythm()
        var last = beacon(r, 1L, 3, 900, 6)
        last += 1_800_000L
        r.onPacket(1L, 3, last)
        assertEquals(0, r.returns)
        r.onPacket(1L, 3, last + 2_700_000L)
        assertEquals(1, r.returns)
        assertEquals(1L, r.returnedNode)
        assertEquals(900.0, r.periodSeconds(1L))
        r.onPacket(1L, 3, last + 2_700_000L + 900_000L)
        assertEquals(1, r.returns)
    }

    @Test
    fun `a node whose beacon lapses while its other packets keep arriving neither fades nor returns`() {
        val r = NodeRhythm()
        val last = beacon(r, 1L, 3, 900, 6)
        for (s in longArrayOf(500, 1400, 2000, 2600)) r.onPacket(1L, 7, last + s * 1000)
        assertEquals(1.0, r.fade(1L, last + 2_700_000L))
        r.onPacket(1L, 3, last + 2_700_000L)
        assertEquals(0, r.returns)
    }

    @Test
    fun `a node that bursts a minute apart and then settles to 900 s is no longer read as a 60 s beacon`() {
        val r = NodeRhythm()
        var t = beacon(r, 1L, 3, 60, 5)
        assertEquals(60.0, r.periodSeconds(1L))
        repeat(2) {
            t += 900_000L
            r.onPacket(1L, 3, t)
        }
        assertEquals(0.0, r.periodSeconds(1L))
    }

    @Test
    fun `a packet within ten seconds of the last is the same beat`() {
        val r = NodeRhythm()
        var t = 0L
        repeat(6) {
            r.onPacket(1L, 3, t)
            r.onPacket(1L, 3, t + 4_000L)
            t += 900_000L
        }
        assertEquals(900.0, r.periodSeconds(1L))
    }

    @Test
    fun `memory stays bounded and forgetting a node drops its clocks`() {
        val r = NodeRhythm()
        for (n in 1L..400L) r.onPacket(n, 3, n * 1000)
        assertEquals(NodeRhythm.MAX_NODES, r.tracked)
        beacon(r, 1000L, 3, 900, 6)
        assertEquals(900.0, r.periodSeconds(1000L))
        r.forget(1000L)
        assertEquals(0.0, r.periodSeconds(1000L))
    }

    @Test
    fun `traffic on schedule reads fully scheduled and a late packet pulls it down`() {
        val r = NodeRhythm()
        assertEquals(0.5, r.scheduled)
        assertEquals(0.0, r.scheduledConfidence)
        var last = 0L
        for (n in 1L..4L) last = beacon(r, n, 3, 900, 12)
        assertEquals(1.0, r.scheduled, 1e-9)
        r.onPacket(1L, 3, last + 1_350_000L)
        assertTrue(r.scheduled < 1.0)
        assertTrue(r.scheduledConfidence > 0.9)
    }
}
