package org.meshtastic.aether.dub

import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

private const val LENGTH_SHIFT = 3
private const val PHASE_SHIFT = 9
private const val ROLE_SHIFT = 17
private const val SECOND_HIT_SHIFT = 23
private const val ROLE_CHOICES = 4
private const val MAX_LOOPS = 10

/**
 * One node's loop: [voice] struck every [length] 16ths at [offsets] (counted from the node's [phase]), on chord
 * [role]. The pattern comes from the node number, so a node always loops the same way. [energy] is 1 when the node is
 * heard and decays every bar it is quiet, so the loop fades out by itself.
 */
internal class NodeLoop(val node: Long, val voice: Voice, var energy: Float) {
    private val hash = Rng.mix(node)
    val length: Int = DubPatterns.LOOP_LENGTHS[pickIndex(LENGTH_SHIFT, DubPatterns.LOOP_LENGTHS.size)]
    val phase: Int = pickIndex(PHASE_SHIFT, length)
    val offsets: IntArray = if ((hash ushr SECOND_HIT_SHIFT) and 1L == 1L) intArrayOf(0, length / 2) else intArrayOf(0)
    val role: Int = pickIndex(ROLE_SHIFT, minOf(ROLE_CHOICES, Chord.ROLES))

    private fun pickIndex(shift: Int, size: Int): Int = (hash ushr shift).mod(size.toLong()).toInt()

    fun hitsAt(step: Long): Boolean {
        val pos = (step + phase).mod(length.toLong()).toInt()
        return offsets.any { it == pos }
    }
}

/** Node loops: every node that speaks gets a loop of its own length, and quiet loops fade away. */
internal class NodeLoops {
    companion object {
        /** A loop's energy kept each bar on a busy mesh; `NodeFade` slows it on a quiet one. */
        const val BAR_DECAY = 0.82f
        const val ENERGY_FLOOR = 0.1f
    }

    private val loops = LinkedHashMap<Long, NodeLoop>()

    val size: Int get() = loops.size

    fun loopOf(node: Long): NodeLoop? = loops[node]

    /** Starts [node]'s loop on [voice], or refreshes it, at [energy] at least. */
    fun claim(node: Long, voice: Voice, energy: Float) {
        val e = energy.coerceIn(0f, 1f)
        val existing = loops[node]
        if (existing != null) {
            existing.energy = maxOf(existing.energy, e)
            return
        }
        loops[node] = NodeLoop(node, voice, e)
        if (loops.size > MAX_LOOPS) loops.values.minByOrNull { it.energy }?.let { loops.remove(it.node) }
    }

    fun forget(node: Long) {
        loops.remove(node)
    }

    /** One bar of quiet: every loop keeps [decay] of its energy, and those below the floor stop. */
    fun decayBar(decay: Float = BAR_DECAY) {
        val it = loops.values.iterator()
        while (it.hasNext()) {
            val loop = it.next()
            loop.energy *= decay
            if (loop.energy < ENERGY_FLOOR) it.remove()
        }
    }

    fun forEachHit(step: Long, action: (NodeLoop) -> Unit) {
        for (loop in loops.values) if (loop.hitsAt(step)) action(loop)
    }
}
