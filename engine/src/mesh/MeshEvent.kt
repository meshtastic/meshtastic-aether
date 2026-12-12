package org.meshtastic.aether.mesh

import kotlinx.coroutines.flow.Flow

/** A WGS84 position: [lat] in -90..90 and [lon] in -180..180, both in degrees. */
data class GeoPoint(val lat: Double, val lon: Double, val altitudeM: Int? = null)

/** What a heard packet carries; [Encrypted] is a packet the radio could not decode (a channel we have no key for). */
enum class PacketKind { Text, Position, Telemetry, NodeInfo, Routing, Traceroute, NeighborInfo, Other, Encrypted }

/** Where the radio link stands; [Simulated] and [Replaying] stand in for a link when no radio is used. */
enum class ConnectionState { Connecting, WarmingUp, Connected, Simulated, Replaying, Lost }

/** App-level mesh events; nothing downstream of a [MeshSource] sees a protobuf. Times are epoch millis. */
sealed interface MeshEvent {
    val atMillis: Long

    /** [hopsTaken] is null when the origin's hop_start was 0 (old firmware): unknown, not direct. */
    data class PacketHeard(
        val from: Long,
        val kind: PacketKind,
        val snr: Float?,
        val rssi: Int?,
        val hopsTaken: Int?,
        val viaMqtt: Boolean,
        override val atMillis: Long,
        /**
         * Destination node number; null when unknown. Firmware forwards only broadcasts and packets addressed to us.
         */
        val to: Long? = null,
        /**
         * Low byte (0..255) of the node that relayed the packet last; null when the packet came straight from its
         * origin.
         */
        val relayByte: Int? = null,
        /** True for a unicast addressed to our own node. */
        val toUs: Boolean = false,
        /** Payload size in bytes; null when unknown. */
        val payloadBytes: Int? = null,
        /** Channel index the packet arrived on; null when unknown. */
        val channel: Int? = null,
        /** True for a routing report that a delivery failed: no route, the retransmits ran out, or it timed out. */
        val routingFailure: Boolean = false,
        /**
         * True when the sender is over its [SenderLimit] rate: the packet counts toward the mood and the stats, but
         * is neither played nor drawn.
         */
        val limited: Boolean = false,
    ) : MeshEvent

    /**
     * A node learned of, with its name and position when known; [firstThisSession] is true the first time since
     * launch.
     */
    data class NodeSeen(
        val node: Long,
        val name: String?,
        val position: GeoPoint?,
        val firstThisSession: Boolean,
        override val atMillis: Long,
        /** Device role name as the proto spells it (for example "ROUTER", "TRACKER"); null when unknown. */
        val role: String? = null,
        /** Hardware model name as the proto spells it (for example "HELTEC_V3"); null when unknown. */
        val hardware: String? = null,
        /** When the node was last heard, epoch millis, from the radio's node database; null when unknown or over MQTT. */
        val lastHeardMillis: Long? = null,
        /** SNR in dB the radio last heard the node at; null when unknown. */
        val snrDb: Float? = null,
        /** Hops the node's last packet took to reach the radio; null when unknown. */
        val hopsAway: Int? = null,
    ) : MeshEvent

    /** A node dropped from the radio's node database. */
    data class NodeGone(val node: Long, override val atMillis: Long) : MeshEvent

    /** An environment sensor reading from [node]; every field is null when absent: C, percent 0..100, hPa, m/s, lux. */
    data class Environment(
        val node: Long,
        val temperatureC: Float?,
        val humidityPct: Float?,
        val pressureHpa: Float?,
        val windMps: Float?,
        val lux: Float?,
        override val atMillis: Long,
        val windDirectionDeg: Float? = null,
        val windGustMps: Float? = null,
        val windLullMps: Float? = null,
    ) : MeshEvent

    /** Our radio's own load: channel and transmit air utilization, each percent 0..100 or null. */
    data class Vitals(val channelUtilPct: Float?, val airUtilTxPct: Float?, override val atMillis: Long) : MeshEvent

    /** The link changed to [state]. */
    data class Connection(
        val state: ConnectionState,
        override val atMillis: Long,
        /**
         * The LoRa spreading factor (7..12) our radio runs, which sets the SNR floor it can demodulate, sent with the
         * warming-up state; null when unknown, as always over MQTT.
         */
        val spreadFactor: Int? = null,
    ) : MeshEvent

    /** A node's DeviceMetrics: battery 0..100 (101 means externally powered), voltage in volts, uptime in seconds. */
    data class Health(
        val node: Long,
        val batteryPct: Int?,
        val voltage: Float?,
        val uptimeSeconds: Long?,
        override val atMillis: Long,
        /** Percent of the time this node hears the channel busy; carried by nearly every node's device metrics. */
        val channelUtilPct: Float? = null,
        /** Percent of the last hour this node spent transmitting. */
        val airUtilTxPct: Float? = null,
    ) : MeshEvent

    /**
     * Our own node's LocalStats; counters are cumulative since boot, so consumers take deltas and watch
     * [uptimeSeconds] for resets.
     */
    data class Stats(
        val numOnline: Int?,
        val numTotal: Int?,
        val rxTotal: Long?,
        val rxDupe: Long?,
        val rxBad: Long?,
        val noiseFloorDbm: Int?,
        val uptimeSeconds: Long?,
        override val atMillis: Long,
    ) : MeshEvent

    /** Our own node, once known: the anchor every destination, pan and layout is relative to. */
    data class Self(val node: Long, val name: String?, val position: GeoPoint?, override val atMillis: Long) : MeshEvent

    /**
     * A NeighborInfo report: [node] hears each of [neighbors] directly, at the SNR in dB [snrDb] holds for it when the
     * report carried one.
     */
    data class Neighbors(
        val node: Long,
        val neighbors: List<Long>,
        override val atMillis: Long,
        val snrDb: Map<Long, Float> = emptyMap(),
    ) : MeshEvent

    /**
     * A traceroute route, origin first, in node numbers. [snrDb] holds the SNR in dB each leg was received at, leg `i`
     * running from `nodes[i]` to `nodes[i + 1]`, null where unknown; empty when the route carried none.
     */
    data class Route(val nodes: List<Long>, override val atMillis: Long, val snrDb: List<Float?> = emptyList()) :
        MeshEvent

    /**
     * Node [by] heard node [from] directly over the air, at [snrDb] when known: an MQTT gateway's copy of a packet
     * that took no hops to it, or that the last relay handed it. Never the packet's content.
     */
    data class Hearing(val from: Long, val by: Long, val snrDb: Float?, override val atMillis: Long) : MeshEvent
}

interface MeshSource {
    /** Cold; collecting starts the source, cancelling the collector stops it. */
    val events: Flow<MeshEvent>
}
