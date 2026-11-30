package org.meshtastic.aether.synth

/**
 * What sets one step-sequenced genre's sound apart in [StepSynth]: the room, the echo, the pump and the few voice
 * settings that differ between genres. Echo times follow [ControlEvent.SetTempo] in beats, starting at [neutralBpm].
 */
data class StepTuning(
    val voiceSeed: Int,
    val neutralBpm: Double,
    val minRt60: Double,
    val maxRt60: Double,
    val reverbInputGain: Float,
    val wetGain: Float,
    val delayLeftBeats: Double,
    val delayRightBeats: Double,
    val delayLpHz: Double,
    val delayFeedbackBase: Float,
    val delayFeedbackSpan: Float,
    val delayFeedbackMax: Float,
    val delayReturnBase: Float,
    val sidechainDepth: Float,
    val sidechainReleaseSeconds: Double,
    val busDrive: Float,
    /** Output gain after the bus saturation, set so the genre meets the loudness target (docs/tools.md, Loudness). */
    val masterGain: Float,
    val kickDecayMax: Float,
    val kickStartMultiplier: Double,
    val kickClickGain: Float,
    val kickDrive: Float,
    val acidEnvSpanHz: Double,
    val acidEnvDecaySec: Double,
    val acidQFloor: Float,
    val acidQRange: Float,
    val acidDrive: Float = 1.4f,
    val padDetuneCents: Double,
    val padCutoffHz: Double,
    val padCutoffSpanHz: Double,
    val padGain: Float = 0.3f,
    /** Warm filtered vinyl/tape floor scaled by `texture.noise`; zero leaves the bus clean. */
    val noiseGain: Float = 0f,
)
