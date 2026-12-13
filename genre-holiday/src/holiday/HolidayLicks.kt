package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.NodeFade
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

private const val LOOP_BARS = 2
private const val LOOP_STEPS = LOOP_BARS * STEPS_PER_BAR
private const val MAX_TRIO_NODES = 12
private const val MAX_LICKS_PER_BAR = 2
private const val LICK_BASE_DECAY = 0.72f
private const val LICK_FLOOR = 0.12f
private const val LICK_VEL_SCALE = 0.34f
private const val LICK_GATE_STEPS = 2.6
private const val LICK_SEND = 0.44f
private const val LICK_BRIGHT = 0.48f
private const val SLOT_SHIFT = 1
private const val SLOT_ROTATE = 3
private const val CELL_NOTES = 3
private const val CELL_SPACING = 2
private const val CELL_BITS = 8
private const val CELL_MASK = 0xFFL
private const val CELL_SALT = 47L
private const val CELL_TAIL_VEL = 0.8f

// Steps from a cell's first onset to the end of its last note, so a lick only starts where it fits whole.
internal val LICK_SPAN = (CELL_NOTES - 1) * CELL_SPACING + kotlin.math.ceil(LICK_GATE_STEPS).toInt()

// The last triplet of each beat is the swung offbeat where node answers sit naturally.
private const val SWING_OFFSET = 2

// Swung slots across the two-bar loop, only where a whole cell fits before its bar line.
internal val LICK_SLOTS: IntArray = (0 until LOOP_STEPS)
    .filter { it % STEPS_PER_BEAT == SWING_OFFSET && it % STEPS_PER_BAR + LICK_SPAN <= STEPS_PER_BAR }
    .toIntArray()

// Scale-step moves a node's cell draws from.
private val CELL_MOVES = intArrayOf(-2, -1, 1, 2, 3, -3)

/** A node's own three-note cell: scale steps after its first note, fixed by its number. */
internal fun cellOf(node: Long): IntArray {
    val h = Rng.mix(node + CELL_SALT)
    return IntArray(CELL_NOTES) { i ->
        if (i == 0) 0 else CELL_MOVES[((h ushr (i * CELL_BITS)) and CELL_MASK).toInt() % CELL_MOVES.size]
    }
}

private class NodeLick(val node: Long, var voice: Voice, val slot: Int, val cell: IntArray, var energy: Float)

/**
 * The nodes the trio is answering: each heard node plays its own three-note cell once a two-bar loop on a swung slot
 * that moves each loop, so a node never lands on the same beat twice running, only into the pianist's rests and at
 * most two a bar, fading as the mesh's traffic allows.
 */
internal class HolidayLicks(
    private val sampleRate: Int,
    private val score: HolidayScore,
    private val nodes: NodeRegistry,
) {
    private val licks = LinkedHashMap<Long, NodeLick>()
    private var thisBar = 0

    fun newBar() {
        thisBar = 0
    }

    fun remove(node: Long) {
        licks.remove(node)
    }

    internal fun energyOf(node: Long): Float? = licks[node]?.energy

    fun claim(node: Long, voice: Voice) {
        val existing = licks[node]
        if (existing != null) {
            existing.energy = 1f
            existing.voice = voice
            return
        }
        if (licks.size >= MAX_TRIO_NODES) {
            licks.values.minByOrNull { it.energy }?.let { licks.remove(it.node) }
        }
        val slot = (Rng.mix(node) ushr SLOT_SHIFT).mod(LICK_SLOTS.size.toLong()).toInt()
        licks[node] = NodeLick(node, voice, slot, cellOf(node), energy = 1f)
    }

    @Suppress("LongParameterList")
    fun emit(
        at: Long,
        stepFrames: Double,
        barIndex: Int,
        stepIndex: Int,
        packetsPerMinute: Double,
        notes: MutableList<NoteEvent>,
    ) {
        if (licks.isEmpty()) return
        val loopStep = (barIndex % LOOP_BARS) * STEPS_PER_BAR + stepIndex
        val loop = barIndex / LOOP_BARS
        val loopSeconds = LOOP_STEPS * stepFrames / sampleRate
        val decay = NodeFade.decay(LICK_BASE_DECAY, LICK_FLOOR, loopSeconds, packetsPerMinute)
        val it = licks.entries.iterator()
        while (it.hasNext()) {
            val lick = it.next().value
            if (LICK_SLOTS[(lick.slot + loop * SLOT_ROTATE) % LICK_SLOTS.size] != loopStep) continue
            lick.energy *= decay
            when {
                lick.energy < LICK_FLOOR -> it.remove()
                thisBar < MAX_LICKS_PER_BAR && score.melodyRests(stepIndex, LICK_SPAN) -> {
                    thisBar++
                    play(lick, at, stepFrames, stepIndex, notes)
                }
            }
        }
    }

    private fun play(
        lick: NodeLick,
        at: Long,
        stepFrames: Double,
        stepIndex: Int,
        notes: MutableList<NoteEvent>,
    ) {
        val gate = (stepFrames * LICK_GATE_STEPS).toLong().coerceAtLeast(1L)
        val band = Ornaments.band(lick.node).coerceAtMost(1)
        var pitch = score.nodePitch(Ornaments.role(lick.node), band)
        for (i in lick.cell.indices) {
            if (i > 0) {
                val chord = score.bars.chordAtStep(stepIndex + i * CELL_SPACING)
                pitch = chord.step(score.keyPc, pitch, lick.cell[i])
            }
            notes += NoteEvent(
                atFrame = at + (i * CELL_SPACING * stepFrames).toLong(),
                voice = lick.voice,
                pitchHz = Pitch.hz(pitch),
                velocity = lick.energy * LICK_VEL_SCALE * (if (i == 0) 1f else CELL_TAIL_VEL),
                pan = nodes.panOf(lick.node),
                reverbSend = LICK_SEND,
                durationFrames = gate,
                brightness = LICK_BRIGHT,
                node = lick.node,
                azimuth = nodes.azimuthOf(lick.node),
            )
        }
    }
}
