package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.resolveRelay

/**
 * The faint lines between nodes that heard each other, one per node pair, each fading unless it is heard again. The
 * least recently heard goes first past the cap.
 */
internal class EdgeSet(private val sampleRate: Int) {
    private val map = LinkedHashMap<Pair<Long, Long>, Edge>()

    val values: Collection<Edge> get() = map.values

    /**
     * Adds or refreshes the edge between [a] and [b] when both are known to [roster], heard at [snrDb] when known. A
     * refresh moves the edge's weight halfway toward the new reading; one with no SNR keeps the weight it had.
     */
    fun add(a: Long, b: Long, frame: Long, roster: OrbRoster, snrDb: Float? = null) {
        if (a == b || !roster.isKnown(a) || !roster.isKnown(b)) return
        val key = Pair(minOf(a, b), maxOf(a, b))
        val edge = map.remove(key)
        if (edge != null) {
            edge.refreshedFrame = frame
            if (snrDb != null) edge.weight += (EdgeLook.weight(snrDb) - edge.weight) * EdgeLook.REFRESH_BLEND
            map[key] = edge
            return
        }
        map[key] = Edge(key.first, key.second, frame, EdgeLook.weight(snrDb))
        if (map.size > SceneModel.MAX_EDGES) map.remove(map.keys.first())
    }

    /**
     * The hearing a packet our own node took off the air shows: from its origin when it took no hops, else from the
     * last relay when its byte names one known node. A packet that reached our node over MQTT was not heard here.
     */
    fun heardHere(e: MeshEvent.PacketHeard, frame: Long, roster: OrbRoster) {
        val self = roster.selfNode ?: return
        if (e.viaMqtt || e.from == self) return
        val speaker = if (e.hopsTaken == 0) e.from else resolveRelay(roster.nodes, e.relayByte, e.from, self)
        speaker?.let { add(it, self, frame, roster, e.snr) }
    }

    /** A neighbor report: its node heard each neighbor, at the SNR the report holds for it. */
    fun neighbors(e: MeshEvent.Neighbors, frame: Long, roster: OrbRoster) {
        for (n in e.neighbors) add(e.node, n, frame, roster, e.snrDb[n])
    }

    /** A traceroute: each leg is a hearing, at that leg's SNR. */
    fun route(e: MeshEvent.Route, frame: Long, roster: OrbRoster) {
        for (i in 0 until e.nodes.size - 1) add(e.nodes[i], e.nodes[i + 1], frame, roster, e.snrDb.getOrNull(i))
    }

    /** 1.0 when heard at [frame], fading linearly to 0 over [SceneModel.EDGE_FADE_SECONDS]. */
    fun fade(edge: Edge, frame: Long): Double =
        (1.0 - (frame - edge.refreshedFrame).coerceAtLeast(0L).toDouble() / sampleRate / SceneModel.EDGE_FADE_SECONDS)
            .coerceIn(0.0, 1.0)

    /** How much an edge shows and pulls at [frame]: its [fade] times its weight, 0..1. */
    fun glow(edge: Edge, frame: Long): Double = fade(edge, frame) * edge.weight

    /** Drops the edges fully faded by [frame]. */
    fun expire(frame: Long) {
        map.values.removeAll { (frame - it.refreshedFrame).toDouble() / sampleRate >= SceneModel.EDGE_FADE_SECONDS }
    }
}

/** How strongly an edge shows and pulls, from the SNR its hearing was received at. */
internal object EdgeLook {
    /** The SNR in dB that reads as the faintest hearing, near LoRa's decoding floor. */
    const val SNR_FLOOR_DB = -20.0

    /** The SNR in dB that reads as the clearest hearing. */
    const val SNR_CEILING_DB = 10.0

    /** The weight of the faintest hearing: still visible, never gone. */
    const val MIN_WEIGHT = 0.3

    /** The weight of a hearing with no SNR: halfway between the faintest and the clearest. */
    const val UNKNOWN_WEIGHT = (MIN_WEIGHT + 1.0) / 2

    /** How far one new reading moves a known edge's weight. */
    const val REFRESH_BLEND = 0.5

    /** [MIN_WEIGHT]..1, linear in [snrDb] from the floor to the ceiling; [UNKNOWN_WEIGHT] when null or not finite. */
    fun weight(snrDb: Float?): Double {
        val snr = snrDb?.toDouble()?.takeIf { it.isFinite() } ?: return UNKNOWN_WEIGHT
        val t = ((snr - SNR_FLOOR_DB) / (SNR_CEILING_DB - SNR_FLOOR_DB)).coerceIn(0.0, 1.0)
        return MIN_WEIGHT + (1.0 - MIN_WEIGHT) * t
    }
}
