package org.meshtastic.aether.lofi

import org.meshtastic.aether.synth.StepTuning

/**
 * Lo-Fi's sound in the shared step synth: a soft muffled kick, dusty low-passed chords, a warm tape echo locked to
 * the swung 80 BPM tempo, a cozy room reverb, and a quiet filtered vinyl floor.
 */
internal val LofiTuning = StepTuning(
    voiceSeed = 0x10f17a9,
    neutralBpm = LofiPatterns.NEUTRAL_BPM,
    minRt60 = 2.4,
    maxRt60 = 5.2,
    reverbInputGain = 0.28f,
    wetGain = 0.78f,
    delayLeftBeats = 0.75,
    delayRightBeats = 1.0,
    delayLpHz = 1800.0,
    delayFeedbackBase = 0.34f,
    delayFeedbackSpan = 0.16f,
    delayFeedbackMax = 0.54f,
    delayReturnBase = 0.32f,
    sidechainDepth = 0.22f,
    sidechainReleaseSeconds = 0.28,
    busDrive = 1.08f,
    masterGain = 1.05f,
    kickDecayMax = 0.34f,
    kickStartMultiplier = 2.0,
    kickClickGain = 0.06f,
    kickDrive = 1.05f,
    acidEnvSpanHz = 900.0,
    acidEnvDecaySec = 0.14,
    acidQFloor = 0.85f,
    acidQRange = 0.5f,
    acidDrive = 1.15f,
    padDetuneCents = 16.0,
    padCutoffHz = 260.0,
    padCutoffSpanHz = 1800.0,
    padGain = 0.34f,
    noiseGain = 0.032f,
)
