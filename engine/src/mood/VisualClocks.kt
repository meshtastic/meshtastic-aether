package org.meshtastic.aether.mood

import kotlin.math.pow

/**
 * The period scales of the scene's slow motions, from the mood: each multiplies a base period, so 1.0 is neutral, below
 * 1 is quicker and above 1 slower. Each signal counts only as far as it is trusted, so a mesh with no data reads 1.0
 * on every clock. Every input reaches MQTT listeners too, so none of these clocks waits on our own node's stats.
 */
internal object VisualClocks {
    /** Octaves the breathing moves either way between a mesh at the bottom and the top of its own activity range. */
    const val BREATH_OCTAVES = 0.7

    /** Octaves the drift moves either way between a fully calm and a fully tense mesh. */
    const val DRIFT_OCTAVES = 0.6

    /** Octaves the anchor ring moves either way between the worst and the best link quality in the mesh's range. */
    const val ANCHOR_OCTAVES = 0.4

    /** Breathing (cloud and orbs): quicker on a busy mesh, slower on a quiet one. */
    fun breathScale(activity: MoodSignal): Double =
        scale(-BREATH_OCTAVES * centered(activity.value) * activity.confidence)

    /**
     * Drift: quicker as the mesh grows tense, from busy activity, a poor link and clumped packets, as a
     * confidence-weighted mean so one fully trusted signal reaches the full move.
     */
    fun driftScale(activity: MoodSignal, link: MoodSignal, burstiness: MoodSignal = MoodSignal.NEUTRAL): Double {
        val weight = maxOf(1.0, activity.confidence + link.confidence + burstiness.confidence)
        val tension = (
            centered(activity.value) * activity.confidence - centered(link.value) * link.confidence +
                centered(burstiness.value) * burstiness.confidence
            ) / weight
        return scale(-DRIFT_OCTAVES * tension.coerceIn(-1.0, 1.0))
    }

    /** The anchor ring: a strong link breathes slower and calmer, a weak one quicker. */
    fun anchorScale(link: MoodSignal): Double = scale(ANCHOR_OCTAVES * centered(link.value) * link.confidence)

    private fun scale(octaves: Double): Double = if (octaves.isFinite()) 2.0.pow(octaves) else 1.0
}
