package org.meshtastic.aether.dub

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/** What [DubComposer] knows of each node: the role and hardware it last announced, and its loop. */
internal class DubNodes {
    private class Traits(val role: String?, val hardware: String?)

    private val traits = HashMap<Long, Traits>()
    val loops = NodeLoops()

    fun seen(node: Long, role: String?, hardware: String?) {
        traits[node] = Traits(role, hardware)
    }

    fun gone(node: Long) {
        traits.remove(node)
        loops.forget(node)
    }

    /** Starts or refreshes [node]'s loop at [energy] at least. */
    fun claim(node: Long, energy: Float) = loops.claim(node, voiceOf(node), energy)

    /** [node]'s voice: its loop's, else its role's family and its hardware's pick inside it, as in ambient. */
    fun voiceOf(node: Long): Voice = loops.loopOf(node)?.voice ?: traits[node].let { t ->
        NodeTimbre.pick(DubPatterns.family(NodeTimbre.kindOf(t?.role)), t?.hardware, node)
    }

    /** The voice a packet strikes: a breath when encrypted, else its node's voice. */
    fun voiceFor(e: MeshEvent.PacketHeard): Voice = if (DubPatterns.isBreath(e.kind)) Voice.Breath else voiceOf(e.from)

    /** [node]'s chord role, root when it has no loop. */
    fun roleOf(node: Long): Int = loops.loopOf(node)?.role ?: 0
}
