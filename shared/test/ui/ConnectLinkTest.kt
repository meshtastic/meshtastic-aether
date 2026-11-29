package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConnectLinkTest {
    @Test
    fun `the screen opens on the pending kind then the last chosen then the first real link`() {
        val all = availableTransports(bluetooth = true)
        val web = availableTransports(bluetooth = false)
        assertEquals(Transport.Mqtt, initialTransport(all, Transport.Mqtt, Transport.Demo))
        assertEquals(Transport.Demo, initialTransport(all, null, Transport.Demo))
        assertEquals(Transport.Network, initialTransport(all, null, null))
        assertEquals(Transport.Network, initialTransport(web, null, null))
        assertEquals(Transport.Network, initialTransport(web, null, Transport.Bluetooth), "kinds the platform lacks are skipped")
    }

    @Test
    fun `USB sits between Bluetooth and MQTT where the platform has serial`() {
        assertEquals(
            listOf(Transport.Network, Transport.Bluetooth, Transport.Serial, Transport.Mqtt, Transport.Demo),
            availableTransports(bluetooth = true, serial = true),
        )
        assertEquals(listOf(Transport.Network, Transport.Mqtt, Transport.Demo), availableTransports(bluetooth = false, serial = false))
    }

    // Regression: the WebSocket pane folded into Network, and a saved choice of it must not open on nothing.
    @Test
    fun `a saved WebSocket pane opens Network`() {
        assertEquals(Transport.Network, transportNamed("WebSocket"))
        assertEquals(Transport.Mqtt, transportNamed("Mqtt"))
        assertNull(transportNamed("Nope"))
        assertNull(transportNamed(null))
    }

    @Test
    fun `a serial link needs a pick and names itself by its label`() {
        assertNull(currentLink(Transport.Serial, ConnectForm("h", "1", Transport.Serial)))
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
        assertEquals(listOf(Transport.Network, Transport.Mqtt, Transport.Demo), availableTransports(bluetooth = false))
        assertEquals(
            listOf(Transport.Network, Transport.Bluetooth, Transport.Mqtt, Transport.Demo),
            availableTransports(bluetooth = true),
        )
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
        fun link(kind: Transport, host: String, port: String = "", tcp: Boolean = true) =
            currentLink(kind, ConnectForm(host, port, kind, tcp = tcp))
        assertEquals(LinkChoice.Demo, link(Transport.Demo, ""))
        assertEquals(LinkChoice.Tcp("h", 99), link(Transport.Network, "h", "99"))
        assertNull(link(Transport.Network, "", "99"))
        assertNull(link(Transport.Bluetooth, "ws://x"))
    }

    @Test
    fun `the Network address is a WebSocket URL by its scheme and the only kind a browser takes`() {
        assertEquals(NetworkEntry.Valid(LinkChoice.WebSocket("ws://x/ws")), networkEntry(" ws://x/ws ", "bad"))
        assertEquals(NetworkEntry.Valid(LinkChoice.WebSocket("WSS://x")), networkEntry("WSS://x", ""))
        assertEquals(NetworkEntry.Invalid(WS_SCHEME_ERROR), networkEntry("ws://", ""))
        assertEquals(NetworkEntry.Valid(LinkChoice.Tcp("node.local", 4403)), networkEntry("node.local", ""))
        assertEquals(NetworkEntry.Invalid(PORT_ERROR), networkEntry("node.local", "70000"))
        assertEquals(NetworkEntry.Invalid(HOST_ERROR), networkEntry(" ", "4403"))
        assertEquals(NetworkEntry.Invalid(WS_SCHEME_ERROR), networkEntry("node.local", "", tcp = false))
        assertEquals(NetworkEntry.Invalid(WS_BLANK_ERROR), networkEntry("", "", tcp = false))
        assertEquals(NetworkEntry.Valid(LinkChoice.WebSocket("wss://n/ws")), networkEntry("wss://n/ws", "", tcp = false))
    }

    @Test
    fun `a saved link maps to the pane that edits it`() {
        assertEquals(Transport.Network, LinkChoice.Tcp("h", 1).transport())
        assertEquals(Transport.Network, LinkChoice.WebSocket("ws://a").transport())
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
