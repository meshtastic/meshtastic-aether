package org.meshtastic.aether.ambient

import org.meshtastic.aether.mood.MoodSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals

class LoopOpennessTest {
    private val mid = MoodSnapshot.NEUTRAL.copy(density = 0.5)

    @Test
    fun `an even drip of packets opens the bed loops and clumps close them`() {
        assertEquals(0.75, loopOpenness(0.5, mid.copy(burstiness = 0.0, burstinessConfidence = 1.0)), 1e-9)
        assertEquals(0.25, loopOpenness(0.5, mid.copy(burstiness = 1.0, burstinessConfidence = 1.0)), 1e-9)
    }

    @Test
    fun `random arrivals or an untrusted signal leave the loops as the density set them`() {
        assertEquals(0.5, loopOpenness(0.5, mid.copy(burstiness = 0.5, burstinessConfidence = 1.0)), 1e-9)
        assertEquals(0.5, loopOpenness(0.5, mid.copy(burstiness = 0.0, burstinessConfidence = 0.0)), 1e-9)
    }
}
