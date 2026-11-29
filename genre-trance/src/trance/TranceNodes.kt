package org.meshtastic.aether.trance

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/** What [TranceComposer] knows of each node: the role and hardware it last announced, and its arp step. */
internal class TranceNodes {
    private class Traits(val role: String?, val hardware: String?)

    private val traits = HashMap<Long, Traits>()
    val arp = TranceArp()

    fun seen(node: Long, role: String?, hardware: String?) {
        traits[node] = Traits(role, hardware)
    }

    fun gone(node: Long) {
        traits.remove(node)
        arp.forget(node)
    }

    /** Lights or refreshes [node]'s arp step at [energy] at least. */
    fun claim(node: Long, energy: Float) = arp.claim(node, voiceOf(node), energy)

    /** [node]'s voice: its arp step's, else its role's family and its hardware's pick inside it, as in ambient. */
    fun voiceOf(node: Long): Voice = arp.stepOf(node)?.voice ?: traits[node].let { t ->
        NodeTimbre.pick(TrancePatterns.family(NodeTimbre.kindOf(t?.role)), t?.hardware, node)
    }

    /** The voice a packet strikes: a breath when encrypted, else its node's voice. */
    fun voiceFor(e: MeshEvent.PacketHeard): Voice =
        if (TrancePatterns.isBreath(e.kind)) Voice.Breath else voiceOf(e.from)

    /** [node]'s chord role: its arp step's, root when it has none. */
    fun roleOf(node: Long): Int = arp.stepOf(node)?.role ?: 0
}
