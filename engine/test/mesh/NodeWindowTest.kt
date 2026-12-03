package org.meshtastic.aether.mesh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private fun heard(node: Long, at: Long = 0L) =
    MeshEvent.PacketHeard(node, PacketKind.Text, null, null, null, false, at)

private fun seen(node: Long, name: String) = MeshEvent.NodeSeen(node, name, null, true, 0L)

class NodeWindowTest {
    // Regression: the public broker's 2300 nodes each took an orb and the scene's layout stalled the UI thread.
    @Test
    fun `nodes past the capacity are held out while every member is active`() {
        val w = NodeWindow(capacity = 2, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        assertEquals(1, w.admit(heard(1), 0).size)
        assertEquals(1, w.admit(heard(2), 0).size)
        assertTrue(w.admit(heard(3), 10).isEmpty())
        assertEquals(1, w.admit(heard(1), 20).size, "members still pass")
    }

    // Regression: with a 15 minute idle time a full window heard nothing new for a quarter hour.
    @Test
    fun `a full window gives a new talker the place of a member heard again then silent for two minutes`() {
        val w = NodeWindow(capacity = { 1 }, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        w.admit(heard(1), 0)
        assertTrue(w.admit(heard(2), 60_000).isEmpty(), "a minute of silence is not idle for a node heard again")
        val out = w.admit(heard(2), NodeWindow.IDLE_MILLIS)
        assertIs<MeshEvent.NodeGone>(out.first())
        assertEquals(1L, (out.first() as MeshEvent.NodeGone).node)
    }

    // Regression: on msh/US the first instant after subscribing filled all 200 places with nodes heard once, and the
    // TV heard one packet in the next two minutes while it waited for them to count as idle.
    @Test
    fun `a member heard only once gives its place after a short silence`() {
        val w = NodeWindow(capacity = { 1 }, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        assertTrue(w.admit(heard(2), NodeWindow.ONCE_IDLE_MILLIS - 1).isEmpty(), "not yet idle")
        val out = w.admit(heard(2), NodeWindow.ONCE_IDLE_MILLIS)
        assertEquals(MeshEvent.NodeGone(1, NodeWindow.ONCE_IDLE_MILLIS), out.first())
        assertIs<MeshEvent.PacketHeard>(out.last())
    }

    @Test
    fun `a once heard member goes before a regular that has been silent longer`() {
        val w = NodeWindow(capacity = { 2 }, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        w.admit(heard(1), 0)
        w.admit(heard(2), 10_000)
        val gone = w.admit(heard(3), 40_000).filterIsInstance<MeshEvent.NodeGone>().single()
        assertEquals(2L, gone.node, "the regular keeps its place until it has been silent two minutes")
    }

    @Test
    fun `a full window of once heard nodes keeps hearing new talkers after a connection`() {
        val w = NodeWindow(capacity = { 200 }, packetsPerSecond = 1000.0, burst = 1000.0)
        for (n in 1L..200L) w.admit(heard(n), 0)
        var newHeard = 0
        var t = 1_000L
        var next = 1_000L
        while (t <= 60_000L) {
            if (w.admit(heard(next++), t).any { it is MeshEvent.PacketHeard }) newHeard++
            t += 500L
        }
        assertTrue(newHeard >= 50, "only $newHeard new talkers got in during the first minute")
    }

    // The renderer's measured allowance moves the capacity while the window runs.
    @Test
    fun `a capacity that grows lets more in and one that shrinks lets no member go`() {
        var capacity = 1
        val w = NodeWindow({ capacity }, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        assertTrue(w.admit(heard(2), 0).isEmpty())
        capacity = 3
        assertEquals(1, w.admit(heard(2), 10).size)
        assertEquals(1, w.admit(heard(3), 10).size)
        capacity = 1
        assertEquals(1, w.admit(heard(2), 20).size, "a member stays past the smaller capacity")
        assertTrue(w.admit(heard(4), 20).isEmpty())
    }

    @Test
    fun `a smaller capacity sheds idle members down to the new size`() {
        var capacity = 3
        val w = NodeWindow({ capacity }, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1, 0), 0)
        w.admit(heard(2, 0), 0)
        w.admit(heard(3, 10_000), 10_000)
        capacity = 1
        val out = w.admit(heard(3, 60_000), 60_000)
        val gone = out.filterIsInstance<MeshEvent.NodeGone>().map { it.node }.toSet()
        assertEquals(setOf(1L, 2L), gone)
    }

    // Regression: a burst of packets after an MQTT reconnect shrank a phone's allowance and 1056 orbs left in seconds.
    @Test
    fun `a large drop in capacity lets idle members go a few a second`() {
        var capacity = 100
        val w = NodeWindow({ capacity }, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        for (n in 1L..100L) w.admit(heard(n, 0), 0)
        capacity = 10
        val first = w.admit(heard(1, 60_000), 60_000).filterIsInstance<MeshEvent.NodeGone>()
        assertEquals(NodeWindow.LEAVES_PER_SECOND.toInt(), first.size)
        val later = w.admit(heard(1, 61_000), 61_000).filterIsInstance<MeshEvent.NodeGone>()
        assertEquals(NodeWindow.LEAVES_PER_SECOND.toInt(), later.size, "a second later the next few go")
    }

    // Regression: the backlog after a reconnect brought hundreds of new talkers, each evicting an established node.
    @Test
    fun `a rush of new talkers evicts idle members a few a second`() {
        val w = NodeWindow(capacity = 10, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        for (n in 1L..10L) w.admit(heard(n, 0), 0)
        val gone = (100L..149L).flatMap { w.admit(heard(it, 60_000), 60_000) }.filterIsInstance<MeshEvent.NodeGone>()
        assertEquals(NodeWindow.LEAVES_PER_SECOND.toInt(), gone.size)
        val next = (100L..149L).flatMap { w.admit(heard(it, 61_000), 61_000) }.filterIsInstance<MeshEvent.NodeGone>()
        assertEquals(NodeWindow.LEAVES_PER_SECOND.toInt(), next.size, "a second later the next few get in")
    }

    @Test
    fun `a silent member makes room and leaves with NodeGone`() {
        val w = NodeWindow(capacity = 1, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1, 0), 0)
        val out = w.admit(heard(2, 60_000), 60_000)
        assertEquals(MeshEvent.NodeGone(1, 60_000), out[0])
        assertIs<MeshEvent.PacketHeard>(out[1])
    }

    // The scene needs the name and position the broker already sent while the node waited outside.
    @Test
    fun `a node let in arrives with the NodeSeen kept while it waited`() {
        val w = NodeWindow(capacity = 1, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1, 0), 0)
        assertTrue(w.admit(seen(2, "Hilltop"), 5).isEmpty())
        val out = w.admit(heard(2, 70_000), 70_000)
        val announced = out.filterIsInstance<MeshEvent.NodeSeen>().single()
        assertEquals("Hilltop", announced.name)
        assertTrue(announced.firstThisSession)
        assertIs<MeshEvent.PacketHeard>(out.last())
    }

    @Test
    fun `heard packets are held to the rate with a burst`() {
        val w = NodeWindow(capacity = 10, idleMillis = 60_000, packetsPerSecond = 2.0, burst = 3.0)
        val passed = (0 until 10).count { w.admit(heard(1, 0), 0).isNotEmpty() }
        assertEquals(3, passed)
        assertEquals(1, w.admit(heard(1, 500), 500).size, "half a second at 2 a second refills one")
        assertTrue(w.admit(heard(1, 500), 500).isEmpty())
    }

    @Test
    fun `neighbor reports keep only members and links pass through`() {
        val w = NodeWindow(capacity = 2, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        w.admit(heard(2), 0)
        assertEquals(MeshEvent.Neighbors(1, listOf(2), 0), w.admit(MeshEvent.Neighbors(1, listOf(2, 9), 0), 0).single())
        assertTrue(w.admit(MeshEvent.Route(listOf(1, 9), 0), 0).isEmpty())
        val withSnr = w.admit(MeshEvent.Neighbors(1, listOf(2, 9), 0, mapOf(2L to 4f, 9L to -3f)), 0).single()
        assertEquals(mapOf(2L to 4f), (withSnr as MeshEvent.Neighbors).snrDb)
        assertEquals(1, w.admit(MeshEvent.Hearing(1, 2, 3f, 0), 0).size)
        assertTrue(w.admit(MeshEvent.Hearing(1, 9, 3f, 0), 0).isEmpty(), "a hearing by a node outside the window")
        assertTrue(w.admit(MeshEvent.Hearing(9, 2, 3f, 0), 0).isEmpty(), "a hearing of a node outside the window")
        assertEquals(1, w.admit(MeshEvent.Connection(ConnectionState.Connected, 0), 0).size)
    }

    @Test
    fun `a member whose packet the rate limit drops is still heard and keeps its place`() {
        val w = NodeWindow(capacity = 1, idleMillis = 60_000, packetsPerSecond = 0.001, burst = 1.0)
        w.admit(heard(1, 0), 0)
        assertTrue(w.admit(heard(1, 59_000), 59_000).isEmpty(), "no token left")
        assertTrue(w.admit(heard(2, 60_000), 60_000).isEmpty(), "member 1 was heard a second ago")
    }

    @Test
    fun `a member let go comes back with its name`() {
        val w = NodeWindow(capacity = 1, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1, 0), 0)
        w.admit(seen(1, "Hilltop"), 1)
        w.admit(heard(2, 60_000), 60_000)
        val back = w.admit(heard(1, 130_000), 130_000)
        assertEquals("Hilltop", back.filterIsInstance<MeshEvent.NodeSeen>().single().name)
    }

    // A telemetry packet the rate limit dropped must not slip its sender in through its Health event.
    @Test
    fun `telemetry from a node outside the window does not admit it`() {
        val w = NodeWindow(capacity = 10, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        assertTrue(w.admit(MeshEvent.Health(5, 80, null, null, 0), 0).isEmpty())
        w.admit(heard(5), 0)
        assertEquals(1, w.admit(MeshEvent.Health(5, 80, null, null, 0), 0).size, "a member's telemetry passes")
    }

    @Test
    fun `a node let in keeps its NodeSeen when the member it replaces goes back to waiting`() {
        val w = NodeWindow(capacity = 1, idleMillis = 60_000, packetsPerSecond = 1000.0, burst = 1000.0)
        w.admit(heard(1), 0)
        w.admit(seen(1, "Old"), 0)
        // Fill the waiting list so node 2's announcement is the oldest entry in it.
        w.admit(seen(2, "New"), 0)
        for (n in 3L until 3L + NodeWindow.WAITING - 1) w.admit(seen(n, "n$n"), 0)
        val out = w.admit(heard(2, 70_000), 70_000)
        assertEquals("New", out.filterIsInstance<MeshEvent.NodeSeen>().single().name)
    }

    // The packet clock is monotonic in the app; a backward step must not starve the bucket.
    @Test
    fun `a clock that steps backward does not stop packets`() {
        val w = NodeWindow(capacity = 10, idleMillis = 60_000, packetsPerSecond = 4.0, burst = 12.0)
        w.admit(heard(1), 0, 3_600_000)
        assertEquals(1, w.admit(heard(1), 0, 0).size)
    }
}
