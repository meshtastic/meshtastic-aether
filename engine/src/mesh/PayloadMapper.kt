package org.meshtastic.aether.mesh

import com.squareup.wire.ProtoAdapter
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery

/** The decoded payload when the packet is on [port]; null for other ports and undecodable payloads. */
private fun <T> MeshPacket.payloadOn(port: PortNum, adapter: ProtoAdapter<T>): T? {
    val data = decoded?.takeIf { it.portnum == port } ?: return null
    return try {
        adapter.decode(data.payload)
    } catch (_: Exception) {
        null
    }
}

/** A decoded NeighborInfo payload as an edge list; null for other ports, empty reports and undecodable payloads. */
internal fun MeshPacket.toNeighbors(nowMillis: Long): MeshEvent.Neighbors? {
    val info = payloadOn(PortNum.NEIGHBORINFO_APP, NeighborInfo.ADAPTER) ?: return null
    val reporter = info.node_id.takeIf { it != 0 }?.toNodeNum() ?: from.toNodeNum()
    val kept = info.neighbors.filter { it.node_id.toNodeNum().let { n -> n != 0L && n != reporter } }
    val heard = kept.map { it.node_id.toNodeNum() }.distinct()
    // A neighbor's snr is a plain proto3 float: 0 is what an unset field reads as, so it says nothing.
    val snr = kept.filter { it.snr != 0f && it.snr.isFinite() }.associate { it.node_id.toNodeNum() to it.snr }
    return if (heard.isEmpty()) null else MeshEvent.Neighbors(reporter, heard, nowMillis, snr)
}

/**
 * A decoded traceroute payload as a path, requester first, with the SNR of each leg toward the destination. The route
 * list holds the hops between the two ends; a reply (request_id set) travels from `from` back to `to`, so the
 * requester is `to`. `snr_towards` holds one entry per leg in quarter dB, INT8_MIN where unknown.
 */
internal fun MeshPacket.toRoute(nowMillis: Long): MeshEvent.Route? {
    val discovery = payloadOn(PortNum.TRACEROUTE_APP, RouteDiscovery.ADAPTER) ?: return null
    val hops = discovery.route.map { it.toNodeNum() }
    val isReply = (decoded?.request_id ?: 0) != 0
    val ends = if (isReply) to.toNodeNum() to from.toNodeNum() else from.toNodeNum() to to.toNodeNum()
    val full = listOf(ends.first) + hops + listOf(ends.second)
    val path = ArrayList<Long>()
    val legs = ArrayList<Float?>()
    for ((i, node) in full.withIndex()) {
        if (node == 0L || node == BROADCAST_NUM) continue
        // The leg into this node is known only when the node before it was kept too.
        if (path.isNotEmpty()) legs += if (path.last() == full[i - 1]) legSnr(discovery.snr_towards, i - 1) else null
        path += node
    }
    val snr = if (legs.all { it == null }) emptyList() else legs
    return if (path.size >= 2) MeshEvent.Route(path, nowMillis, snr) else null
}

/** Leg [i]'s SNR in dB from quarter-dB [snr], or null when it is missing or the firmware's unknown marker. */
private fun legSnr(snr: List<Int>, i: Int): Float? =
    snr.getOrNull(i)?.takeIf { it != UNKNOWN_SNR }?.let { it / SNR_QUARTERS_PER_DB }

/** INT8_MIN: the firmware's marker for a leg whose SNR it did not record. */
private const val UNKNOWN_SNR = -128
private const val SNR_QUARTERS_PER_DB = 4f
