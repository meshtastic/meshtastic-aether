package org.meshtastic.aether.mesh

import org.meshtastic.proto.Neighbor
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.Routing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PacketMapperTest {
    @Test
    fun `an encrypted frame from the radio maps to Encrypted`() {
        val e = assertNotNull(RawFrameMapper.map(frame(encryptedPacket(from = 0x1234)), 777L))
        assertEquals(PacketKind.Encrypted, e.kind)
        assertEquals(0x1234L, e.from)
        assertEquals(777L, e.atMillis)
    }

    @Test
    fun `a decoded packet inside a FromRadio frame is ignored by the raw mapper`() {
        val decoded = frame(decodedPacket(from = 5, port = PortNum.TEXT_MESSAGE_APP))
        assertNull(RawFrameMapper.map(decoded, 0L))
    }

    @Test
    fun `a FromRadio frame without a packet is ignored by the raw mapper`() {
        assertNull(RawFrameMapper.map(org.meshtastic.proto.FromRadio.Builder().build(), 0L))
    }

    @Test
    fun `the packet mapper leaves an undecoded packet to the raw mapper`() {
        assertNull(PacketMapper.map(encryptedPacket(from = 5), 0L))
    }

    @Test
    fun `hop_start zero gives unknown hops rather than zero`() {
        val packet = decodedPacket(1, PortNum.TEXT_MESSAGE_APP) {
            hop_start = 0
            hop_limit = 0
        }
        val e = assertNotNull(PacketMapper.map(packet, 0L))
        assertNull(e.hopsTaken)
        val encrypted = encryptedPacket(1) {
            hop_start = 0
            hop_limit = 3
        }
        val raw = assertNotNull(RawFrameMapper.map(frame(encrypted), 0L))
        assertNull(raw.hopsTaken)
    }

    @Test
    fun `hop_start 3 with hop_limit 1 is two hops taken`() {
        val packet = decodedPacket(1, PortNum.POSITION_APP) {
            hop_start = 3
            hop_limit = 1
        }
        val e = assertNotNull(PacketMapper.map(packet, 0L))
        assertEquals(2, e.hopsTaken)
        val encrypted = encryptedPacket(1) {
            hop_start = 3
            hop_limit = 1
        }
        val raw = assertNotNull(RawFrameMapper.map(frame(encrypted), 0L))
        assertEquals(2, raw.hopsTaken)
    }

    @Test
    fun `a packet that arrived directly has zero hops when hop_start is known`() {
        val packet = decodedPacket(1, PortNum.POSITION_APP) {
            hop_start = 3
            hop_limit = 3
        }
        val e = assertNotNull(PacketMapper.map(packet, 0L))
        assertEquals(0, e.hopsTaken)
    }

    @Test
    fun `portnums map to the packet kinds of the firmware module they belong to`() {
        val expected = mapOf(
            PortNum.TEXT_MESSAGE_APP to PacketKind.Text,
            PortNum.TEXT_MESSAGE_COMPRESSED_APP to PacketKind.Text,
            PortNum.POSITION_APP to PacketKind.Position,
            PortNum.TELEMETRY_APP to PacketKind.Telemetry,
            PortNum.NODEINFO_APP to PacketKind.NodeInfo,
            PortNum.ROUTING_APP to PacketKind.Routing,
            PortNum.TRACEROUTE_APP to PacketKind.Traceroute,
            PortNum.NEIGHBORINFO_APP to PacketKind.NeighborInfo,
            PortNum.STORE_FORWARD_APP to PacketKind.Other,
            PortNum.UNKNOWN_APP to PacketKind.Other,
        )
        for ((port, kind) in expected) {
            val e = assertNotNull(PacketMapper.map(decodedPacket(1, port), 0L))
            assertEquals(kind, e.kind, "portnum $port")
        }
    }

    @Test
    fun `snr rssi and via_mqtt are carried through`() {
        val packet = decodedPacket(1, PortNum.TEXT_MESSAGE_APP) {
            rx_snr = -7.25f
            rx_rssi = -103
            via_mqtt = true
        }
        val e = assertNotNull(PacketMapper.map(packet, 0L))
        assertEquals(-7.25f, e.snr)
        assertEquals(-103, e.rssi)
        assertEquals(true, e.viaMqtt)
    }

    @Test
    fun `a packet with no radio metadata has null snr and null rssi`() {
        val e = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP), 0L))
        assertNull(e.snr)
        assertNull(e.rssi)
        assertEquals(false, e.viaMqtt)
    }

    @Test
    fun `a node number with the high bit set stays positive`() {
        val e = assertNotNull(PacketMapper.map(decodedPacket(0xDEADBEEF.toInt(), PortNum.TEXT_MESSAGE_APP), 0L))
        assertEquals(0xDEADBEEFL, e.from)
    }

    private val broadcast = -1

    @Test
    fun `to and relay_node are carried and a zero relay_node means no relay`() {
        val e = assertNotNull(
            PacketMapper.map(
                decodedPacket(1, PortNum.TEXT_MESSAGE_APP) {
                    to = broadcast
                    relay_node = 0x1F
                },
                0L,
            )
        )
        assertEquals(0xFFFFFFFFL, e.to)
        assertEquals(0x1F, e.relayByte)
        val direct = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP) { to = 0x42 }, 0L))
        assertEquals(0x42L, direct.to)
        assertNull(direct.relayByte)
        val encrypted = encryptedPacket(1) {
            to = broadcast
            relay_node = 0xA5
        }
        val raw = assertNotNull(RawFrameMapper.map(frame(encrypted), 0L))
        assertEquals(0xFFFFFFFFL, raw.to)
        assertEquals(0xA5, raw.relayByte)
    }

    @Test
    fun `a packet with no destination set has a null to`() {
        val e = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP), 0L))
        assertNull(e.to)
    }

    @Test
    fun `toUs is true only when the destination is our own node`() {
        val own = 0x42L
        val dm = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP) { to = 0x42 }, 0L, own))
        assertEquals(true, dm.toUs)
        val other = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP) { to = 0x43 }, 0L, own))
        assertEquals(false, other.toUs)
        val bcast = assertNotNull(
            PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP) { to = broadcast }, 0L, own),
        )
        assertEquals(false, bcast.toUs)
        val unknownOwn = assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP) { to = 0x42 }, 0L))
        assertEquals(false, unknownOwn.toUs)
        val raw = assertNotNull(RawFrameMapper.map(frame(encryptedPacket(1) { to = 0x42 }), 0L, own))
        assertEquals(true, raw.toUs)
    }

    private fun neighborPayload(reporter: Int, vararg heard: Int) = NeighborInfo.Builder().also { b ->
        b.node_id = reporter
        b.neighbors = heard.map { id -> Neighbor.Builder().also { it.node_id = id }.build() }
    }.build().encode()

    private fun routePayload(vararg hops: Int) =
        RouteDiscovery.Builder().also { it.route = hops.toList() }.build().encode()

    private fun routePayload(hops: List<Int>, snrTowards: List<Int>) =
        RouteDiscovery.Builder().also {
            it.route = hops
            it.snr_towards = snrTowards
        }.build().encode()

    // NeighborInfo's snr is a plain float: 0 is unset and must not read as a 0 dB hearing.
    @Test
    fun `a NeighborInfo report keeps each neighbor's snr and leaves out the unset ones`() {
        val info = NeighborInfo.Builder().also { b ->
            b.node_id = 7
            b.neighbors = listOf(
                Neighbor.Builder().also {
                    it.node_id = 8
                    it.snr = 6.5f
                }.build(),
                Neighbor.Builder().also { it.node_id = 9 }.build(),
            )
        }.build().encode()
        val e = decodedPacket(5, PortNum.NEIGHBORINFO_APP, payload = info).toNeighbors(0L)
        assertEquals(mapOf(8L to 6.5f), e?.snrDb)
        assertEquals(listOf(8L, 9L), e?.neighbors)
    }

    // snr_towards is in quarter dB with INT8_MIN for a leg the firmware did not measure (mesh.proto RouteDiscovery).
    @Test
    fun `a traceroute carries each leg's snr in dB and unknown legs as null`() {
        val p = decodedPacket(
            0x10,
            PortNum.TRACEROUTE_APP,
            payload = routePayload(listOf(0x11), listOf(26, -128)),
        ) { to = 0x20 }
        assertEquals(MeshEvent.Route(listOf(0x10L, 0x11L, 0x20L), 3L, listOf(6.5f, null)), p.toRoute(3L))
    }

    @Test
    fun `a dropped broadcast hop leaves the legs around it unknown and no snr list stays empty`() {
        val p = decodedPacket(
            0x10,
            PortNum.TRACEROUTE_APP,
            payload = routePayload(listOf(-1, 0x12), listOf(4, 8, 12)),
        ) { to = 0x20 }
        assertEquals(MeshEvent.Route(listOf(0x10L, 0x12L, 0x20L), 3L, listOf(null, 3f)), p.toRoute(3L))
        val none = decodedPacket(0x10, PortNum.TRACEROUTE_APP, payload = routePayload(0x11)) { to = 0x20 }
        assertEquals(emptyList(), none.toRoute(3L)?.snrDb)
    }

    @Test
    fun `a NeighborInfo payload becomes edges from its reporting node`() {
        val p = decodedPacket(5, PortNum.NEIGHBORINFO_APP, payload = neighborPayload(7, 8, 9))
        assertEquals(MeshEvent.Neighbors(7L, listOf(8L, 9L), 11L), p.toNeighbors(11L))
    }

    @Test
    fun `an empty or undecodable NeighborInfo gives no event and other ports are ignored`() {
        assertNull(decodedPacket(5, PortNum.NEIGHBORINFO_APP, payload = neighborPayload(7)).toNeighbors(0L))
        assertNull(decodedPacket(5, PortNum.NEIGHBORINFO_APP, payload = byteArrayOf(0x0A, 0x7F)).toNeighbors(0L))
        assertNull(decodedPacket(5, PortNum.TEXT_MESSAGE_APP, payload = neighborPayload(7, 8)).toNeighbors(0L))
    }

    @Test
    fun `a traceroute request path runs from the sender through its route to us`() {
        val p = decodedPacket(0x10, PortNum.TRACEROUTE_APP, payload = routePayload(0x11, 0x12)) { to = 0x20 }
        assertEquals(MeshEvent.Route(listOf(0x10L, 0x11L, 0x12L, 0x20L), 3L), p.toRoute(3L))
    }

    @Test
    fun `a traceroute reply path starts at the requester who is the destination`() {
        val p = decodedPacket(0x30, PortNum.TRACEROUTE_APP, payload = routePayload(0x11), requestId = 99) { to = 0x20 }
        assertEquals(MeshEvent.Route(listOf(0x20L, 0x11L, 0x30L), 3L), p.toRoute(3L))
    }

    @Test
    fun `an undecodable traceroute payload gives no route`() {
        assertNull(decodedPacket(1, PortNum.TRACEROUTE_APP, payload = byteArrayOf(0x0A, 0x7F)) { to = 2 }.toRoute(0L))
    }

    private fun routing(error: Routing.Error) =
        decodedPacket(1, PortNum.ROUTING_APP, payload = Routing.Builder().error_reason(error).build().encode())

    // Regression: a routing report's error_reason was never decoded, so failed deliveries were indistinguishable
    // from acks.
    @Test
    fun `a routing report of no route a spent retransmit or a timeout is a failed delivery`() {
        for (error in listOf(Routing.Error.NO_ROUTE, Routing.Error.MAX_RETRANSMIT, Routing.Error.TIMEOUT)) {
            assertTrue(assertNotNull(PacketMapper.map(routing(error), 0L)).routingFailure, "$error")
        }
    }

    @Test
    fun `an ack a policy refusal and an unreadable routing payload are not failed deliveries`() {
        assertFalse(assertNotNull(PacketMapper.map(routing(Routing.Error.NONE), 0L)).routingFailure)
        assertFalse(assertNotNull(PacketMapper.map(routing(Routing.Error.NOT_AUTHORIZED), 0L)).routingFailure)
        val junk = decodedPacket(1, PortNum.ROUTING_APP, payload = byteArrayOf(0xFF.toByte(), 0xFF.toByte()))
        assertFalse(assertNotNull(PacketMapper.map(junk, 0L)).routingFailure)
        assertFalse(assertNotNull(PacketMapper.map(decodedPacket(1, PortNum.TEXT_MESSAGE_APP), 0L)).routingFailure)
    }
}
