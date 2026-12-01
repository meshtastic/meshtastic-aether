package org.meshtastic.aether.ui

import org.meshtastic.aether.Visuals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class PicksTest {
    private val ambient = TestGenre("ambient")
    private val dub = TestGenre("dub")
    private val orbit = TestVisual("orbit")

    // Regression: skipping past the last genre stopped instead of wrapping to the first.
    @Test
    fun `next genre moves along the list and wraps to the first`() {
        val picks = Picks(ambient)
        picks.nextGenre(listOf(ambient, dub))
        assertSame(dub, picks.genre)
        picks.nextGenre(listOf(ambient, dub))
        assertSame(ambient, picks.genre)
    }

    @Test
    fun `next visual pins the visual after the one the genre draws`() {
        val picks = Picks(ambient)
        assertNull(picks.pinnedVisual)
        picks.nextVisual(listOf(Visuals.default, orbit))
        assertSame(orbit, picks.pinnedVisual)
        picks.nextVisual(listOf(Visuals.default, orbit))
        assertSame(Visuals.default, picks.visual)
    }

    // A draft visual reached only by the --visual flag is not in the picker's list.
    @Test
    fun `next visual from a visual the list lacks moves to the first listed`() {
        val picks = Picks(ambient, TestVisual("draft"))
        picks.nextVisual(listOf(Visuals.default, orbit))
        assertSame(Visuals.default, picks.pinnedVisual)
    }

    @Test
    fun `an empty list leaves the picks alone`() {
        val picks = Picks(ambient, orbit)
        picks.nextGenre(emptyList())
        picks.nextVisual(emptyList())
        assertSame(ambient, picks.genre)
        assertSame(orbit, picks.pinnedVisual)
    }

    // Regression: a genre skipped from the system media controls left the open HUD's list on the old genre.
    @Test
    fun `the controls show picks changed from outside the window`() {
        val picks = Picks(ambient)
        val controls = Controls(genres = listOf(ambient, dub), visuals = listOf(Visuals.default, orbit), picks = picks)
        picks.nextGenre(listOf(ambient, dub))
        picks.nextVisual(listOf(Visuals.default, orbit))
        assertEquals(dub, controls.genre)
        assertEquals(orbit, controls.visual)
    }
}
