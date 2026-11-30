package org.meshtastic.aether.visual

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmbientSizesTest {
    // Regression: a hard 2 dp ring at 0.45 to 0.70 read as a cursor.
    @Test
    fun `the anchor ring stays between a quarter and four tenths and breathes upward`() {
        assertEquals(0.25f, anchorRingAlpha(0f), 1e-6f)
        assertEquals(0.4f, anchorRingAlpha(1f), 1e-6f)
        assertTrue(anchorRingAlpha(0.5f) > anchorRingAlpha(0.2f))
        assertTrue(anchorFillAlpha(1f) < anchorRingAlpha(0f), "the fill is softer than the stroke")
        assertTrue(anchorFillAlpha(0f) > 0f)
    }
}
