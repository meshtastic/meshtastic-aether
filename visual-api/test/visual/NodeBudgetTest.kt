package org.meshtastic.aether.visual

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.log.LogSink
import org.meshtastic.aether.mesh.NodeAllowance
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NodeBudgetTest {
    private var now = 0L
    private val published = ArrayList<Int>()
    private val budget = NodeBudget { published += it }

    private val logged = ArrayList<String>()

    // Android's Log is a stub in local unit tests, so lines go to a list instead.
    private val savedSinks = Log.sinks.also { Log.sinks = listOf(LogSink { _, line -> logged += line }) }

    @AfterTest
    fun restoreSinks() {
        Log.sinks = savedSinks
    }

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
        run(6, orbs = { grown }, slowEvery = 4)
        assertEquals((grown * 0.9).toInt(), budget.nodes)
        assertTrue(logged.last().contains("-> ${budget.nodes} "), "logged the shrink")
    }

    // Regression: one burst of packets after an MQTT reconnect slowed one window and shed hundreds of orbs.
    @Test
    fun `one slow window leaves it alone`() {
        run(20, orbs = { budget.nodes })
        val grown = budget.nodes
        val before = published.size
        run(3, orbs = { grown }, slowEvery = 4)
        run(10, orbs = { grown })
        val lowest = published.drop(before).minOrNull() ?: grown
        assertTrue(lowest >= grown, "dropped from $grown to $lowest")
    }

    // Regression: a TV that draws every frame on alternate vsyncs at any orb count sat at the 200 floor for good, and
    // an MQTT session on msh/US showed 200 of a region's thousands of nodes.
    @Test
    fun `a device that never makes 60 fps grows while it keeps its own pace`() {
        run(30, orbs = { budget.nodes }, slowEvery = 1, slowNanos = 33_333_333L)
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
    }

    @Test
    fun `a 30 fps device whose frames slow as orbs grow shrinks back`() {
        run(20, orbs = { budget.nodes }, slowEvery = 1, slowNanos = 33_333_333L)
        val grown = budget.nodes
        run(6, orbs = { grown }, slowEvery = 1, slowNanos = 60_000_000L)
        assertEquals((grown * 0.9).toInt(), budget.nodes)
    }

    // Regression guard: an empty scene before the broker's first packets draws at the display's full rate, and taking
    // that as the pace would hold a TV that loads to 30 fps at the floor again.
    @Test
    fun `an empty scene's quick frames do not set the pace`() {
        run(4, orbs = { 0 })
        run(30, orbs = { budget.nodes }, slowEvery = 1, slowNanos = 33_333_333L)
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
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

    /** [seconds] of frames [frameNanos] apart on a display that reports [hz]. */
    private fun runAt(seconds: Int, frameNanos: Long, hz: Float) {
        val end = now + seconds * 1_000_000_000L
        while (now < end) {
            now += frameNanos
            budget.record(now, budget.nodes, hz)
        }
    }

    @Test
    fun `a 120 Hz display holding 120 fps grows the allowance`() {
        runAt(30, FAST, 120f)
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
    }

    // A 120 Hz phone that only ever draws 60 fps still holds that pace as orbs grow.
    @Test
    fun `a 120 Hz display drawn at a steady 60 fps grows it`() {
        runAt(30, FRAME, 120f)
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
    }

    @Test
    fun `falling from 120 to 60 fps on a 120 Hz display shrinks it`() {
        runAt(20, FAST, 120f)
        runAt(6, FRAME, 120f)
        val peak = published.max()
        assertTrue(budget.nodes < peak, "stayed at ${budget.nodes} from a peak of $peak")
    }

    @Test
    fun `a display that steps down to 60 Hz and says so keeps growing`() {
        runAt(4, FAST, 120f)
        val after120 = budget.nodes
        runAt(10, FRAME, 60f)
        assertTrue(budget.nodes > after120, "dropped from $after120 to ${budget.nodes} at a reported 60 Hz")
    }

    @Test
    fun `a nonsense reported rate falls back to the guess`() {
        runAt(30, FRAME, 1f)
        assertTrue(budget.nodes > 1000, "grew to ${budget.nodes}")
    }

    @Test
    fun `slipping frames with more orbs than allowance still shrink allowance`() {
        run(20, orbs = { budget.nodes })
        budget.restart()
        val grown = budget.nodes
        run(6, orbs = { grown + 500 }, slowEvery = 4)
        assertEquals((grown * 0.9).toInt(), budget.nodes)
    }

    @Test
    fun `restart clears a prior slow window`() {
        run(20, orbs = { budget.nodes })
        budget.restart()
        val grown = budget.nodes
        run(3, orbs = { grown }, slowEvery = 4)
        budget.restart()
        run(3, orbs = { grown }, slowEvery = 4)
        assertEquals(grown, budget.nodes, "restarting prevented the second slow window from shrinking allowance")
    }

    private companion object {
        const val FRAME = 16_666_667L
        const val FAST = 8_333_333L
    }
}
