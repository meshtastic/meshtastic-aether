package org.meshtastic.aether.music

/** What a node's device role says it is; each genre gives each kind its own instrument family. */
enum class NodeKind {
    /** Router and router-late. */
    Router,

    /** Repeater. */
    Repeater,

    /** Tracker and TAK. */
    Tracker,

    /** Sensor. */
    Sensor,

    /** Client-base, the fixed node that relays for its favorites. */
    Base,

    /** Client, client-mute, client-hidden and any unknown role. */
    Client,
}

/** FNV-1a 64-bit parameters: the offset basis is 0xCBF29CE484222325 as a signed Long. */
private const val FNV_OFFSET_BASIS = -0x340d631b7bdddcdbL
private const val FNV_PRIME = 0x100000001B3L

/**
 * How every genre picks a node's timbre: its role (as the proto spells it) picks a [NodeKind], and so a family, and its
 * hardware model picks the voice inside that family. The same (role, hardware, node) always gives the same voice.
 */
object NodeTimbre {
    fun kindOf(role: String?): NodeKind = when (role?.trim()?.uppercase()) {
        "ROUTER", "ROUTER_LATE" -> NodeKind.Router
        "REPEATER" -> NodeKind.Repeater
        "TRACKER", "TAK", "TAK_TRACKER" -> NodeKind.Tracker
        "SENSOR" -> NodeKind.Sensor
        "CLIENT_BASE" -> NodeKind.Base
        else -> NodeKind.Client
    }

    /** The member of [family] for [hardware]; with no hardware model (or UNSET) the node number's hash picks. */
    fun <T> pick(family: List<T>, hardware: String?, node: Long): T {
        val key = hardware?.trim()?.takeIf { it.isNotEmpty() && !it.equals("UNSET", ignoreCase = true) }
            ?.let(::hashOf) ?: Rng.mix(node)
        return family[(key ushr 1).mod(family.size.toLong()).toInt()]
    }

    /** FNV-1a over the upper-cased name, then mixed, so case does not matter and neighbors spread. */
    private fun hashOf(name: String): Long {
        var h = FNV_OFFSET_BASIS
        for (c in name.uppercase()) h = (h xor c.code.toLong()) * FNV_PRIME
        return Rng.mix(h)
    }
}
