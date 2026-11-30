package org.meshtastic.aether.dub

import org.meshtastic.aether.synth.StepTuning

/**
 * Dub's sound in the shared step synth: a soft, round kick, resonant acid bass, warm pads under gentle kick ducking,
 * a dotted-8th and quarter-note tape echo following the tempo, and a long dark reverb.
 */
internal val DubTuning = StepTuning(
    voiceSeed = 0x7ec0123,
    neutralBpm = DubPatterns.NEUTRAL_BPM,
    minRt60 = 4.5,
    maxRt60 = 9.0,
    reverbInputGain = 0.3f,
    wetGain = 0.9f,
    delayLeftBeats = 0.75,
    delayRightBeats = 1.0,
    delayLpHz = 2200.0,
    delayFeedbackBase = 0.42f,
    delayFeedbackSpan = 0.18f,
    delayFeedbackMax = 0.66f,
    delayReturnBase = 0.4f,
    sidechainDepth = 0.25f,
    sidechainReleaseSeconds = 0.3,
    busDrive = 1.05f,
    masterGain = 0.72f,
    kickDecayMax = 0.5f,
    kickStartMultiplier = 2.4,
    kickClickGain = 0.1f,
    kickDrive = 1.15f,
    acidEnvSpanHz = 4200.0,
    acidEnvDecaySec = 0.14,
    acidQFloor = 1.6f,
    acidQRange = 2.0f,
    acidDrive = 1.7f,
    padDetuneCents = 12.0,
    padCutoffHz = 280.0,
    padCutoffSpanHz = 2600.0,
    padGain = 0.36f,
)
