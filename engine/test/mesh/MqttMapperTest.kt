package org.meshtastic.aether.mesh

import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Config
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MapReport
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.ServiceEnvelope
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val TOPIC = "msh/US/2/e/LongFast/!0000beef"
private const val LONG_FAST_HASH = 8

private fun data(port: PortNum, payload: ByteArray): Data =
    Data.Builder().portnum(port).payload(payload.toByteString()).build()

private fun MeshPacket.Builder.hops(start: Int, limit: Int) {
    hop_start = start
    hop_limit = limit
}

private class Seal(val key: ByteArray = ChannelKeys.DEFAULT, val hash: Int = LONG_FAST_HASH)

/** A packet as a gateway publishes it: encrypted with [key] on the channel whose hash is [hash]. */
private fun sealed(
    from: Int,
    id: Int,
    payload: Data,
    seal: Seal = Seal(),
    edit: MeshPacket.Builder.() -> Unit = {},
): MeshPacket {
    val cipher = aesCtr(seal.key, packetNonce(id.toNodeNum(), from.toNodeNum()), Data.ADAPTER.encode(payload))
    return MeshPacket.Builder()
        .from(from).to(BROADCAST_NUM.toInt()).id(id).channel(seal.hash)
        .encrypted(cipher.toByteString())
        .hop_start(3).hop_limit(1).via_mqtt(false)
        .also(edit)
        .build()
}

private fun envelope(p: MeshPacket, channel: String = "LongFast", gateway: String = "!0000beef"): ByteArray =
    ServiceEnvelope.ADAPTER.encode(ServiceEnvelope.Builder().packet(p).channel_id(channel).gateway_id(gateway).build())

private fun List<MeshEvent>.heard(): MeshEvent.PacketHeard = filterIsInstance<MeshEvent.PacketHeard>().single()

class MqttMapperTest {
    @Test
    fun `a LongFast packet on the default key decrypts to its kind`() {
        val p = sealed(0x1234, 77, data(PortNum.TEXT_MESSAGE_APP, "hello".encodeToByteArray()))
        val e = MqttMapper().map(TOPIC, envelope(p), 1_000L).heard()
        assertEquals(PacketKind.Text, e.kind)
        assertEquals(0x1234L, e.from)
        assertEquals(5, e.payloadBytes)
        assertEquals(2, e.hopsTaken)
        assertEquals(1_000L, e.atMillis)
    }

    // The broker relays one packet once per gateway that heard it; the mesh sent it once.
    @Test
    fun `the same packet from a second gateway is heard once`() {
        val mapper = MqttMapper()
        val p = sealed(0x1234, 77, data(PortNum.POSITION_APP, ByteArray(0)))
        assertEquals(1, mapper.map(TOPIC, envelope(p), 0L).filterIsInstance<MeshEvent.PacketHeard>().size)
        assertTrue(mapper.map("msh/US/2/e/LongFast/!0000cafe", envelope(p, gateway = "!0000cafe"), 1L).isEmpty())
        val next = sealed(0x1234, 78, data(PortNum.POSITION_APP, ByteArray(0)))
        assertEquals(1, mapper.map(TOPIC, envelope(next), 2L).filterIsInstance<MeshEvent.PacketHeard>().size)
    }

    @Test
    fun `a packet on a channel with no known key is a pitchless Encrypted packet`() {
        val secret = ByteArray(16) { 7 }
        val hash = ChannelKeys.hash("Secret", secret)
        val p = sealed(0x55, 1, data(PortNum.TEXT_MESSAGE_APP, "x".encodeToByteArray()), Seal(secret, hash))
        val e = MqttMapper().map("msh/US/2/e/Secret/!0000beef", envelope(p, "Secret"), 0L).heard()
        assertEquals(PacketKind.Encrypted, e.kind)
    }

    // The PSK field: a private channel decrypts once its key is given.
    @Test
    fun `a private channel decrypts with the key given for it`() {
        val secret = ByteArray(32) { (it * 3).toByte() }
        val hash = ChannelKeys.hash("Secret", secret)
        val p = sealed(0x55, 1, data(PortNum.TEXT_MESSAGE_APP, "x".encodeToByteArray()), Seal(secret, hash))
        val mapper = MqttMapper(listOf(ChannelKeys.DEFAULT, secret))
        assertEquals(PacketKind.Text, mapper.map("msh/US/2/e/Secret/!0000beef", envelope(p, "Secret"), 0L).heard().kind)
    }

    // Regression: a key whose hash matches by chance must not turn noise into a packet kind.
    @Test
    fun `a hash match whose plaintext is not a Data message stays Encrypted`() {
        val p = MeshPacket.Builder().from(0x66).id(9).channel(LONG_FAST_HASH)
            .encrypted(ByteArray(24) { 0xFF.toByte() }.toByteString()).build()
        assertEquals(PacketKind.Encrypted, MqttMapper().map(TOPIC, envelope(p), 0L).heard().kind)
    }

    @Test
    fun `a direct message encrypted to a public key stays Encrypted`() {
        // The channel hash still matches the default key, so only the flag keeps it from being decrypted.
        val plain = sealed(0x66, 9, data(PortNum.TEXT_MESSAGE_APP, "x".encodeToByteArray()))
        val pki = plain.newBuilder().pki_encrypted(true).build()
        assertEquals(PacketKind.Encrypted, MqttMapper().map(TOPIC, envelope(pki), 0L).heard().kind)
        assertEquals(PacketKind.Text, MqttMapper().map(TOPIC, envelope(plain), 0L).heard().kind)
    }

    // A gateway with encryption off publishes packets already decoded.
    @Test
    fun `a packet that arrives decoded is taken as it is`() {
        val p = decodedPacket(from = 0x77, port = PortNum.TELEMETRY_APP).newBuilder().id(3).build()
        assertEquals(PacketKind.Telemetry, MqttMapper().map(TOPIC, envelope(p), 0L).heard().kind)
    }

    // The channel field over MQTT is a hash, not the index PacketHeard.channel names.
    @Test
    fun `the channel hash is not reported as a channel index`() {
        val p = sealed(0x1234, 5, data(PortNum.TEXT_MESSAGE_APP, "x".encodeToByteArray()))
        assertNull(MqttMapper().map(TOPIC, envelope(p), 0L).heard().channel)
    }

    @Test
    fun `via MQTT follows the packet's own flag`() {
        val overAir = sealed(1, 1, data(PortNum.TEXT_MESSAGE_APP, ByteArray(0)))
        val bridged = sealed(2, 2, data(PortNum.TEXT_MESSAGE_APP, ByteArray(0))) { via_mqtt = true }
        val mapper = MqttMapper()
        assertEquals(false, mapper.map(TOPIC, envelope(overAir), 0L).heard().viaMqtt)
        assertEquals(true, mapper.map(TOPIC, envelope(bridged), 0L).heard().viaMqtt)
    }

    // The scene draws an orb only for a node it has seen; MQTT has no node database to announce it.
    @Test
    fun `a node heard for the first time is announced before its packet and only once`() {
        val mapper = MqttMapper()
        val first = mapper.map(TOPIC, envelope(sealed(0x99, 1, data(PortNum.ROUTING_APP, ByteArray(0)))), 0L)
        val seen = assertIs<MeshEvent.NodeSeen>(first[0])
        assertEquals(0x99L, seen.node)
        assertTrue(seen.firstThisSession)
        assertIs<MeshEvent.PacketHeard>(first[1])
        val again = mapper.map(TOPIC, envelope(sealed(0x99, 2, data(PortNum.ROUTING_APP, ByteArray(0)))), 1L)
        assertTrue(again.none { it is MeshEvent.NodeSeen })
    }

    @Test
    fun `NodeInfo and Position packets name and place the node`() {
        val mapper = MqttMapper()
        val user = User.Builder().long_name("Hilltop").short_name("HILL").hw_model(HardwareModel.RAK4631)
            .role(Config.DeviceConfig.Role.ROUTER).build()
        val named = mapper.map(
            TOPIC,
            envelope(sealed(0x42, 1, data(PortNum.NODEINFO_APP, User.ADAPTER.encode(user)))),
            0L,
        )
        val seen = named.filterIsInstance<MeshEvent.NodeSeen>().single()
        assertEquals("Hilltop", seen.name)
        assertEquals("ROUTER", seen.role)
        assertEquals("RAK4631", seen.hardware)
        assertTrue(seen.firstThisSession)
        val pos = Position.Builder().latitude_i(415_000_000).longitude_i(-876_000_000).build()
        val placed = mapper.map(
            TOPIC,
            envelope(sealed(0x42, 2, data(PortNum.POSITION_APP, Position.ADAPTER.encode(pos)))),
            1L,
        )
        val moved = placed.filterIsInstance<MeshEvent.NodeSeen>().single()
        assertEquals("Hilltop", moved.name, "a position keeps the name already known")
        assertEquals(41.5, moved.position!!.lat, 1e-9)
        assertEquals(-87.6, moved.position.lon, 1e-9)
        assertEquals(false, moved.firstThisSession)
    }

    @Test
    fun `a map report announces the node with its name role hardware and position`() {
        val report = MapReport.Builder().long_name("Lakeside").short_name("LAKE").role(Config.DeviceConfig.Role.CLIENT)
            .hw_model(HardwareModel.HELTEC_V3).latitude_i(418_800_000).longitude_i(-876_200_000).build()
        val p = decodedPacket(from = 0x31, port = PortNum.MAP_REPORT_APP, payload = MapReport.ADAPTER.encode(report))
            .newBuilder().id(4).build()
        val seen = assertIs<MeshEvent.NodeSeen>(MqttMapper().map("msh/US/2/map/", envelope(p), 0L).single())
        assertEquals("Lakeside", seen.name)
        assertEquals("CLIENT", seen.role)
        assertEquals("HELTEC_V3", seen.hardware)
        assertEquals(41.88, seen.position!!.lat, 1e-9)
    }

    @Test
    fun `device telemetry reports the node's health`() {
        val t = Telemetry.Builder().device_metrics(DeviceMetrics.Builder().battery_level(80).build()).build()
        val events = MqttMapper().map(
            TOPIC,
            envelope(sealed(0x42, 1, data(PortNum.TELEMETRY_APP, Telemetry.ADAPTER.encode(t)))),
            0L,
        )
        assertEquals(80, events.filterIsInstance<MeshEvent.Health>().single().batteryPct)
    }

    @Test
    fun `JSON topics and unreadable payloads are ignored`() {
        val mapper = MqttMapper()
        assertTrue(mapper.map("msh/US/2/json/LongFast/!0000beef", "{}".encodeUtf8().toByteArray(), 0L).isEmpty())
        assertTrue(mapper.map(TOPIC, byteArrayOf(0x0A, 0x7F, 0x01), 0L).isEmpty())
        assertTrue(mapper.map(TOPIC, ByteArray(0), 0L).isEmpty())
    }

    @Test
    fun `the root topic is subscribed with its regional subtopics and trimmed of wildcards`() {
        assertEquals(
            listOf("msh/US/2/e/#", "msh/US/2/map/#", "msh/US/+/2/e/#", "msh/US/+/2/map/#"),
            mqttSubscriptions(" msh/US/# "),
        )
        assertEquals("msh/EU_868", normalizeRootTopic("msh/EU_868/"))
    }

    // A root may itself hold /2/e/; the kind is read from the end of the topic.
    @Test
    fun `a map report under a root holding 2 e is still a map report`() {
        val report = MapReport.Builder().long_name("Lakeside").build()
        val p = decodedPacket(from = 0x31, port = PortNum.MAP_REPORT_APP, payload = MapReport.ADAPTER.encode(report))
            .newBuilder().id(4).build()
        val seen = assertIs<MeshEvent.NodeSeen>(MqttMapper().map("lab/2/e/test/2/map/", envelope(p), 0L).single())
        assertEquals("Lakeside", seen.name)
        val q = sealed(0x1234, 9, data(PortNum.TEXT_MESSAGE_APP, "x".encodeToByteArray()))
        assertEquals(
            PacketKind.Text,
            MqttMapper().map("lab/2/map/x/2/e/LongFast/!0000beef", envelope(q), 0L).heard().kind,
        )
    }

    // One gateway may lack the key while another publishes the same packet decoded.
    @Test
    fun `a decoded copy of a packet already heard names the node without sounding again`() {
        val secret = ByteArray(16) { 7 }
        val hash = ChannelKeys.hash("Secret", secret)
        val user = User.Builder().long_name("Hilltop").short_name("HILL").build()
        val payload = data(PortNum.NODEINFO_APP, User.ADAPTER.encode(user))
        val sealedCopy = sealed(0x42, 1, payload, Seal(secret, hash))
        val mapper = MqttMapper()
        mapper.map("msh/US/2/e/Secret/!0000beef", envelope(sealedCopy, "Secret"), 0L)
        val decodedCopy = sealedCopy.newBuilder().encrypted(ByteString.EMPTY).decoded(payload).build()
        val copy = mapper.map("msh/US/2/e/Secret/!0000cafe", envelope(decodedCopy, "Secret", "!0000cafe"), 1L)
        assertEquals("Hilltop", copy.filterIsInstance<MeshEvent.NodeSeen>().single().name)
        assertTrue(copy.none { it is MeshEvent.PacketHeard })
    }

    private fun overAir(p: MeshPacket, snr: Float = 0f, rssi: Int = 0, relay: Int = 0): MeshPacket =
        p.newBuilder().rx_snr(snr).rx_rssi(rssi).relay_node(relay).build()

    private fun List<MeshEvent>.hearings() = filterIsInstance<MeshEvent.Hearing>()

    // A gateway that heard a packet at hop 0 heard its origin directly: that is a real edge, the topic's gateway end.
    @Test
    fun `a packet a gateway heard at hop 0 is a hearing of its origin by the gateway`() {
        val p = overAir(
            sealed(0x1234, 77, data(PortNum.POSITION_APP, ByteArray(0))) { hops(3, 3) },
            snr = 6.25f,
            rssi = -90,
        )
        val events = MqttMapper().map(TOPIC, envelope(p), 5L)
        assertEquals(listOf(MeshEvent.Hearing(0x1234L, 0xbeefL, 6.25f, 5L)), events.hearings())
        assertEquals(1, events.filterIsInstance<MeshEvent.PacketHeard>().size)
    }

    // Regression: the de-duplication drops a second gateway's copy for sound, but that gateway's hearing is its own.
    @Test
    fun `every gateway's copy is a hearing though only the first sounds`() {
        val mapper = MqttMapper()
        val p = overAir(sealed(0x1234, 77, data(PortNum.POSITION_APP, ByteArray(0))) { hops(3, 3) })
        mapper.map(TOPIC, envelope(p), 0L)
        val second = mapper.map("msh/US/2/e/LongFast/!0000cafe", envelope(p, gateway = "!0000cafe"), 1L)
        assertEquals(listOf(MeshEvent.Hearing(0x1234L, 0xcafeL, null, 1L)), second.hearings())
        assertTrue(second.none { it is MeshEvent.PacketHeard })
    }

    @Test
    fun `a relayed packet is a hearing of the relay its byte names and nothing when no known node matches`() {
        val mapper = MqttMapper()
        mapper.map(TOPIC, envelope(sealed(0x5501, 1, data(PortNum.POSITION_APP, ByteArray(0)))), 0L)
        val relayed = overAir(
            sealed(0x1234, 2, data(PortNum.POSITION_APP, ByteArray(0))) { hops(3, 2) },
            snr = -4f,
            relay = 0x01,
        )
        assertEquals(
            listOf(MeshEvent.Hearing(0x5501L, 0xbeefL, -4f, 2L)),
            mapper.map(TOPIC, envelope(relayed), 2L).hearings(),
        )
        val unknown = overAir(
            sealed(0x1234, 3, data(PortNum.POSITION_APP, ByteArray(0))) { hops(3, 2) },
            relay = 0x77,
        )
        assertTrue(mapper.map(TOPIC, envelope(unknown), 3L).hearings().isEmpty())
    }

    // via_mqtt means the gateway's node took the packet from MQTT, not the air; a gateway's own packet is no hearing.
    @Test
    fun `a packet that reached the gateway over MQTT or that the gateway sent itself is no hearing`() {
        val viaMqtt = sealed(
            0x1234,
            4,
            data(PortNum.POSITION_APP, ByteArray(0)),
        ) {
            hop_start = 3
            hop_limit = 3
            via_mqtt = true
        }
        assertTrue(MqttMapper().map(TOPIC, envelope(viaMqtt), 0L).hearings().isEmpty())
        val own = sealed(0xbeef, 5, data(PortNum.POSITION_APP, ByteArray(0))) { hops(3, 3) }
        assertTrue(MqttMapper().map(TOPIC, envelope(own), 0L).hearings().isEmpty())
        val unknownHops = sealed(0x1234, 6, data(PortNum.POSITION_APP, ByteArray(0))) { hops(0, 0) }
        assertTrue(MqttMapper().map(TOPIC, envelope(unknownHops), 0L).hearings().isEmpty())
    }

    @Test
    fun `a gateway id is a bang and eight hex digits`() {
        assertEquals(0xdeadbeefL, gatewayNode("!deadbeef"))
        assertEquals(0xbeefL, gatewayNode("!0000beef"))
        assertNull(gatewayNode(""))
        assertNull(gatewayNode("deadbeef"))
        assertNull(gatewayNode("!beef"))
        assertNull(gatewayNode("!zzzzzzzz"))
        assertNull(gatewayNode("!00000000"))
        assertNull(gatewayNode("!ffffffff"))
    }
}
