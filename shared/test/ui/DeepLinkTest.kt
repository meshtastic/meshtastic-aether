package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeepLinkTest {
    @Test
    fun `the custom scheme and the web hosts read the same paths`() {
        val expected = DeepLink.Connect(LinkChoice.Tcp("192.168.1.1", 4403))
        assertEquals(expected, parseDeepLink("meshtastic://aether/connections?address=t192.168.1.1:4403"))
        assertEquals(expected, parseDeepLink("https://aether.meshtastic.org/connections?address=t192.168.1.1:4403"))
        assertEquals(expected, parseDeepLink("https://aether-snapshot.meshtastic.org/connections?address=t192.168.1.1"))
        assertEquals(expected, parseDeepLink("http://AETHER.meshtastic.org/Connections/?address=t192.168.1.1#top"))
    }

    // The Android app's own links and other hosts belong to someone else.
    @Test
    fun `links to other apps and hosts are not ours`() {
        assertNull(parseDeepLink("meshtastic://meshtastic/connections?address=t192.168.1.1"))
        assertNull(parseDeepLink("https://meshtastic.org/connections?address=t192.168.1.1"))
        assertNull(parseDeepLink("https://aether.meshtastic.org.evil.example/connections"))
        assertNull(parseDeepLink("--tcp"))
        assertNull(parseDeepLink("node.local:4403"))
        assertNull(parseDeepLink(""))
        assertNull(parseDeepLink("-"))
        assertNull(parseDeepLink("a"))
    }

    @Test
    fun `a path with no screen here is ignored`() {
        assertNull(parseDeepLink("meshtastic://aether/"))
        assertNull(parseDeepLink("meshtastic://aether/nodes/42"))
        assertNull(parseDeepLink("meshtastic://aether/connections/extra"))
    }

    @Test
    fun `connections with no address opens the connect screen`() {
        assertEquals(DeepLink.Connections, parseDeepLink("meshtastic://aether/connections"))
        assertEquals(DeepLink.Connections, parseDeepLink("meshtastic://aether/connections?address="))
    }

    @Test
    fun `the android transport prefixes name the link`() {
        assertEquals(
            DeepLink.Connect(LinkChoice.Tcp("node.local", 4404)),
            parseDeepLink("meshtastic://aether/connections?address=tnode.local:4404"),
        )
        assertEquals(
            DeepLink.Connect(LinkChoice.Serial("/dev/ttyUSB0", "/dev/ttyUSB0")),
            parseDeepLink("meshtastic://aether/connections?address=s%2Fdev%2FttyUSB0"),
        )
        assertEquals(DeepLink.Disconnect, parseDeepLink("meshtastic://aether/connections?address=n"))
    }

    @Test
    fun `a websocket url is a websocket link`() {
        assertEquals(
            DeepLink.Connect(LinkChoice.WebSocket("wss://meshtastic.local/api/v1/ws")),
            parseDeepLink("https://aether.meshtastic.org/connections?address=wss%3A%2F%2Fmeshtastic.local%2Fapi%2Fv1%2Fws"),
        )
        assertEquals(
            DeepLink.Connect(LinkChoice.WebSocket("ws://10.0.0.5/ws")),
            parseDeepLink("meshtastic://aether/connections?pin=123456&address=ws://10.0.0.5/ws"),
        )
    }

    // Bluetooth needs a scan here, and a bad address is no reason to connect anywhere: show the connect screen.
    @Test
    fun `an address that cannot be used falls back to the connect screen`() {
        val fallback = DeepLink.Connections
        assertEquals(fallback, parseDeepLink("meshtastic://aether/connections?address=xAA:BB:CC:DD:EE:FF&pin=123456"))
        assertEquals(fallback, parseDeepLink("meshtastic://aether/connections?address=tnode:99999"))
        assertEquals(fallback, parseDeepLink("meshtastic://aether/connections?address=t"))
        assertEquals(fallback, parseDeepLink("meshtastic://aether/connections?address=q42"))
    }

    @Test
    fun `percent escapes decode as utf-8 and a broken escape stays as typed`() {
        assertEquals("a b/ü", percentDecode("a+b%2F%C3%BC"))
        assertEquals("100%", percentDecode("100%"))
        assertEquals("%zz", percentDecode("%zz"))
        assertEquals("x", queryValue("a=1&address=x&address=y", "address"))
        assertNull(queryValue("a=1", "address"))
    }

    @Test
    fun `a deep link on the command line asks before connecting`() {
        val args = arrayOf("meshtastic://aether/connections?address=tnode.local")
        val launch = parseLaunchArgs(args)
        assertTrue(launch.ask)
        assertNull(launch.link)
        assertEquals(LinkChoice.Tcp("node.local", 4403), launchPrompt(args))
        val screen = arrayOf("--demo", "meshtastic://aether/connections")
        assertTrue(parseLaunchArgs(screen).ask)
        assertNull(launchPrompt(screen))
        assertNull(launchPrompt(arrayOf("--tcp", "node.local")))
    }

    @Test
    fun `a deep link connection is a question not a countdown`() {
        val pending = PendingConnect.confirm(LinkChoice.Tcp("node.local", 4403))
        assertTrue(pending.confirm)
        assertEquals("Connect to node.local:4403?", pending.text(0))
        assertEquals("Connect to node.local:4403?", pending.spoken(0))
    }

    @Test
    fun `an incoming link is taken once`() {
        IncomingLinks.post(DeepLink.Disconnect)
        assertEquals(DeepLink.Disconnect, IncomingLinks.take())
        assertNull(IncomingLinks.take())
    }
}
