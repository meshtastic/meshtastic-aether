package org.meshtastic.aether.dub

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.Voice

/** Tempo, grid and timbre tables for [DubComposer]. */
internal object DubPatterns {
    const val STEPS_PER_BEAT = 4
    const val STEPS_PER_BAR = 16
    const val MIN_BPM = 108.0
    const val MAX_BPM = 118.0
    const val NEUTRAL_BPM = 112.0
    const val BARS_PER_PHRASE = 4
    const val BARS_PER_CHORD = 2

    /** A little lilt on the off 16ths; the pulse itself stays straight. */
    const val SWING = 0.04

    private const val BPM_PER_SPEED_STEP = 6.0
    private const val BPM_DENSITY_SWING = 4.0
    private const val NEUTRAL_DENSITY = 0.5

    /**
     * Loop lengths in 16ths. None divides another or the bar evenly in pairs, so loops drift against each other and
     * against the pulse and only realign after many bars.
     */
    val LOOP_LENGTHS = intArrayOf(5, 6, 7, 9, 10, 11, 13)

    /** The dub family for each kind of node; the hardware model picks the voice inside it, as ambient does. */
    fun family(kind: NodeKind): List<Voice> = when (kind) {
        NodeKind.Router -> listOf(Voice.Sub, Voice.Acid)
        NodeKind.Repeater -> listOf(Voice.Stab, Voice.HiHatOpen)
        NodeKind.Tracker -> listOf(Voice.Perc, Voice.Acid)
        NodeKind.Sensor -> listOf(Voice.HiHatClosed, Voice.Perc)
        NodeKind.Base -> listOf(Voice.Stab, Voice.Sub)
        NodeKind.Client -> listOf(Voice.Perc, Voice.HiHatClosed, Voice.Stab)
    }

    /** Tempo in [MIN_BPM]..[MAX_BPM]: a busier, faster mesh leans it up, a quiet one leaves it at [NEUTRAL_BPM]. */
    fun targetBpm(mood: MoodSnapshot): Double {
        val speedPull = (mood.params.phraseSpeed - 1.0) * BPM_PER_SPEED_STEP
        val densityPull = (mood.density - NEUTRAL_DENSITY) * BPM_DENSITY_SWING * mood.activityConfidence
        return (NEUTRAL_BPM + speedPull + densityPull).coerceIn(MIN_BPM, MAX_BPM)
    }

    /** Encrypted packets are breaths, as in ambient: heard, not read. */
    fun isBreath(kind: PacketKind): Boolean = kind == PacketKind.Encrypted
}
