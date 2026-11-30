package org.meshtastic.aether.lofi

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.Voice

/** Tempo, groove and timbre tables for [LofiComposer]. */
internal object LofiPatterns {
    const val STEPS_PER_BEAT = 4
    const val STEPS_PER_BAR = 16
    const val MIN_BPM = 76.0
    const val MAX_BPM = 86.0
    const val NEUTRAL_BPM = 80.0
    const val BARS_PER_PHRASE = 4
    const val BARS_PER_CHORD = 2

    /** Generous boom-bap lilt on the off 16ths. */
    const val SWING = 0.22

    /** The chop loop is two bars of 16ths. */
    const val CHOP_STEPS = 2 * STEPS_PER_BAR

    /** Broken-beat kick steps: downbeat and syncopated push into beat 4, with a ghost kick on odd bars. */
    val KICK_STEPS = intArrayOf(0, 10)
    const val GHOST_KICK_STEP = 7

    /** Snare on beats two and four. */
    val SNARE_STEPS = intArrayOf(4, 12)

    /** Quiet off-16th ghost hats that give the groove its swung pocket. */
    val GHOST_HAT_STEPS = intArrayOf(3, 11, 15)

    private const val BPM_PER_SPEED_STEP = 4.0
    private const val BPM_DENSITY_SWING = 3.0
    private const val NEUTRAL_DENSITY = 0.5

    /** The lo-fi family for each kind of node; the hardware model picks the voice inside it, as ambient does. */
    fun family(kind: NodeKind): List<Voice> = when (kind) {
        NodeKind.Router -> listOf(Voice.Stab, Voice.Bell)
        NodeKind.Repeater -> listOf(Voice.Bell, Voice.Glass)
        NodeKind.Tracker -> listOf(Voice.Pluck, Voice.Perc)
        NodeKind.Sensor -> listOf(Voice.Glass, Voice.Pluck)
        NodeKind.Base -> listOf(Voice.Stab, Voice.Pluck)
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
