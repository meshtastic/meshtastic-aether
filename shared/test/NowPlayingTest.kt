package org.meshtastic.aether

import org.meshtastic.aether.ui.Picks
import org.meshtastic.aether.ui.TestGenre
import org.meshtastic.aether.ui.TestVisual
import org.meshtastic.aether.ui.Transport
import kotlin.test.Test
import kotlin.test.assertEquals

class NowPlayingTest {
    private val picks = Picks(TestGenre("ambient"), TestVisual("constellation"))

    @Test
    fun `the title is the genre and the subtitle the visual source and nodes heard`() {
        val playing = nowPlaying(picks, Transport.Mqtt, 38)
        assertEquals("Ambient", playing.title)
        assertEquals("Constellation · MQTT · 38 nodes heard", playing.subtitle)
    }

    @Test
    fun `demo mode is named in full so it never reads as a live mesh`() {
        assertEquals("Constellation · Demo Mode · 1 node heard", nowPlaying(picks, Transport.Demo, 1).subtitle)
    }

    @Test
    fun `the replay has no source to name`() {
        assertEquals("Constellation · 0 nodes heard", nowPlaying(picks, null, 0).subtitle)
    }
}
