package org.meshtastic.aether.lofi

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/** What [LofiComposer] knows of each node: the role and hardware it last announced, and its chop slot. */
internal class LofiNodes {
    private class Traits(val role: String?, val hardware: String?)

    private val traits = HashMap<Long, Traits>()
    val chops = LofiChops()

    fun seen(node: Long, role: String?, hardware: String?) {
        traits[node] = Traits(role, hardware)
    }

    fun gone(node: Long) {
        traits.remove(node)
        chops.forget(node)
    }

    /** Claims or refreshes [node]'s chop at [energy] at least. */
    fun claim(node: Long, energy: Float) = chops.claim(node, voiceOf(node), energy)

    /** [node]'s voice: its chop's, else its role's family and its hardware's pick inside it, as in ambient. */
    fun voiceOf(node: Long): Voice = chops.chopOf(node)?.voice ?: traits[node].let { t ->
        NodeTimbre.pick(LofiPatterns.family(NodeTimbre.kindOf(t?.role)), t?.hardware, node)
    }

    /** The voice a packet strikes: a breath when encrypted, else its node's voice. */
    fun voiceFor(e: MeshEvent.PacketHeard): Voice =
        if (LofiPatterns.isBreath(e.kind)) Voice.Breath else voiceOf(e.from)

    /** [node]'s chord role: its chop's, root when it has none. */
    fun roleOf(node: Long): Int = chops.chopOf(node)?.role ?: 0
}
