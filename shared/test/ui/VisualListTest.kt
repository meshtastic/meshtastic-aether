package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VisualListTest {
    @Test
    fun `match genre names the visual it draws now`() {
        assertEquals("Follows the genre: Orbit now", matchGenreDescription(TestVisual("orbit")))
    }

    @Test
    fun `the pinned visual is saved and a return to match genre forgets it`() {
        val s = Settings(MemoryStore())
        assertNull(s.visual)
        s.visual = "orbit"
        assertEquals("orbit", s.visual)
        s.visual = null
        assertNull(s.visual)
    }
}
