package org.meshtastic.aether.lofi

import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

private const val SLOT_SHIFT = 5
private const val ROLE_SHIFT = 13
private const val OCTAVE_SHIFT = 19

/**
 * One lit chop in the two-bar loop: [node] plays [voice] on 16th [slot] (0..31) on chord [role] and [octave] (0 or 1),
 * at [energy], which decays each time round the loop.
 */
internal class LofiChop(val node: Long, val slot: Int, val voice: Voice, var energy: Float) {
    private val hash = Rng.mix(node)
    val role: Int = (hash ushr ROLE_SHIFT).mod(Chord.ROLES.toLong()).toInt()
    val octave: Int = ((hash ushr OCTAVE_SHIFT) and 1L).toInt()
}

/**
 * Two-bar (32-step) chillhop chop loop: every heard node claims a deterministic slot in the loop, repeating quietly
 * until it fades out. When all slots are filled, a stronger arrival replaces the faintest chop.
 */
internal class LofiChops {
    private val slots = arrayOfNulls<LofiChop>(LofiPatterns.CHOP_STEPS)
    private val byNode = HashMap<Long, Int>()

    val size: Int get() = byNode.size

    fun chopOf(node: Long): LofiChop? = byNode[node]?.let { slots[it] }

    fun at(slot: Int): LofiChop? = slots[slot]

    /** Claims or refreshes [node]'s chop on [voice] at [energy] at least. */
    fun claim(node: Long, voice: Voice, energy: Float) {
        val e = energy.coerceIn(0f, 1f)
        chopOf(node)?.let {
            it.energy = maxOf(it.energy, e)
            return
        }
        val start = (Rng.mix(node) ushr SLOT_SHIFT).mod(LofiPatterns.CHOP_STEPS.toLong()).toInt()
        var slot = (0 until LofiPatterns.CHOP_STEPS).map { (start + it) % LofiPatterns.CHOP_STEPS }
            .firstOrNull { slots[it] == null }
        if (slot == null) {
            val faintest = slots.filterNotNull().minBy { it.energy }
            if (faintest.energy >= e) return
            forget(faintest.node)
            slot = faintest.slot
        }
        slots[slot] = LofiChop(node, slot, voice, e)
        byNode[node] = slot
    }

    fun forget(node: Long) {
        byNode.remove(node)?.let { slots[it] = null }
    }

    /** One time round the two-bar loop: every chop keeps [decay] of its energy and those under the floor drop out. */
    fun decayLoop(decay: Float = LOOP_DECAY) {
        for (c in slots.filterNotNull()) {
            c.energy *= decay
            if (c.energy < ENERGY_FLOOR) forget(c.node)
        }
    }

    companion object {
        /** A chop's energy kept each time round on a busy mesh; `NodeFade` slows it on a quiet one. */
        const val LOOP_DECAY = 0.84f
        const val ENERGY_FLOOR = 0.12f

        fun slotOf(step: Long): Int = step.mod(LofiPatterns.CHOP_STEPS.toLong()).toInt()
    }
}
