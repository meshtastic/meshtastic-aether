package org.meshtastic.aether.house

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/** What [HouseComposer] knows of each node: the role and hardware it last announced, and the melody they share. */
internal class HouseNodes {
    private class Traits(val role: String?, val hardware: String?)

    private val traits = HashMap<Long, Traits>()
    val melody = HouseMelody()

    fun seen(node: Long, role: String?, hardware: String?) {
        traits[node] = Traits(role, hardware)
    }

    fun gone(node: Long) {
        traits.remove(node)
        melody.forget(node)
    }

    /** [node]'s voice: its role's family and its hardware's pick inside it, as in ambient. */
    fun voiceOf(node: Long): Voice = traits[node].let { t ->
        NodeTimbre.pick(HousePatterns.family(NodeTimbre.kindOf(t?.role)), t?.hardware, node)
    }

    /** The voice a packet strikes: a breath when encrypted, else its node's voice. */
    fun voiceFor(e: MeshEvent.PacketHeard): Voice =
        if (HousePatterns.isBreath(e.kind)) Voice.Breath else voiceOf(e.from)
}
