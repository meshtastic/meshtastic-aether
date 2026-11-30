package org.meshtastic.aether.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GenerativeAlgorithmsTest {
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
    }
}
