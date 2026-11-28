package org.meshtastic.aether.mesh

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DemoCrowdTest {
    private val pass = DemoScript.pass(0L)
    private val crowd = DemoCrowd.events(0L)

    // Regression: hundreds of crowd nodes marked new would each get a welcome swell.
    @Test
    fun `the crowd is already known so no crowd node is welcomed`() {
        val seen = crowd.filterIsInstance<MeshEvent.NodeSeen>()
        assertEquals(DemoCrowd.nodeCount, seen.size)
        assertTrue(seen.size >= 100, "a crowd ${seen.size}")
        assertTrue(seen.none { it.firstThisSession })
    }

    // Regression: a packet from a node not yet in the DB would sound at a made-up place.
    @Test
    fun `no crowd node speaks before it joins and none speaks in the rest`() {
        val joined = crowd.filterIsInstance<MeshEvent.NodeSeen>().associate { it.node to it.atMillis }
        val packets = crowd.filterIsInstance<MeshEvent.PacketHeard>()
        assertTrue(packets.size >= 200, "busy ${packets.size}")
        for (p in packets) {
            val at = joined[p.from]
            assertTrue(at != null && p.atMillis > at, "node ${p.from} at ${p.atMillis}")
            assertTrue(p.atMillis <= DemoScript.REST_STARTS_MS, "packet in the rest at ${p.atMillis}")
        }
    }

    // Regression: the sim's venue is in Las Vegas; unmoved, its nodes would sit 2000 km from our own.
    @Test
    fun `the crowd stands within a few kilometres of the demo home`() {
        val placed = crowd.filterIsInstance<MeshEvent.NodeSeen>().mapNotNull { it.position }
        assertTrue(placed.size >= 100)
        assertTrue(placed.all { abs(it.lat - 45.0) < 0.05 && abs(it.lon + 93.0) < 0.07 })
    }

    // A con is heavy with traffic the app cannot read and with packets bridged over MQTT.
    @Test
    fun `the crowd carries encrypted and MQTT relayed traffic`() {
        val packets = crowd.filterIsInstance<MeshEvent.PacketHeard>()
        assertTrue(packets.count { it.kind == PacketKind.Encrypted } * 4 >= packets.size, "a quarter encrypted")
        assertTrue(packets.count { it.viaMqtt } * 4 >= packets.size, "a quarter over MQTT")
        assertTrue(packets.filter { it.kind == PacketKind.Encrypted }.all { it.channel == null })
    }

    // Design: activity rises and falls through the loop, with the crowd as well.
    @Test
    fun `with the crowd the packet rate still rises toward the middle of the loop and falls again`() {
        fun packets(fromMs: Long, toMs: Long) = pass.count {
            it is MeshEvent.PacketHeard && it.kind != PacketKind.NodeInfo && it.atMillis in fromMs until toMs
        }
        val early = packets(12_000, 42_000)
        val busy = packets(110_000, 140_000)
        val late = packets(215_000, 245_000)
        assertTrue(busy >= 2 * early, "busy $busy early $early")
        assertTrue(busy >= 2 * late, "busy $busy late $late")
    }

    @Test
    fun `the crowd rebases to any start time`() {
        val moved = DemoCrowd.events(7_000_000L)
        assertEquals(crowd.map { it.atMillis + 7_000_000L }, moved.map { it.atMillis })
        assertTrue(pass.zipWithNext().all { (a, b) -> a.atMillis <= b.atMillis })
    }
}
