package org.meshtastic.aether.light

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LightTargetTest {
    @Test
    fun `an address without a port goes to WLED's DDP port 4048`() {
        assertEquals(LightTarget("wled.local", 4048), LightTarget.parse("wled.local"))
        assertEquals(LightTarget("192.168.1.50", 4048), LightTarget.parse(" http://192.168.1.50/ "))
        assertEquals(LightTarget("fe80::1", 4048), LightTarget.parse("fe80::1"))
    }

    @Test
    fun `a port is read after the host or a bracketed IPv6 literal and must be 1 to 65535`() {
        assertEquals(LightTarget("wled.local", 21324), LightTarget.parse("wled.local:21324"))
        assertEquals(LightTarget("fe80::1", 5000), LightTarget.parse("[fe80::1]:5000"))
        assertNull(LightTarget.parse("wled.local:0"))
        assertNull(LightTarget.parse("wled.local:65536"))
        assertNull(LightTarget.parse("[fe80::1]5000"))
        assertNull(LightTarget.parse("  "))
    }

    @Test
    fun `a pasted web address keeps its host on the DDP port and a flag is not a host`() {
        assertEquals(LightTarget("wled.local", 4048), LightTarget.parse("http://wled.local:80/settings"))
        assertEquals(LightTarget("wled.local", 4048), LightTarget.parse("http://wled.local?x=1"))
        assertEquals(LightTarget("wled.local", 4048), LightTarget.parse("http://wled.local#top"))
        assertNull(LightTarget.parse("--demo"))
    }
}
