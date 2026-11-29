package org.meshtastic.aether.techno

import kotlin.test.Test
import kotlin.test.assertEquals

class StepGridTest {
    private val grid = StepGrid(anchor = 1000.0, stepFrames = 100.0, swing = 0.1)

    @Test
    fun `a frame on or before a step takes that step`() {
        assertEquals(1000L, grid.firstAtOrAfter(0L))
        assertEquals(1000L, grid.firstAtOrAfter(1000L))
        assertEquals(1200L, grid.firstAtOrAfter(1150L))
    }

    @Test
    fun `odd steps sound swung late and a frame just past the straight time still takes them`() {
        assertEquals(1110L, grid.firstAtOrAfter(1001L))
        assertEquals(1110L, grid.firstAtOrAfter(1105L))
        assertEquals(1200L, grid.firstAtOrAfter(1111L))
    }

    @Test
    fun `frames before a tempo change follow the old grid until the new anchor`() {
        val retimed = grid.retimed(anchor = 2000.0, stepFrames = 50.0)
        assertEquals(1800L, retimed.firstAtOrAfter(1750L))
        assertEquals(2000L, retimed.firstAtOrAfter(1950L))
        assertEquals(2055L, retimed.firstAtOrAfter(2001L))
    }
}
