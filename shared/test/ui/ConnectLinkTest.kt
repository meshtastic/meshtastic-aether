package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConnectLinkTest {
    // Regression: the browser has no raw sockets and offering Network there leads to a dead pane.
    @Test
    fun `the screen opens on the pending kind then the last chosen then the first real link`() {
        val all = availableTransports(supportsTcp = true, bluetooth = true)
        val web = availableTransports(supportsTcp = false, bluetooth = false)
        assertEquals(Transport.WebSocket, initialTransport(all, Transport.WebSocket, Transport.Demo))
        assertEquals(Transport.Demo, initialTransport(all, null, Transport.Demo))
        assertEquals(Transport.Network, initialTransport(all, null, null))
        assertEquals(Transport.WebSocket, initialTransport(web, null, null))
        assertEquals(Transport.WebSocket, initialTransport(web, Transport.Network, Transport.Bluetooth), "kinds the platform lacks are skipped")
    }

    @Test
    fun `USB sits between Bluetooth and WebSocket where the platform has serial`() {
        assertEquals(
            listOf(Transport.Network, Transport.Bluetooth, Transport.Serial, Transport.WebSocket, Transport.Mqtt, Transport.Demo),
            availableTransports(supportsTcp = true, bluetooth = true, serial = true),
        )
        assertEquals(listOf(Transport.WebSocket, Transport.Mqtt, Transport.Demo), availableTransports(supportsTcp = false, bluetooth = false, serial = false))
    }

    @Test
    fun `a serial link needs a pick and names itself by its label`() {
        assertNull(currentLink(Transport.Serial, "h", "1", "ws://x"))
        assertEquals("RAK4631", LinkChoice.Serial("/dev/ttyACM0", "RAK4631").label())
        assertEquals(Transport.Serial, LinkChoice.Serial("/dev/ttyACM0", "RAK4631").transport())
    }

    @Test
    fun `the WebSocket prefill is wss for the browser and ws for the native apps on the firmware path`() {
        assertEquals("wss://meshtastic.local/api/v1/ws", defaultWebSocketUrl(secure = true))
        assertEquals("ws://meshtastic.local/api/v1/ws", defaultWebSocketUrl(secure = false))
    }

    @Test
    fun `likely Meshtastic ports come first and the rest follow by label`() {
        val ports = listOf(
            org.meshtastic.aether.serial.SerialRadio("/dev/b", "zeta", false),
            org.meshtastic.aether.serial.SerialRadio("/dev/c", "Heltec", true),
            org.meshtastic.aether.serial.SerialRadio("/dev/a", "alpha", false),
        )
        assertEquals(listOf("Heltec", "alpha", "zeta"), orderedPorts(ports).map { it.label })
    }

    @Test
    fun `the chooser offers only the kinds the platform can run with real links first and the demo last`() {
        assertEquals(listOf(Transport.WebSocket, Transport.Mqtt, Transport.Demo), availableTransports(supportsTcp = false, bluetooth = false))
        assertEquals(
            listOf(Transport.Network, Transport.Bluetooth, Transport.WebSocket, Transport.Mqtt, Transport.Demo),
            availableTransports(supportsTcp = true, bluetooth = true),
        )
        assertEquals(listOf(Transport.Bluetooth, Transport.WebSocket, Transport.Mqtt, Transport.Demo), availableTransports(supportsTcp = false, bluetooth = true))
    }

    // Regression: a signal word flipped at the wrong dBm; the edges belong to the stronger word.
    @Test
    fun `signal words change at minus 60 70 and 80 dBm`() {
        assertEquals("Strong", signalLabel(-60))
        assertEquals("Good", signalLabel(-61))
        assertEquals("Good", signalLabel(-70))
        assertEquals("Fair", signalLabel(-71))
        assertEquals("Fair", signalLabel(-80))
        assertEquals("Weak", signalLabel(-81))
        assertEquals("Signal unknown", signalLabel(null))
    }

    @Test
    fun `an address tail is the last five characters so same named radios differ`() {
        assertEquals("EE:FF", addressTail("AA:BB:CC:DD:EE:FF"))
        assertEquals("AB", addressTail("AB"))
    }

    // Regression: the URL was checked only by an exception after submit.
    @Test
    fun `a websocket url needs a ws or wss scheme and a host`() {
        assertNull(webSocketError("ws://meshtastic.local:80/api/v1/ws"))
        assertNull(webSocketError("  WSS://node.example/ws "))
        assertEquals(WS_BLANK_ERROR, webSocketError("  "))
        for (bad in listOf("http://node/ws", "node.local", "ws://", "ws:///ws")) assertEquals(WS_SCHEME_ERROR, webSocketError(bad), bad)
    }

    // Regression: Connect now used the saved link and not the fields on screen.
    @Test
    fun `the current link follows the visible fields`() {
        assertEquals(LinkChoice.Demo, currentLink(Transport.Demo, "", "", ""))
        assertEquals(LinkChoice.Tcp("h", 99), currentLink(Transport.Network, "h", "99", "ws://x"))
        assertNull(currentLink(Transport.Network, "", "99", ""))
        assertEquals(LinkChoice.WebSocket("ws://x/ws"), currentLink(Transport.WebSocket, "h", "1", " ws://x/ws "))
        assertNull(currentLink(Transport.WebSocket, "h", "1", "x"))
        assertNull(currentLink(Transport.Bluetooth, "h", "1", "ws://x"))
    }

    @Test
    fun `a saved link maps to the pane that edits it`() {
        assertEquals(Transport.Network, LinkChoice.Tcp("h", 1).transport())
        assertEquals(Transport.WebSocket, LinkChoice.WebSocket("ws://a").transport())
        assertNull(LinkChoice.Replay.transport())
        assertNotNull(LinkChoice.Demo.transport())
    }

    @Test
    fun `the countdown progress total is what it started with`() {
        val c = Countdown(5)
        val p = PendingConnect(LinkChoice.Demo, c)
        c.tick()
        assertEquals(5, p.totalSeconds)
    }
}
