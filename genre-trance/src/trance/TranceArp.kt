package org.meshtastic.aether.trance

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

private const val SLOT_SHIFT = 5
private const val TONES_PER_OCTAVE = 4

/**
 * One lit step of the arpeggio: [node] plays [voice] on 16th [slot] of every bar, at [energy], which is 1 when the
 * node is heard and decays every quiet bar. The step's place sets the pitch: the chord climbs root, third, fifth and
 * seventh through each beat and an octave up on the back half of the bar, so the arp keeps its shape while the mesh
 * decides which steps sound and in what timbre.
 */
internal class ArpStep(val node: Long, val slot: Int, val voice: Voice, var energy: Float) {
    /** Chord role (0 root, 1 third, 2 fifth, 3 seventh). */
    val role: Int get() = slot % TONES_PER_OCTAVE

    /** 0 on the front half of the bar, 1 an octave up on the back half. */
    val octave: Int get() = slot / (TrancePatterns.ARP_STEPS / 2)
}

/** The arpeggio heard nodes fill in: every node that speaks lights a step of its own, and quiet steps go dark. */
internal class TranceArp {
    companion object {
        /** A step's energy kept each bar on a busy mesh; `NodeFade` slows it on a quiet one. */
        const val BAR_DECAY = 0.85f
        const val ENERGY_FLOOR = 0.12f
    }

    private val steps = arrayOfNulls<ArpStep>(TrancePatterns.ARP_STEPS)
    private val bySlotOf = HashMap<Long, Int>()

    val size: Int get() = bySlotOf.size

    fun stepOf(node: Long): ArpStep? = bySlotOf[node]?.let { steps[it] }

    fun at(slot: Int): ArpStep? = steps[slot]

    /**
     * Lights [node]'s step on [voice], or refreshes it, at [energy] at least. A new node starts from the slot its
     * number picks and takes the next dark one; when all are lit it replaces the faintest, if fainter than [energy].
     */
    fun claim(node: Long, voice: Voice, energy: Float) {
        val e = energy.coerceIn(0f, 1f)
        stepOf(node)?.let {
            it.energy = maxOf(it.energy, e)
            return
        }
        val start = (Rng.mix(node) ushr SLOT_SHIFT).mod(TrancePatterns.ARP_STEPS.toLong()).toInt()
        var slot = (0 until TrancePatterns.ARP_STEPS).map { (start + it) % TrancePatterns.ARP_STEPS }
            .firstOrNull { steps[it] == null }
        if (slot == null) {
            val faintest = steps.filterNotNull().minBy { it.energy }
            if (faintest.energy >= e) return
            forget(faintest.node)
            slot = faintest.slot
        }
        steps[slot] = ArpStep(node, slot, voice, e)
        bySlotOf[node] = slot
    }

    fun forget(node: Long) {
        bySlotOf.remove(node)?.let { steps[it] = null }
    }

    /** One bar: every step keeps [decay] of its energy, and those below the floor go dark. */
    fun decayBar(decay: Float = BAR_DECAY) {
        for (s in steps.filterNotNull()) {
            s.energy *= decay
            if (s.energy < ENERGY_FLOOR) forget(s.node)
        }
    }
}
