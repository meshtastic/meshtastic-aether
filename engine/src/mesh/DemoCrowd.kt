package org.meshtastic.aether.mesh

/**
 * A convention crowd behind the demo's story: an hour of the meshtastic-mcp `defcon` sim (`scripts/demo-crowd.py`)
 * squeezed into the script's traffic window and moved onto its origin. Several hundred nodes are already in the node
 * DB when a pass starts, so none of them is welcomed; their traffic swells and settles with the script's pace, and it
 * is heavy with encrypted and MQTT-relayed packets as at a real con. The crowd sends no environment readings, so the
 * script's front still owns the weather. Pure data, the same events on every call.
 */
internal object DemoCrowd {
    /** The crowd joins the node DB over this stretch after the pass starts, ahead of its first packet. */
    const val JOIN_FROM_MS = 2_000L
    const val JOIN_UNTIL_MS = 10_000L

    /** The crowd leaves over the rest, around the script's own nodes. */
    const val LEAVE_FROM_MS = 256_000L
    const val LEAVE_UNTIL_MS = 296_000L

    private const val NUM = 0
    private const val NAME = 1
    private const val ROLE = 2
    private const val HARDWARE = 3
    private const val LAT = 4
    private const val LON = 5
    private const val MICRODEGREES = 1e6

    private const val OFFSET = 0
    private const val SENDER = 1
    private const val KIND = 2
    private const val SNR = 3
    private const val RSSI = 4
    private const val HOPS = 5
    private const val MQTT = 6
    private const val BYTES = 7
    private const val CHANNEL = 8
    private const val TEXT = 9
    private const val RELAY = 10
    private const val PATH = 11
    private const val QUARTER_DB = 4f

    private val KINDS = mapOf(
        "T" to PacketKind.Text,
        "P" to PacketKind.Position,
        "M" to PacketKind.Telemetry,
        "I" to PacketKind.NodeInfo,
        "R" to PacketKind.Routing,
        "U" to PacketKind.Traceroute,
        "N" to PacketKind.NeighborInfo,
        "O" to PacketKind.Other,
        "E" to PacketKind.Encrypted,
    )

    private class Node(val num: Long, val name: String?, val position: GeoPoint?, val role: String?, val hw: String?)

    private val nodes: List<Node> by lazy {
        DEMO_CROWD_NODES.map { row ->
            val f = row.split('\t')
            val lat = f[LAT].toIntOrNull()
            val lon = f[LON].toIntOrNull()
            Node(
                num = f[NUM].toLong(),
                name = f[NAME].ifEmpty { null },
                position = if (lat != null && lon != null) GeoPoint(lat / MICRODEGREES, lon / MICRODEGREES) else null,
                role = f[ROLE].ifEmpty { null },
                hw = f[HARDWARE].ifEmpty { null },
            )
        }
    }

    /** Every packet, with the route or neighbor report it carries, at its offset from the pass start. */
    private val traffic: List<MeshEvent> by lazy { DEMO_CROWD_PACKETS.flatMap(::parsePacket) }

    val nodeCount: Int get() = nodes.size

    fun nodeNum(i: Int): Long = nodes[i].num

    private fun parsePacket(row: String): List<MeshEvent> {
        val f = row.split(' ')
        val at = f[OFFSET].toLong()
        val kind = KINDS.getValue(f[KIND])
        val heard = MeshEvent.PacketHeard(
            from = nodeNum(f[SENDER].toInt()),
            kind = kind,
            snr = f[SNR].toIntOrNull()?.let { it / QUARTER_DB },
            rssi = f[RSSI].toIntOrNull(),
            hopsTaken = f[HOPS].toInt().takeIf { it >= 0 },
            viaMqtt = f[MQTT] == "1",
            atMillis = at,
            relayByte = f[RELAY].toInt().takeIf { it != 0 },
            payloadBytes = f[BYTES].toInt(),
            textLength = f[TEXT].toInt().takeIf { it >= 0 },
            channel = f[CHANNEL].toInt().takeIf { it >= 0 },
        )
        val path = f.getOrNull(PATH)?.split(',')?.map { nodeNum(it.toInt()) } ?: return listOf(heard)
        return when (kind) {
            PacketKind.Traceroute -> listOf(heard, MeshEvent.Route(path, at))
            PacketKind.NeighborInfo -> listOf(heard, MeshEvent.Neighbors(path.first(), path.drop(1), at))
            else -> listOf(heard)
        }
    }

    private fun stagger(i: Int, fromMs: Long, untilMs: Long): Long = fromMs + (untilMs - fromMs) * i / nodes.size

    /** Every crowd event of one pass, in time order, with `atMillis = base + offset`. */
    fun events(base: Long): List<MeshEvent> {
        val out = ArrayList<MeshEvent>(traffic.size + 2 * nodes.size)
        nodes.forEachIndexed { i, n ->
            out += MeshEvent.NodeSeen(
                n.num, n.name, n.position, firstThisSession = false,
                atMillis = base + stagger(i, JOIN_FROM_MS, JOIN_UNTIL_MS), role = n.role, hardware = n.hw,
            )
        }
        for (e in traffic) out += e.shiftedBy(base)
        nodes.forEachIndexed { i, n ->
            out += MeshEvent.NodeGone(n.num, base + stagger(i, LEAVE_FROM_MS, LEAVE_UNTIL_MS))
        }
        return out.sortedBy { it.atMillis }
    }

    private fun MeshEvent.shiftedBy(base: Long): MeshEvent = when (this) {
        is MeshEvent.PacketHeard -> copy(atMillis = atMillis + base)
        is MeshEvent.Route -> copy(atMillis = atMillis + base)
        is MeshEvent.Neighbors -> copy(atMillis = atMillis + base)
        else -> error("the crowd's traffic is packets, routes and neighbor reports")
    }
}
