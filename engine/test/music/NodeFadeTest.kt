package org.meshtastic.aether.music

import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NodeFadeTest {
    private val base = 0.82f
    private val floor = 0.1f
    private val bar = 2.0

    /** Seconds a part takes to fall from full to [floor] when it keeps [decay] every [bar] seconds. */
    private fun fadeSeconds(decay: Float): Double = ln(floor.toDouble()) / ln(decay.toDouble()) * bar

    @Test
    fun `a busy mesh keeps the genre's own fade`() {
        assertEquals(base, NodeFade.decay(base, floor, bar, packetsPerMinute = 600.0))
    }

    @Test
    fun `a quiet mesh holds a part for about three of its gaps between packets`() {
        val decay = NodeFade.decay(base, floor, bar, packetsPerMinute = 1.5)
        assertEquals(120.0, fadeSeconds(decay), 1.0)
    }

    @Test
    fun `the fade never passes its longest even on a silent mesh`() {
        val silent = NodeFade.decay(base, floor, bar, packetsPerMinute = 0.0)
        assertEquals(NodeFade.MAX_FADE_SECONDS, fadeSeconds(silent), 1.0)
        assertEquals(silent, NodeFade.decay(base, floor, bar, packetsPerMinute = 0.01))
    }

    @Test
    fun `the fade lengthens steadily as the mesh quiets`() {
        val rates = listOf(600.0, 30.0, 10.0, 3.0, 1.0, 0.1)
        val fades = rates.map { fadeSeconds(NodeFade.decay(base, floor, bar, it)) }
        assertTrue(fades.zipWithNext().all { (a, b) -> b >= a }, "fades $fades")
    }
}
