package org.meshtastic.aether.mesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun heard(node: Long, kind: PacketKind = PacketKind.Position) =
    MeshEvent.PacketHeard(node, kind, null, null, null, true, 0L)

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** Feeds [node]'s packets at [times] through [limit] and returns how many were limited. */
private fun limitedAt(limit: SenderLimit, node: Long, times: List<Long>): Int =
    times.count { (limit.pass(heard(node), it) as MeshEvent.PacketHeard).limited }

class SenderLimitTest {
    // Design: a node that speaks every 30 s or slower must be unaffected for as long as it runs.
    @Test
    fun `a node every thirty seconds for a day is never limited`() {
        val limit = SenderLimit()
        assertEquals(0, limitedAt(limit, 1, (0 until 24 * 120).map { it * 30_000L }))
        assertEquals(0L, limit.limitedTotal)
    }

    // Firmware defaults send a node's position, telemetry and node info together; one bundle is not a flood.
    @Test
    fun `a node sending three packets at once every fifteen minutes is never limited`() {
        val limit = SenderLimit()
        val times = (0 until 96).flatMap { b -> List(3) { b * 15 * MINUTE + it * 50L } }
        assertEquals(0, limitedAt(limit, 1, times))
    }

    // Regression: a node posting a text every 4.2 s on the public broker took over the piece.
    @Test
    fun `a node every four seconds plays its burst then one packet each refill`() {
        val limit = SenderLimit()
        val minute = (0 until 15).map { it * 4_200L }
        val passed = minute.size - limitedAt(limit, 1, minute)
        // A burst of 4, then one back every 20 s across the 58.8 s of the run: two more.
        assertEquals(SenderLimit.BURST.toInt() + 2, passed)
    }

    // Design: strikes stretch the refill up to four times, so a node that keeps flooding sounds at most every 80 s.
    @Test
    fun `an hour long flood is held to about one packet every eighty seconds`() {
        val limit = SenderLimit()
        limitedAt(limit, 1, (0 until 857).map { it * 4_200L })
        val lastTen = (857 until 1000).map { it * 4_200L }
        val passed = lastTen.size - limitedAt(limit, 1, lastTen)
        val span = lastTen.last() - lastTen.first()
        assertTrue(passed <= span / (SenderLimit.REFILL_MILLIS * SenderLimit.MAX_STRETCH).toLong() + 1, "$passed")
        assertTrue(passed >= 1, "a flooding node still sounds now and then")
    }

    // Design: strikes halve every ten minutes, so an hour of quiet brings an offender back to normal.
    @Test
    fun `a node that stops flooding is back to normal an hour later`() {
        val limit = SenderLimit()
        limitedAt(limit, 1, (0 until 857).map { it * 4_200L })
        val back = HOUR + HOUR
        assertEquals(0, limitedAt(limit, 1, (0 until 60).map { back + it * 30_000L }))
    }

    @Test
    fun `one node's flood never limits another node`() {
        val limit = SenderLimit()
        var quietLimited = 0
        for (i in 0 until 1000) {
            val t = i * 1_000L
            limit.pass(heard(1), t)
            if (i % 30 == 0 && (limit.pass(heard(2), t) as MeshEvent.PacketHeard).limited) quietLimited++
        }
        assertEquals(0, quietLimited)
        assertEquals(listOf(1L), limit.mostLimited(5).map { it.node })
    }

    @Test
    fun `the most limited senders come first and the count is per node`() {
        val limit = SenderLimit()
        limitedAt(limit, 1, List(10) { it * 100L })
        limitedAt(limit, 2, List(20) { it * 100L })
        assertEquals(listOf(LimitedSender(2, 16), LimitedSender(1, 6)), limit.mostLimited(5))
        assertEquals(22L, limit.limitedTotal)
        assertEquals(16, limit.limitedOf(2))
    }

    @Test
    fun `a node gone is forgotten and starts with a full burst`() {
        val limit = SenderLimit()
        limitedAt(limit, 1, List(10) { 0L })
        limit.pass(MeshEvent.NodeGone(1, 0L), 0L)
        assertEquals(0, limitedAt(limit, 1, List(4) { 1L }))
        assertTrue(limit.mostLimited(5).isEmpty())
    }

    @Test
    fun `events other than heard packets pass unchanged`() {
        val limit = SenderLimit()
        val seen = MeshEvent.NodeSeen(1, null, null, true, 0L)
        repeat(20) { assertSame(seen, limit.pass(seen, 0L)) }
        assertFalse((limit.pass(heard(1), 0L) as MeshEvent.PacketHeard).limited)
    }

    // The map is bounded: a broker's thousands of senders cannot grow it without end.
    @Test
    fun `past its capacity the least recently heard sender is forgotten`() {
        val limit = SenderLimit(capacity = 2)
        limitedAt(limit, 1, List(5) { 0L })
        limit.pass(heard(2), 0L)
        limit.pass(heard(3), 0L)
        assertEquals(0, limit.limitedOf(1))
        assertEquals(0, limitedAt(limit, 1, List(4) { 0L }))
    }
}
