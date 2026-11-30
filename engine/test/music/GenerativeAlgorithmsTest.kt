package org.meshtastic.aether.music

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GenerativeAlgorithmsTest {
    @Test
    fun `factor oracle is empty at start deterministic and bounded under long streams`() {
        val a = FactorOracle(maxStates = 16)
        val b = FactorOracle(maxStates = 16)
        assertNull(a.next(Rng(1L)))
        for (i in 0 until 40) {
            val ev = OracleEvent(role = i % Chord.ROLES, band = 1, voice = Voice.Bell, gapSeconds = 0.75, node = i.toLong())
            a.add(ev)
            b.add(ev)
        }
        assertTrue(a.size <= 16, "oracle exceeded bound: ${a.size}")
        val ra = Rng(9L)
        val rb = Rng(9L)
        repeat(24) {
            val ea = a.next(ra)
            val eb = b.next(rb)
            assertNotNull(ea)
            assertEquals(ea, eb)
        }
    }

    @Test
    fun `kuramoto field stays independent at zero coupling and phase locks at strong coupling`() {
        val periods = doubleArrayOf(17.0, 19.0, 23.0, 29.0)
        val initPhases = doubleArrayOf(0.0, 0.25, 0.5, 0.75)
        val uncoupled = KuramotoField(periods, initPhases)
        val coupled = KuramotoField(periods, initPhases)
        var uncoupledFires = 0
        var coupledFires = 0
        repeat(240) {
            uncoupled.advance(1.0, coupling = 0.0) { uncoupledFires++ }
            coupled.advance(1.0, coupling = 1.2) { coupledFires++ }
        }
        assertTrue(uncoupledFires > 20)
        assertTrue(coupledFires > 20)
        assertTrue(
            coupled.orderParameter() > 0.85,
            "expected coupled order parameter > 0.85, got ${coupled.orderParameter()}",
        )
        assertTrue(
            coupled.orderParameter() > uncoupled.orderParameter(),
            "expected coupled ${coupled.orderParameter()} > uncoupled ${uncoupled.orderParameter()}",
        )
    }

    @Test
    fun `turing register locks cleanly at zero mutation and drifts under positive mutation`() {
        val locked = TuringRegister(seed = 42L, length = 8)
        val rng = Rng(1L)
        val first = BooleanArray(8) { locked.step(rng, mutation = 0.0) }
        val second = BooleanArray(8) { locked.step(rng, mutation = 0.0) }
        assertTrue(first.contentEquals(second), "zero mutation should repeat identically")

        val drifting = TuringRegister(seed = 42L, length = 8)
        val rng2 = Rng(1L)
        val a = BooleanArray(8) { drifting.step(rng2, mutation = 0.35) }
        val b = BooleanArray(8) { drifting.step(rng2, mutation = 0.35) }
        val c = BooleanArray(8) { drifting.step(rng2, mutation = 0.35) }
        assertFalse(a.contentEquals(b) && b.contentEquals(c), "positive mutation should evolve the loop")
    }

    @Test
    fun `euclidean necklaces match classical rhythms and wrap cleanly with rotation`() {
        // E(3, 8) = Cuban tresillo: x . . x . . x .
        val tresillo = (0L until 8L).map { Euclidean.hit(it, pulses = 3, steps = 8) }
        assertEquals(3, tresillo.count { it })
        assertEquals(listOf(true, false, false, true, false, false, true, false), tresillo)

        // E(5, 16) rotated by 2 has the exact same pulse count and shifted hits.
        val r0 = (0L until 16L).map { Euclidean.hit(it, pulses = 5, steps = 16, rotation = 0) }
        val r2 = (0L until 16L).map { Euclidean.hit(it, pulses = 5, steps = 16, rotation = 2) }
        assertEquals(5, r0.count { it })
        assertEquals(5, r2.count { it })
        for (i in 0 until 16) assertEquals(r0[(i + 2) % 16], r2[i])
        assertTrue(abs(r0.count { it } - 5) == 0)
    }
}
