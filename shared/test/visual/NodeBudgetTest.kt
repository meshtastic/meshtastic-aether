package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.NodeAllowance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NodeBudgetTest {
    private var now = 0L
    private val published = ArrayList<Int>()
    private val budget = NodeBudget { published += it }

    /** [seconds] of frames, every [slowEvery]th one taking [slowNanos] instead of a 60 Hz frame. */
    private fun run(seconds: Int, orbs: () -> Int, slowEvery: Int = 0, slowNanos: Long = 50_000_000L) {
        val end = now + seconds * 1_000_000_000L
        var i = 0
        while (now < end) {
            now += if (slowEvery > 0 && i % slowEvery == 0) slowNanos else FRAME
            budget.record(now, orbs())
            i++
        }
    }

    @Test
    fun `smooth frames with the scene full grow the allowance`() {
        run(30, orbs = { budget.nodes })
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
        assertEquals(budget.nodes, published.last())
    }

    @Test
    fun `smooth frames with room to spare leave it alone`() {
        run(30, orbs = { 50 })
        assertEquals(NodeAllowance.FLOOR, budget.nodes)
        assertTrue(published.isEmpty())
    }

    @Test
    fun `slipping frames drop it to just under the orbs on screen`() {
        run(20, orbs = { budget.nodes })
        val grown = budget.nodes
        run(4, orbs = { grown }, slowEvery = 4)
        assertEquals((grown * 0.9).toInt(), budget.nodes)
    }

    // A TV that runs every frame on alternate vsyncs is slow, not a 30 Hz screen.
    @Test
    fun `a device that never makes 60 fps stays at the floor`() {
        run(30, orbs = { budget.nodes }, slowEvery = 1, slowNanos = 33_333_333L)
        assertEquals(NodeAllowance.FLOOR, budget.nodes)
    }

    @Test
    fun `a pause does not count as a slow frame`() {
        run(10, orbs = { budget.nodes })
        val before = budget.nodes
        now += 5_000_000_000L
        budget.record(now, before)
        run(1, orbs = { before })
        assertTrue(budget.nodes >= before)
    }

    // Regression: an LTPO display idling from 120 Hz back to 60 Hz must not pin the allowance to the floor.
    @Test
    fun `stepping from 120 Hz to steady 60 Hz keeps growing the allowance`() {
        val fast = 8_333_333L
        val end120 = now + 4_000_000_000L
        while (now < end120) {
            now += fast
            budget.record(now, budget.nodes)
        }
        val after120 = budget.nodes
        run(10, orbs = { budget.nodes })
        assertTrue(budget.nodes > after120, "dropped from $after120 to ${budget.nodes} at steady 60 Hz")
    }

    private companion object {
        const val FRAME = 16_666_667L
    }
}
