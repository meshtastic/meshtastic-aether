package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MeshEvent
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BurstinessTest {
    private fun feed(gapSeconds: (Int) -> Double, count: Int): MoodSignal {
        val b = Burstiness()
        var at = 0L
        b.onPacket(at)
        for (i in 0 until count) {
            at += (gapSeconds(i) * 1000).toLong()
            b.onPacket(at)
        }
        return b.read(at)
    }

    @Test
    fun `the silence across a dropped link is not read as a gap between packets`() {
        val m = MeshMood()
        for (i in 0 until 40) m.onEvent(packet(1L + i % 5, i * 5_000L))
        m.onEvent(MeshEvent.Connection(ConnectionState.Lost, 200_000L))
        m.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, 320_000L))
        m.onEvent(MeshEvent.Connection(ConnectionState.Connected, 320_001L))
        for (i in 0 until 20) m.onEvent(packet(1L + i % 5, 321_000L + i * 5_000L))
        assertEquals(0.0, m.advance(420_000L).burstiness, 1e-9)
    }

    @Test
    fun `strictly periodic packets read as an even drip`() {
        val s = feed({ 5.0 }, 60)
        assertEquals(0.0, s.value, 1e-9)
        assertEquals(1.0, s.confidence, 1e-9)
    }

    @Test
    fun `a Poisson stream reads near random arrivals`() {
        val rnd = Random(7)
        val s = feed({ -ln(1.0 - rnd.nextDouble()) * 5.0 }, 110)
        assertTrue(s.value in 0.35..0.65, "poisson read ${s.value}")
    }

    @Test
    fun `packets in clumps with long silences read as clumped`() {
        // Ten packets 0.5 s apart, then a 100 s silence, repeated: CV about 2.8, past the 1.4 top.
        val s = feed({ if (it % 10 == 0) 100.0 else 0.5 }, 100)
        assertEquals(1.0, s.value, 1e-9)
    }

    @Test
    fun `fewer than eight gaps hold the neutral at no confidence`() {
        val s = feed({ 5.0 }, 7)
        assertEquals(MoodSignal.NEUTRAL, s)
    }

    @Test
    fun `gaps older than ten minutes drop out of the window`() {
        val b = Burstiness()
        for (i in 0..20) b.onPacket(i * 1000L)
        assertEquals(MoodSignal.NEUTRAL, b.read(20_000L + 11 * 60_000L))
    }

    @Test
    fun `the mood reads packets arriving evenly as an even drip`() {
        val m = MeshMood()
        for (i in 0 until 40) m.onEvent(packet(1L + i % 5, i * 5_000L))
        val s = m.advance(40 * 5_000L)
        assertEquals(0.0, s.burstiness, 1e-9)
        assertTrue(s.burstinessConfidence > 0.9)
    }

    @Test
    fun `clumped packets quicken the drift and an even drip slows it by the drift octaves`() {
        val none = MoodSignal.NEUTRAL
        assertEquals(
            2.0.pow(-VisualClocks.DRIFT_OCTAVES),
            VisualClocks.driftScale(none, none, MoodSignal(1.0, 1.0)),
            1e-9,
        )
        assertEquals(
            2.0.pow(VisualClocks.DRIFT_OCTAVES),
            VisualClocks.driftScale(none, none, MoodSignal(0.0, 1.0)),
            1e-9,
        )
        assertEquals(1.0, VisualClocks.driftScale(none, none, MoodSignal(1.0, 0.0)), 1e-9)
    }
}
