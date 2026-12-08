package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class LightSettingsTest {
    @Test
    fun `the address note names the port the address gives and WLED's DDP port 4048 otherwise`() {
        assertEquals("Sends to UDP port 4048 (DDP).", lightPortNote("wled.local"))
        assertEquals("Sends to UDP port 5000 (DDP).", lightPortNote("wled.local:5000"))
    }
}
