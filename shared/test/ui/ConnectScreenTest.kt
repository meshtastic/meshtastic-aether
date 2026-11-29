package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ConnectScreenTest {
    // Regression: an out of range port silently became 4403 and connected to the wrong thing.
    @Test
    fun `a port outside one to 65535 is an error and not the default`() {
        for (bad in listOf("0", "65536", "99999", "99999999999")) {
            assertEquals(NetworkEntry.Invalid(PORT_ERROR), networkEntry("node.local", bad), "port $bad")
        }
    }

    @Test
    fun `a blank port means 4403 and a good port is kept`() {
        assertEquals(NetworkEntry.Valid(LinkChoice.Tcp("node.local", 4403)), networkEntry("node.local", ""))
        assertEquals(NetworkEntry.Valid(LinkChoice.Tcp("node.local", 4403)), networkEntry(" node.local ", "  "))
        assertEquals(NetworkEntry.Valid(LinkChoice.Tcp("h", 1)), networkEntry("h", "1"))
        assertEquals(NetworkEntry.Valid(LinkChoice.Tcp("h", 65535)), networkEntry("h", "65535"))
    }

    @Test
    fun `a blank host is invalid`() {
        assertIs<NetworkEntry.Invalid>(networkEntry("  ", "4403"))
    }
}
