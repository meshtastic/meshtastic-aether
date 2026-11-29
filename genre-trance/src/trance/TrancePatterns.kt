package org.meshtastic.aether.trance

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.Voice

/** Tempo, form and timbre tables for [TranceComposer]. */
internal object TrancePatterns {
    const val STEPS_PER_BEAT = 4
    const val STEPS_PER_BAR = 16
    const val MIN_BPM = 132.0
    const val MAX_BPM = 140.0
    const val NEUTRAL_BPM = 136.0
    const val BARS_PER_PHRASE = 8
    const val BARS_PER_CHORD = 2

    /** Trance runs straight. */
    const val SWING = 0.0

    /** The arpeggio is one bar of 16ths; each heard node lights one step of it. */
    const val ARP_STEPS = STEPS_PER_BAR

    /** How many lit arp steps bring the kick back after a breakdown. */
    const val DRIVE_MIN_STEPS = 3

    private const val BPM_PER_SPEED_STEP = 6.0
    private const val BPM_DENSITY_SWING = 4.0
    private const val NEUTRAL_DENSITY = 0.5

    /** The trance family for each kind of node; the hardware model picks the voice inside it, as ambient does. */
    fun family(kind: NodeKind): List<Voice> = when (kind) {
        NodeKind.Router -> listOf(Voice.Stab, Voice.Bell)
        NodeKind.Repeater -> listOf(Voice.Bell, Voice.Pluck)
        NodeKind.Tracker -> listOf(Voice.Pluck, Voice.Stab)
        NodeKind.Sensor -> listOf(Voice.Pluck, Voice.Glass)
        NodeKind.Base -> listOf(Voice.Stab, Voice.Bell)
        NodeKind.Client -> listOf(Voice.Pluck, Voice.Bell, Voice.Glass)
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
