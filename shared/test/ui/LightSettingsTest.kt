package org.meshtastic.aether.ui

import org.meshtastic.aether.light.LightChoice
import kotlin.test.Test
import kotlin.test.assertEquals

class LightSettingsTest {
    @Test
    fun `the address note names the port the address gives and WLED's DDP port 4048 otherwise`() {
        assertEquals("Sends to UDP port 4048 (DDP).", lightPortNote("wled.local"))
        assertEquals("Sends to UDP port 5000 (DDP).", lightPortNote("wled.local:5000"))
    }

    @Test
    fun `committing both fields keeps the address when the count is the one that changed`() {
        val saved = LightChoice(target = "wled.local", leds = 60)
        assertEquals(LightChoice("strip.local:5000", 120), committedLights(saved, "strip.local:5000", "120"))
        assertEquals(LightChoice("strip.local", 60), committedLights(saved, "strip.local", "0"))
        assertEquals(LightChoice("wled.local", 120), committedLights(saved, "wled.local:99999", "120"))
    }
}
