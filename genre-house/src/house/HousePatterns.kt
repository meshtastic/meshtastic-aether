package org.meshtastic.aether.house

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.Voice

/** Tempo, groove and timbre tables for [HouseComposer]. */
internal object HousePatterns {
    const val STEPS_PER_BEAT = 4
    const val STEPS_PER_BAR = 16
    const val MIN_BPM = 118.0
    const val MAX_BPM = 124.0
    const val NEUTRAL_BPM = 121.0
    const val BARS_PER_PHRASE = 8
    const val BARS_PER_CHORD = 4

    /** A light shuffle on the off 16ths. */
    const val SWING = 0.06

    /** The melody loop is two bars of 16ths. */
    const val MELODY_STEPS = 2 * STEPS_PER_BAR

    /** The rolling bassline's 16ths in a bar, and the chord role each plays (0 root, 2 fifth). */
    val BASS_STEPS = intArrayOf(3, 6, 10, 11, 14)
    val BASS_ROLES = intArrayOf(0, 0, 0, 2, 0)

    private const val BPM_PER_SPEED_STEP = 4.0
    private const val BPM_DENSITY_SWING = 3.0
    private const val NEUTRAL_DENSITY = 0.5

    /** The melody family for each kind of node; the hardware model picks the voice inside it, as ambient does. */
    fun family(kind: NodeKind): List<Voice> = when (kind) {
        NodeKind.Router -> listOf(Voice.Stab, Voice.Bell)
        NodeKind.Repeater -> listOf(Voice.Bell, Voice.Glass)
        NodeKind.Tracker -> listOf(Voice.Pluck, Voice.Stab)
        NodeKind.Sensor -> listOf(Voice.Glass, Voice.Pluck)
        NodeKind.Base -> listOf(Voice.Stab, Voice.Glass)
        NodeKind.Client -> listOf(Voice.Pluck, Voice.Bell)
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
