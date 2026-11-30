package org.meshtastic.aether.trance

import org.meshtastic.aether.synth.StepTuning

/**
 * Trance's sound in the shared step synth: a punchy kick with a long pitch drop, a tight offbeat bass, wide supersaw
 * pads pumping hard under the kick, a dotted-8th (~331 ms) and quarter (~441 ms) echo at 136 BPM, and a bright hall.
 */
internal val TranceTuning = StepTuning(
    voiceSeed = 0x7a4ce13,
    neutralBpm = TrancePatterns.NEUTRAL_BPM,
    minRt60 = 2.2,
    maxRt60 = 5.0,
    reverbInputGain = 0.32f,
    wetGain = 0.75f,
    delayLeftBeats = 0.75,
    delayRightBeats = 1.0,
    delayLpHz = 4800.0,
    delayFeedbackBase = 0.3f,
    delayFeedbackSpan = 0.15f,
    delayFeedbackMax = 0.5f,
    delayReturnBase = 0.3f,
    sidechainDepth = 0.6f,
    sidechainReleaseSeconds = 0.16,
    busDrive = 1.2f,
    masterGain = 0.98f,
    kickDecayMax = 0.38f,
    kickStartMultiplier = 3.2,
    kickClickGain = 0.22f,
    kickDrive = 1.6f,
    acidEnvSpanHz = 1800.0,
    acidEnvDecaySec = 0.07,
    acidQFloor = 0.9f,
    acidQRange = 0.6f,
    padDetuneCents = 22.0,
    padCutoffHz = 600.0,
    padCutoffSpanHz = 5200.0,
)
