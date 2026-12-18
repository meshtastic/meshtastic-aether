package org.meshtastic.aether.mood

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Expected scales are 2 to the octave moves stated in [VisualClocks], worked by hand. */
class VisualClocksTest {
    private fun sig(value: Double, confidence: Double = 1.0) = MoodSignal(value, confidence)

    @Test
    fun `no data leaves every clock at its base period`() {
        assertEquals(1.0, VisualClocks.breathScale(MoodSignal.NEUTRAL))
        assertEquals(1.0, VisualClocks.driftScale(MoodSignal.NEUTRAL, MoodSignal.NEUTRAL))
        assertEquals(1.0, VisualClocks.anchorScale(MoodSignal.NEUTRAL))
        // An extreme value nobody trusts yet moves nothing.
        assertEquals(1.0, VisualClocks.breathScale(sig(1.0, 0.0)))
        assertEquals(1.0, VisualClocks.driftScale(sig(1.0, 0.0), sig(0.0, 0.0)))
        assertEquals(1.0, VisualClocks.anchorScale(sig(1.0, 0.0)))
    }

    // Regression: the sign flipped would make a busy mesh breathe slowly.
    @Test
    fun `a busy mesh breathes quicker and a quiet one slower`() {
        assertEquals(2.0.pow(-0.7), VisualClocks.breathScale(sig(1.0)), 1e-12)
        assertEquals(2.0.pow(0.7), VisualClocks.breathScale(sig(0.0)), 1e-12)
        assertEquals(2.0.pow(-0.35), VisualClocks.breathScale(sig(1.0, 0.5)), 1e-12)
    }

    @Test
    fun `busy activity and a poor link quicken the drift and calm ones slow it`() {
        assertEquals(2.0.pow(-0.6), VisualClocks.driftScale(sig(1.0), sig(0.0)), 1e-12)
        assertEquals(2.0.pow(0.6), VisualClocks.driftScale(sig(0.0), sig(1.0)), 1e-12)
        // Busy but with a strong link: the two cancel.
        assertEquals(1.0, VisualClocks.driftScale(sig(1.0), sig(1.0)), 1e-12)
    }

    // Regression: dividing by two always (as the old mode lean did) caps one trusted signal at half the move.
    @Test
    fun `one fully trusted signal alone reaches the full drift move`() {
        assertEquals(2.0.pow(-0.6), VisualClocks.driftScale(sig(1.0), MoodSignal.NEUTRAL), 1e-12)
        assertEquals(2.0.pow(-0.6), VisualClocks.driftScale(MoodSignal.NEUTRAL, sig(0.0)), 1e-12)
    }

    @Test
    fun `a strong link slows the anchor ring and a weak one quickens it`() {
        assertEquals(2.0.pow(0.4), VisualClocks.anchorScale(sig(1.0)), 1e-12)
        assertEquals(2.0.pow(-0.4), VisualClocks.anchorScale(sig(0.0)), 1e-12)
    }

    @Test
    fun `every scale stays well inside the scene clock range`() {
        for (v in listOf(0.0, 0.5, 1.0)) {
            for (w in listOf(0.0, 0.5, 1.0)) {
                for (x in listOf(
                    VisualClocks.breathScale(sig(v)),
                    VisualClocks.driftScale(sig(v), sig(w)),
                    VisualClocks.anchorScale(sig(v)),
                )) {
                    assertTrue(x in 0.25..4.0, "$x")
                }
            }
        }
    }
}
