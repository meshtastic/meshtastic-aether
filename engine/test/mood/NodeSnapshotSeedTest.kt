package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MAX_HOP_LIMIT
import org.meshtastic.aether.mesh.MeshEvent
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals

class NodeSnapshotSeedTest {
    private val now = 10 * HOUR

    private fun node(num: Long, heardAgo: Long?, hops: Int?, snr: Float?) =
        MeshEvent.NodeSeen(
            node = num,
            name = null,
            position = null,
            firstThisSession = true,
            atMillis = now,
            lastHeardMillis = heardAgo?.let { now - it },
            snrDb = snr,
            hopsAway = hops,
        )

    private fun connected(vararg nodes: MeshEvent.NodeSeen): MeshMood {
        val m = MeshMood()
        m.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, now))
        nodes.forEach(m::onEvent)
        return m
    }

    @Test
    fun `nodes heard in the last 45 minutes seed senders reach and link before any packet`() {
        val m = connected(
            node(1, 5 * MINUTE, hops = 0, snr = 2f),
            node(2, 20 * MINUTE, hops = 2, snr = 6f),
            node(3, 44 * MINUTE, hops = 4, snr = 10f),
        )
        val s = m.advance(now)
        assertEquals(ln(1.0 + 3) / ln(31.0), s.senders, 1e-9)
        assertEquals(1.0, s.sendersConfidence, 1e-9)
        assertEquals(2.0 / MAX_HOP_LIMIT, s.reach, 1e-9)
        assertEquals(1.0, s.reachConfidence, 1e-9)
        assertEquals((6.0 + 20.0) / 30.0, s.linkQuality, 1e-9)
        assertEquals(1.0, s.linkQualityConfidence, 1e-9)
    }

    @Test
    fun `a node last heard hours ago and one with no last heard seed nothing`() {
        val s = connected(node(1, 3 * HOUR, hops = 1, snr = 5f), node(2, null, hops = 1, snr = 5f)).advance(now)
        assertEquals(0.0, s.sendersConfidence)
        assertEquals(0.0, s.reachConfidence)
        assertEquals(0.0, s.linkQualityConfidence)
    }

    @Test
    fun `a node update after the warm up does not count as a heard sender`() {
        val m = connected()
        m.onEvent(MeshEvent.Connection(ConnectionState.Connected, now + 1))
        m.onEvent(node(1, MINUTE, hops = 1, snr = 5f))
        assertEquals(0, m.activeNodes(HOUR))
    }

    @Test
    fun `a last heard ahead of our clock counts as heard now and ages out 45 minutes on`() {
        val m = connected(node(1, -2 * HOUR, hops = 1, snr = 5f))
        assertEquals(1, m.activeNodes(45 * MINUTE))
        m.advance(now + 46 * MINUTE)
        assertEquals(0, m.activeNodes(45 * MINUTE))
    }

    @Test
    fun `a reconnect does not seed the same nodes into the hop mean again`() {
        val m = connected(node(1, MINUTE, hops = 0, snr = null), node(2, MINUTE, hops = 4, snr = null))
        m.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, now))
        m.onEvent(node(2, MINUTE, hops = 4, snr = null))
        assertEquals(2.0 / MAX_HOP_LIMIT, m.advance(now).reach, 1e-9)
    }

    @Test
    fun `a repeated node counts once in the hop mean`() {
        val m = connected(node(1, MINUTE, hops = 0, snr = null), node(1, MINUTE, hops = 0, snr = null))
        m.onEvent(node(2, MINUTE, hops = 4, snr = null))
        assertEquals(2.0 / MAX_HOP_LIMIT, m.advance(now).reach, 1e-9)
    }
}
