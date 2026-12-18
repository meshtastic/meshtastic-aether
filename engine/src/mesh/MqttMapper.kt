package org.meshtastic.aether.mesh

import com.squareup.wire.ProtoAdapter
import org.meshtastic.proto.Data
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.MapReport
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.ServiceEnvelope
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User

/**
 * Turns the ServiceEnvelopes a Meshtastic MQTT broker carries into [MeshEvent]s. Gateways publish a packet once each,
 * so a packet heard by several sounds once; a packet on a channel whose key [keys] holds is decrypted, and one on any
 * other channel is a pitchless Encrypted packet. There is no node database over MQTT, so names, positions, roles and
 * hardware come from the NodeInfo, Position and map report packets themselves.
 *
 * Not thread-safe: one collector feeds it.
 */
internal class MqttMapper(keys: List<ByteArray> = listOf(ChannelKeys.DEFAULT)) {
    private val ciphers = keys.map { it to Aes(it) }
    private val recent = RecentPackets(DEDUP_WINDOW)
    private val nodes = NodeBook(MAX_NODES)

    /** The events in the envelope [payload] that arrived on [topic]; empty for other topics and unreadable payloads. */
    fun map(topic: String, payload: ByteArray, nowMillis: Long): List<MeshEvent> {
        val kind = topicKind(topic)
        val envelope = kind?.let { decodeOrNull(ServiceEnvelope.ADAPTER, payload) }
        val raw = envelope?.packet?.takeIf { it.from != 0 }
        val events = when {
            kind == null || envelope == null || raw == null -> return emptyList()
            !recent.firstSighting(raw.from.toNodeNum(), raw.id.toNodeNum()) -> copyFacts(kind, raw, nowMillis)
            kind == TopicKind.Map -> listOfNotNull(mapReport(decrypt(raw, envelope.channel_id), nowMillis))
            else -> packetEvents(decrypt(raw, envelope.channel_id), nowMillis)
        }
        val hearing = if (kind == TopicKind.Encrypted) hearing(raw, envelope.gateway_id, nowMillis) else null
        return if (hearing == null) events else events + hearing
    }

    /**
     * Who the gateway [gatewayId] heard over the air when it published [p]: the origin when the packet took no hops,
     * else the last relay when its byte names one known node. Every gateway's copy counts, the duplicates too, since
     * each is a separate hearing. Null for a packet the gateway's node took from MQTT itself, its own packets, and an
     * unknown or ambiguous relay.
     */
    private fun hearing(p: MeshPacket, gatewayId: String, nowMillis: Long): MeshEvent.Hearing? {
        val gateway = gatewayNode(gatewayId)?.takeIf { !p.via_mqtt && it != p.from.toNodeNum() } ?: return null
        val speaker = speakerTo(p, gateway)
        val snr = if (p.rx_snr == 0f && (p.rx_rssi ?: 0) == 0) null else p.rx_snr
        return speaker?.let { MeshEvent.Hearing(it, gateway, snr, nowMillis) }
    }

    /** The node [listener] took [p] from: its origin at hop 0, else the one known node its relay byte names. */
    private fun speakerTo(p: MeshPacket, listener: Long): Long? {
        val from = p.from.toNodeNum()
        val hops = if (p.hop_start == 0) null else (p.hop_start - p.hop_limit).coerceAtLeast(0)
        return if (hops == 0) from else resolveRelay(nodes.known, p.relay_node.toNodeNum().lowByte(), from, listener)
    }

    /**
     * A copy another gateway published already decoded can name a node the first, encrypted copy could not: its facts
     * count, its sound does not. Only decoded copies are read, so the firehose's duplicates cost no decryption.
     */
    private fun copyFacts(kind: TopicKind, raw: MeshPacket, nowMillis: Long): List<MeshEvent> {
        if (raw.decoded == null || kind != TopicKind.Encrypted) return emptyList()
        return listOfNotNull(nodes.learn(raw.from.toNodeNum(), raw)?.seen(nowMillis))
    }

    private fun packetEvents(p: MeshPacket, nowMillis: Long): List<MeshEvent> {
        val from = p.from.toNodeNum()
        val out = ArrayList<MeshEvent>()
        val seen = nodes.learn(from, p)?.seen(nowMillis) ?: nodes.firstHeard(from, nowMillis)
        if (seen != null) out += seen
        val heard = if (p.decoded != null) {
            PacketMapper.map(p, nowMillis)
        } else {
            RawFrameMapper.map(org.meshtastic.proto.FromRadio.Builder().packet(p).build(), nowMillis)
        }
        // The channel field over MQTT is the channel hash, not an index; via_mqtt is the packet's own flag, so a packet
        // only a gateway heard over the air keeps the sound of one heard over the air.
        heard?.let { out += it.copy(channel = null) }
        p.toNeighbors(nowMillis)?.let { out += it }
        p.toRoute(nowMillis)?.let { out += it }
        p.payloadOn(PortNum.TELEMETRY_APP, Telemetry.ADAPTER)?.let { t ->
            t.toEnvironment(from, nowMillis)?.let { out += it }
            t.toHealth(from, nowMillis)?.let { out += it }
        }
        return out
    }

    private fun mapReport(p: MeshPacket, nowMillis: Long): MeshEvent.NodeSeen? {
        val report = p.payloadOn(PortNum.MAP_REPORT_APP, MapReport.ADAPTER) ?: return null
        return nodes.report(p.from.toNodeNum(), report)?.seen(nowMillis)
    }

    /**
     * [p] with its payload decrypted when one of [keys] is the key of [channelName] (its hash matches the packet's
     * channel field) and the plaintext reads as a Data message; otherwise [p] as it came.
     */
    private fun decrypt(p: MeshPacket, channelName: String): MeshPacket {
        val cipher = p.encrypted?.toByteArray()?.takeIf { it.isNotEmpty() && p.decoded == null && !p.pki_encrypted }
            ?: return p
        val nonce = packetNonce(p.id.toNodeNum(), p.from.toNodeNum())
        val data = ciphers.asSequence()
            .filter { (key, _) -> ChannelKeys.hash(channelName, key) == (p.channel and HASH_MASK) }
            .mapNotNull { (_, aes) -> decodeOrNull(Data.ADAPTER, aesCtr(aes, nonce, cipher)) }
            .firstOrNull { it.portnum != PortNum.UNKNOWN_APP && it.unknownFields.size == 0 }
        return if (data == null) p else p.newBuilder().decoded(data).build()
    }

    private companion object {
        /** Packets remembered for de-duplication: well over a busy region's packets in the minutes a flood lasts. */
        const val DEDUP_WINDOW = 4096

        /** Nodes whose name and position are remembered; the oldest is forgotten past this. */
        const val MAX_NODES = 4096

        const val HASH_MASK = 0xFF
    }
}

private enum class TopicKind { Encrypted, Map }

/**
 * `<root>/2/e/<channel>/<gateway>` carries protobuf packets and `<root>/2/map/` map reports; JSON is skipped. Read from
 * the end, so a root that itself holds `/2/e/` or `/2/map/` is not taken for the kind.
 */
private fun topicKind(topic: String): TopicKind? {
    val levels = topic.trimEnd('/').split('/')
    return when {
        levels.endsWith(MAP_LEVELS) || levels.dropLast(1).endsWith(MAP_LEVELS) -> TopicKind.Map
        levels.dropLast(2).endsWith(ENCRYPTED_LEVELS) -> TopicKind.Encrypted
        else -> null
    }
}

private val MAP_LEVELS = listOf("2", "map")

/** An encrypted packet's topic ends in `2/e/<channel>/<gateway>`. */
private val ENCRYPTED_LEVELS = listOf("2", "e")

private fun List<String>.endsWith(tail: List<String>) = size >= tail.size && subList(size - tail.size, size) == tail

private fun <T> decodeOrNull(adapter: ProtoAdapter<T>, bytes: ByteArray): T? = try {
    adapter.decode(bytes)
} catch (_: Exception) {
    null
}

private fun <T> MeshPacket.payloadOn(port: PortNum, adapter: ProtoAdapter<T>): T? {
    val data = decoded?.takeIf { it.portnum == port } ?: return null
    return decodeOrNull(adapter, data.payload.toByteArray())
}

/**
 * The topic filters for [root], a root topic such as `msh/US`: its protobuf packets and map reports, and the same one
 * level down, where regional roots such as `msh/US/CA` publish.
 */
fun mqttSubscriptions(root: String): List<String> {
    val r = normalizeRootTopic(root)
    return listOf("$r/2/e/#", "$r/2/map/#", "$r/+/2/e/#", "$r/+/2/map/#")
}

/** [root] without spaces, a trailing slash or a trailing `#` wildcard: `msh/US/#` and `msh/US/` are `msh/US`. */
fun normalizeRootTopic(root: String): String = root.trim().removeSuffix("#").trimEnd('/')

/** The last [capacity] (sender, packet id) pairs; a pair seen again within them is a copy from another gateway. */
private class RecentPackets(private val capacity: Int) {
    private val ring = LongArray(capacity)
    private var next = 0
    private var filled = 0
    private val members = HashSet<Long>()

    fun firstSighting(from: Long, id: Long): Boolean {
        val key = (from shl ID_BITS) xor id
        return when {
            id == 0L -> true

            key in members -> false

            else -> {
                if (filled == capacity) members.remove(ring[next]) else filled++
                ring[next] = key
                members += key
                next = (next + 1) % capacity
                true
            }
        }
    }

    private companion object {
        const val ID_BITS = 32
    }
}

/** What MQTT has told about one node. */
private data class NodeFacts(
    val node: Long,
    val name: String? = null,
    val position: GeoPoint? = null,
    val role: String? = null,
    val hardware: String? = null,
    val announced: Boolean = false,
) {
    fun seen(nowMillis: Long) = MeshEvent.NodeSeen(node, name, position, !announced, nowMillis, role, hardware)
}

/** The nodes heard this session, at most [capacity], forgetting the least recently heard. */
private class NodeBook(private val capacity: Int) {
    private val facts = LinkedHashMap<Long, NodeFacts>()

    /** Every node remembered. */
    val known: Collection<Long> get() = facts.keys

    /** A NodeSeen for a node heard for the first time with nothing to say about it yet; null for a known node. */
    fun firstHeard(node: Long, nowMillis: Long): MeshEvent.NodeSeen? {
        if (touch(node) != null) return null
        val f = NodeFacts(node)
        put(f.copy(announced = true))
        return f.seen(nowMillis)
    }

    /** The node's facts after [p], when it carried a User or Position that changed them; else null. */
    fun learn(node: Long, p: MeshPacket): NodeFacts? {
        val user = p.payloadOn(PortNum.NODEINFO_APP, User.ADAPTER)
        val position = p.payloadOn(PortNum.POSITION_APP, Position.ADAPTER)?.let {
            geo(it.latitude_i, it.longitude_i, it.altitude)
        }
        if (user == null && position == null) return null
        val old = touch(node) ?: NodeFacts(node)
        val updated = old.copy(
            name = user?.let { nameOf(it.long_name, it.short_name) } ?: old.name,
            role = user?.role?.name ?: old.role,
            hardware = user?.hw_model?.takeIf { it != HardwareModel.UNSET }?.name ?: old.hardware,
            position = position ?: old.position,
        )
        return changed(old, updated)
    }

    fun report(node: Long, r: MapReport): NodeFacts? {
        val old = touch(node) ?: NodeFacts(node)
        val updated = old.copy(
            name = nameOf(r.long_name, r.short_name) ?: old.name,
            role = r.role.name,
            hardware = r.hw_model.takeIf { it != HardwareModel.UNSET }?.name ?: old.hardware,
            position = geo(r.latitude_i, r.longitude_i, r.altitude.takeIf { it != 0 }) ?: old.position,
        )
        return changed(old, updated)
    }

    /** Stores [updated] and returns it as it was before being marked announced, or null when nothing changed. */
    private fun changed(old: NodeFacts, updated: NodeFacts): NodeFacts? {
        if (old.announced && updated == old) return null
        put(updated.copy(announced = true))
        return updated
    }

    private fun touch(node: Long): NodeFacts? = facts.remove(node)?.also { facts[node] = it }

    private fun put(f: NodeFacts) {
        facts.remove(f.node)
        facts[f.node] = f
        if (facts.size > capacity) facts.remove(facts.keys.first())
    }
}

/** A gateway id as MQTT spells it, `!` and eight hex digits, as a node number; null for anything else. */
internal fun gatewayNode(id: String): Long? {
    if (id.length != GATEWAY_ID_LENGTH || id[0] != '!') return null
    return id.substring(1).toLongOrNull(HEX)?.takeIf { it != 0L && it != BROADCAST_NUM }
}

private const val GATEWAY_ID_LENGTH = 9
private const val HEX = 16

private fun nameOf(long: String, short: String): String? =
    long.takeIf { it.isNotBlank() } ?: short.takeIf { it.isNotBlank() }

/** A position from degrees times 1e7; null when absent, both 0 (unset), or outside valid coordinates. */
private fun geo(latE7: Int?, lonE7: Int?, altitude: Int?): GeoPoint? {
    val unset = latE7 == 0 && lonE7 == 0
    if (latE7 == null || lonE7 == null || unset) return null
    val lat = latE7 * E7
    val lon = lonE7 * E7
    return if (lat in MIN_LAT..MAX_LAT && lon in MIN_LON..MAX_LON) GeoPoint(lat, lon, altitude) else null
}

private const val E7 = 1e-7
private const val MIN_LAT = -90.0
private const val MAX_LAT = 90.0
private const val MIN_LON = -180.0
private const val MAX_LON = 180.0
