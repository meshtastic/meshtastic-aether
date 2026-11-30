package org.meshtastic.aether.house

import org.meshtastic.aether.synth.StepTuning

/**
 * Melodic house's sound in the shared step synth: a round kick, a warm rolling bass, softer pads with a gentle pump,
 * a dotted-8th (~372 ms) and quarter (~496 ms) echo at 121 BPM, and a deep, dark room.
 */
internal val HouseTuning = StepTuning(
    voiceSeed = 0x40c5e21,
    neutralBpm = HousePatterns.NEUTRAL_BPM,
    minRt60 = 3.0,
    maxRt60 = 6.5,
    reverbInputGain = 0.3f,
    wetGain = 0.85f,
    delayLeftBeats = 0.75,
    delayRightBeats = 1.0,
    delayLpHz = 3200.0,
    delayFeedbackBase = 0.36f,
    delayFeedbackSpan = 0.15f,
    delayFeedbackMax = 0.56f,
    delayReturnBase = 0.34f,
    sidechainDepth = 0.4f,
    sidechainReleaseSeconds = 0.22,
    busDrive = 1.1f,
    masterGain = 1.13f,
    kickDecayMax = 0.45f,
    kickStartMultiplier = 2.6,
    kickClickGain = 0.12f,
    kickDrive = 1.3f,
    acidEnvSpanHz = 1200.0,
    acidEnvDecaySec = 0.12,
    acidQFloor = 1.0f,
    acidQRange = 0.8f,
    padDetuneCents = 14.0,
    padCutoffHz = 380.0,
    padCutoffSpanHz = 3200.0,
)
