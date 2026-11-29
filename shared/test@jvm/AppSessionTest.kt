package org.meshtastic.aether

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.meshtastic.aether.ui.LinkChoice
import org.meshtastic.aether.ui.MemoryStore
import org.meshtastic.aether.ui.Settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertNull

class AppSessionTest {
    private fun app(settings: Settings = Settings(MemoryStore())) = AppSession(
        settings,
        SessionHost(CoroutineScope(Job())),
        engineFor = { error("a failed start builds no engine") },
        failure = null,
        pending = null,
    )

    // Regression: jSerialComm throws a plain RuntimeException for a port that is gone, which escaped the start and
    // crashed the desktop app when a saved radio was unplugged before its auto-connect.
    @Test
    fun `a serial port that is gone shows a start failure instead of throwing`() {
        val app = app()
        app.start(LinkChoice.Serial("/dev/aether-test-no-such-port", "Missing radio"))
        assertNull(app.session)
        assertNotNull(app.failure)
    }

    // Regression: the connect form accepts a WebSocket scheme in any case, but the endpoint check rejects it with
    // IllegalArgumentException, which escaped the Connect click.
    @Test
    fun `a WebSocket address the endpoint check rejects shows a start failure instead of throwing`() {
        val app = app()
        app.start(LinkChoice.WebSocket("WS://node.local"))
        assertNull(app.session)
        assertNotNull(app.failure)
    }

    @Test
    fun `disconnect stops reconnecting at launch but keeps the saved connection`() {
        val settings = Settings(MemoryStore()).also { it.link = LinkChoice.Tcp("node.local", 4403) }
        assertTrue(settings.reconnects)
        app(settings).disconnect()
        assertFalse(settings.reconnects)
        assertEquals(LinkChoice.Tcp("node.local", 4403), settings.link)
    }
}
