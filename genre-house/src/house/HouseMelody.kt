package org.meshtastic.aether.house

import org.meshtastic.aether.music.PinkNoise
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

private const val STEP_SHIFT = 7
private const val TOP_DEGREE = 9
private val MOVES = intArrayOf(-2, -1, 1, 2)

/**
 * One note of the melody: [node]'s [voice] on scale [degree] (0 is the key's root, counted in the current mode, so the
 * melody follows the chords), first played at total 16th [born], at [energy], which fades every loop.
 */
internal class MelodyNote(val node: Long, val voice: Voice, val degree: Int, val born: Long, var energy: Float)

/**
 * The melody packets write: two bars of 16ths, looping. A packet lands as a note on the 16th it sounds, a step or two
 * up or down the scale from the note before it (its node picks which), so a run of packets becomes a phrase. The loop
 * repeats it, quieter each time round, and a new packet on a taken 16th replaces the note there.
 */
internal class HouseMelody(seed: Long = 0x405E1L) {
    private val notes = arrayOfNulls<MelodyNote>(HousePatterns.MELODY_STEPS)
    private val contour = PinkNoise(seed)
    private var lastDegree = 0

    val size: Int get() = notes.count { it != null }

    fun at(slot: Int): MelodyNote? = notes[slot]

    fun noteOf(node: Long): MelodyNote? = notes.lastOrNull { it?.node == node }

    /** Writes [node]'s note at total 16th [step] and returns it. */
    fun write(node: Long, voice: Voice, step: Long, energy: Float): MelodyNote {
        val idx = if (size == 0) {
            (Rng.mix(node + step) ushr STEP_SHIFT).mod(MOVES.size.toLong()).toInt()
        } else {
            contour.nextInt(MOVES.size)
        }
        val move = MOVES[idx]
        var degree = lastDegree + move
        if (degree < 0 || degree > TOP_DEGREE) degree = lastDegree - move
        lastDegree = degree
        val note = MelodyNote(node, voice, degree, step, energy.coerceIn(0f, 1f))
        notes[slotOf(step)] = note
        return note
    }

    fun forget(node: Long) {
        for (i in notes.indices) if (notes[i]?.node == node) notes[i] = null
    }

    /** One time round the loop: every note keeps [decay] of its energy, and those below the floor drop out. */
    fun decayLoop(decay: Float = LOOP_DECAY) {
        for (i in notes.indices) {
            val n = notes[i] ?: continue
            n.energy *= decay
            if (n.energy < ENERGY_FLOOR) notes[i] = null
        }
    }

    companion object {
        /** A note's energy kept each time round on a busy mesh; `NodeFade` slows it on a quiet one. */
        const val LOOP_DECAY = 0.8f
        const val ENERGY_FLOOR = 0.12f

        fun slotOf(step: Long): Int = step.mod(HousePatterns.MELODY_STEPS.toLong()).toInt()
    }
}
