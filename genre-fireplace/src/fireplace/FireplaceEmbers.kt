package org.meshtastic.aether.fireplace

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/**
 * The bed of embers: every heard node holds an energy that cooling takes down, and one under the floor goes out. Only
 * the texture and the status count read it; no ember sounds on its own. When full, a hotter arrival takes the coolest
 * ember's place.
 */
internal class EmberBed {
    private val energies = HashMap<Long, Float>()

    val size: Int get() = energies.size

    fun energyOf(node: Long): Float? = energies[node]

    /** The embers' combined glow as a share of a full bed, 0..1. */
    fun share(): Double = (energies.values.sum() / FireplacePatterns.MAX_EMBERS).toDouble().coerceIn(0.0, 1.0)

    /** Claims or rekindles [node]'s ember at [energy] at least. */
    fun claim(node: Long, energy: Float) {
        val e = energy.coerceIn(0f, 1f)
        val had = energies[node]
        if (had != null) {
            energies[node] = maxOf(had, e)
            return
        }
        if (energies.size >= FireplacePatterns.MAX_EMBERS) {
            val coolest = energies.entries.minBy { it.value }
            if (coolest.value >= e) return
            energies.remove(coolest.key)
        }
        energies[node] = e
    }

    fun forget(node: Long) {
        energies.remove(node)
    }

    /** One cooling: every ember keeps [decay] of its energy and those under the floor go out. */
    fun cool(decay: Float) {
        val it = energies.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            entry.setValue(entry.value * decay)
            if (entry.value < ENERGY_FLOOR) it.remove()
        }
    }

    companion object {
        /** An ember's energy kept each cooling on a busy mesh; `NodeFade` slows it on a quiet one. */
        const val COOL_DECAY = 0.82f
        const val ENERGY_FLOOR = 0.12f
    }
}

/** What [FireplaceComposer] knows of each node: the role and hardware it last announced, and its ember. */
internal class FireplaceNodes {
    private class Traits(val role: String?, val hardware: String?)

    private val traits = HashMap<Long, Traits>()
    val embers = EmberBed()

    fun seen(node: Long, role: String?, hardware: String?) {
        traits[node] = Traits(role, hardware)
    }

    fun gone(node: Long) {
        traits.remove(node)
        embers.forget(node)
    }

    fun claim(node: Long, energy: Float) = embers.claim(node, energy)

    /** [node]'s sound: its role's class family and its hardware's pick inside it. */
    fun voiceOf(node: Long): Voice = traits[node].let { t ->
        NodeTimbre.pick(FireplacePatterns.family(NodeTimbre.kindOf(t?.role)), t?.hardware, node)
    }

    /** The voice a packet strikes: the draught when encrypted, else its node's voice. */
    fun voiceFor(e: MeshEvent.PacketHeard): Voice =
        if (FireplacePatterns.isBreath(e.kind)) Voice.Breath else voiceOf(e.from)
}
