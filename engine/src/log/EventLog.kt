package org.meshtastic.aether.log

import org.meshtastic.aether.mesh.MeshEvent

/**
 * A debug line for [event]: its kind, the node id and the signal, never a node's name, position or text, so a log a
 * person shares for a bug report holds nothing that locates or names anyone.
 */
fun describeEvent(event: MeshEvent): String = when (event) {
    is MeshEvent.PacketHeard -> describeHeard(event)

    is MeshEvent.NodeSeen -> "node ${nodeId(event.node)} seen first=${event.firstThisSession} " +
        "role=${event.role ?: "?"} hardware=${event.hardware ?: "?"} named=${event.name != null} " +
        "placed=${event.position != null}"

    is MeshEvent.NodeGone -> "node ${nodeId(event.node)} gone"

    is MeshEvent.Connection -> "link ${event.state}"

    else -> event::class.simpleName ?: "event"
}

private fun describeHeard(event: MeshEvent.PacketHeard): String = buildString {
    append("heard ${event.kind} from ${nodeId(event.from)}")
    append(" hops=${event.hopsTaken ?: "?"} snr=${event.snr ?: "?"} rssi=${event.rssi ?: "?"}")
    if (event.viaMqtt) append(" mqtt")
    event.payloadBytes?.let { append(" bytes=$it") }
    if (event.limited) append(" limited")
}

/** The `!xxxxxxxx` form Meshtastic shows a node number in. */
fun nodeId(node: Long): String = "!" + (node and NODE_MASK).toString(HEX).padStart(NODE_DIGITS, '0')

private const val NODE_MASK = 0xFFFFFFFFL
private const val HEX = 16
private const val NODE_DIGITS = 8
