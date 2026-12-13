package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MeshEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LinkMarginTest {
    private fun linkAt(spreadFactor: Int?, snr: Float): Double {
        val m = MeshMood()
        m.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, 0, spreadFactor))
        m.onEvent(MeshEvent.Connection(ConnectionState.Connected, 1))
        for (i in 0 until 10) m.onEvent(packet(1L + i, 1000L + i * 1000, snr = snr))
        return m.advance(11_000).linkQuality
    }

    @Test
    fun `link quality is the SNR margin above the preset floor over a 30 dB span`() {
        assertEquals((6.0 + 17.5) / 30.0, linkAt(11, 6f), 1e-9)
        assertEquals((6.0 + 7.5) / 30.0, linkAt(7, 6f), 1e-9)
    }

    @Test
    fun `the same SNR is a weaker link at a faster preset`() {
        assertTrue(linkAt(7, 6f) < linkAt(12, 6f))
    }

    @Test
    fun `an unknown preset takes the margin above the SF12 floor`() {
        assertEquals((6.0 + 20.0) / 30.0, linkAt(null, 6f), 1e-9)
    }
}
