package org.meshtastic.aether.mesh

import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset

/** The spreading factor each preset runs, from the firmware's `modemPresetToParams`; LONG_FAST's 11 for any other. */
internal fun ModemPreset.spreadFactor(): Int = when (this) {
    ModemPreset.SHORT_TURBO, ModemPreset.SHORT_FAST, ModemPreset.NARROW_FAST, ModemPreset.TINY_FAST -> SF_7
    ModemPreset.SHORT_SLOW, ModemPreset.NARROW_SLOW, ModemPreset.TINY_SLOW -> SF_8
    ModemPreset.MEDIUM_FAST, ModemPreset.MEDIUM_TURBO, ModemPreset.LITE_FAST -> SF_9
    ModemPreset.MEDIUM_SLOW, ModemPreset.LITE_SLOW -> SF_10
    ModemPreset.LONG_SLOW -> SF_12
    else -> SF_11
}

/** The spreading factor of a LoRa config: the preset's, or the custom one (7..12) when no preset is used. */
internal fun Config.LoRaConfig.spreadFactorInUse(): Int? =
    if (use_preset) modem_preset.spreadFactor() else spread_factor.takeIf { it in SF_7..SF_12 }

private const val SF_7 = 7
private const val SF_8 = 8
private const val SF_9 = 9
private const val SF_10 = 10
private const val SF_11 = 11
private const val SF_12 = 12
private const val FLOOR_SF7 = -7.5
private const val FLOOR_SF8 = -10.0
private const val FLOOR_SF9 = -12.5
private const val FLOOR_SF10 = -15.0
private const val FLOOR_SF11 = -17.5
private const val FLOOR_SF12 = -20.0

/** Demodulation SNR floor in dB per spreading factor, from the LoRa datasheet; null outside SF7..SF12. */
fun snrFloorDb(spreadFactor: Int): Double? = when (spreadFactor) {
    SF_7 -> FLOOR_SF7
    SF_8 -> FLOOR_SF8
    SF_9 -> FLOOR_SF9
    SF_10 -> FLOOR_SF10
    SF_11 -> FLOOR_SF11
    SF_12 -> FLOOR_SF12
    else -> null
}
