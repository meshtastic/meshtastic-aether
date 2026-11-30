package org.meshtastic.aether.synth

import org.meshtastic.aether.music.Ornaments
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class ListenerTest {
    private val east = (PI / 2).toFloat()

    @Test
    fun `with no heading every note keeps its composed place`() {
        assertEquals(0.3f, Listener.turnedPan(0.3f, east, Float.NaN))
        assertEquals(east, Listener.turnedAzimuth(east, Float.NaN))
    }

    @Test
    fun `a note with no bearing keeps its pan whatever the heading`() {
        assertEquals(0.3f, Listener.turnedPan(0.3f, Float.NaN, east))
        assertEquals(Float.NaN, Listener.turnedAzimuth(Float.NaN, east))
    }

    @Test
    fun `facing east puts an eastern node ahead and a northern one on the left`() {
        assertEquals(0f, Listener.turnedPan(Ornaments.MAX_PAN, east, east), 1e-6f)
        assertEquals(0f, Listener.turnedAzimuth(east, east), 1e-6f)
        assertEquals(-Ornaments.MAX_PAN, Listener.turnedPan(0f, 0f, east), 1e-6f)
    }
}
