package org.meshtastic.aether.mesh

import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModemFloorTest {
    private fun lora(preset: ModemPreset, usePreset: Boolean = true, sf: Int = 0) = Config.LoRaConfig.Builder().also {
        it.use_preset = usePreset
        it.modem_preset = preset
        it.spread_factor = sf
    }.build()

    @Test
    fun `each preset runs the spreading factor the firmware gives it`() {
        // MeshRadio.h modemPresetToParams
        val expected = mapOf(
            ModemPreset.LONG_FAST to 11, ModemPreset.LONG_SLOW to 12, ModemPreset.LONG_MODERATE to 11,
            ModemPreset.MEDIUM_FAST to 9, ModemPreset.MEDIUM_SLOW to 10, ModemPreset.SHORT_FAST to 7,
            ModemPreset.SHORT_SLOW to 8, ModemPreset.SHORT_TURBO to 7, ModemPreset.LONG_TURBO to 11,
        )
        for ((preset, sf) in expected) assertEquals(sf, lora(preset).spreadFactorInUse(), "$preset")
    }

    @Test
    fun `a custom radio uses its own spreading factor when it is a legal one`() {
        assertEquals(9, lora(ModemPreset.LONG_FAST, usePreset = false, sf = 9).spreadFactorInUse())
        assertNull(lora(ModemPreset.LONG_FAST, usePreset = false, sf = 0).spreadFactorInUse())
    }

    @Test
    fun `the demodulation floor per spreading factor is the datasheet table`() {
        assertEquals(listOf(-7.5, -10.0, -12.5, -15.0, -17.5, -20.0), (7..12).map { snrFloorDb(it) })
        assertNull(snrFloorDb(6))
    }
}
