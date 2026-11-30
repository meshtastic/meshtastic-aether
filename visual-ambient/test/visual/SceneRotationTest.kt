package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.ParamValues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneRotationTest {
    private fun steady(perSecond: Int, seconds: Int = 120): Double {
        val r = SceneRotation()
        repeat(seconds) {
            repeat(perSecond) { r.kick() }
            r.step(1.0, ParamValues.NEUTRAL)
        }
        return r.impulse
    }

    @Test
    fun `the first packet on a quiet mesh kicks the full step`() {
        val r = SceneRotation()
        r.kick()
        assertEquals(SceneModel.PACKET_IMPULSE, r.impulse, 1e-12)
    }

    // Regression: a fixed 0.2 kick decaying over 10 s pinned the impulse at full from about one packet every two
    // seconds, so a busy mesh and a very busy one turned alike.
    @Test
    fun `a busier mesh pushes harder without pinning the impulse at full`() {
        val slow = steady(1)
        val busy = steady(4)
        assertTrue(slow < 1.0 && busy < 1.0, "slow $slow busy $busy")
        assertTrue(busy > slow, "slow $slow busy $busy")
    }
}
