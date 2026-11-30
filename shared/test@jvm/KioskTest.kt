package org.meshtastic.aether

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.meshtastic.aether.ui.Controls
import org.meshtastic.aether.ui.KeyAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KioskTest {
    private val sessions = SessionHost(CoroutineScope(Job()))

    // Regression guard: a passer-by pressing D twice at a kiosk must not end the session, nor see the confirm hint.
    @Test
    fun `a kiosk ignores the Disconnect key and never arms its confirmation`() {
        val controls = Controls()
        assertFalse(performAction(KeyAction.Disconnect, controls, HostWindow(), sessions, disconnect = null))
        assertFalse(performAction(KeyAction.Disconnect, controls, HostWindow(), sessions, disconnect = null))
        assertFalse(controls.disconnect.armed)
    }

    // The other keys still work at a kiosk, and outside one D still disconnects on the second press.
    @Test
    fun `outside a kiosk the second D press disconnects`() {
        val controls = Controls()
        var stopped = 0
        assertTrue(performAction(KeyAction.Disconnect, controls, HostWindow(), sessions) { stopped++ })
        assertTrue(controls.disconnect.armed)
        performAction(KeyAction.Disconnect, controls, HostWindow(), sessions) { stopped++ }
        assertEquals(1, stopped)
        assertTrue(performAction(KeyAction.ToggleMute, Controls(), HostWindow(), sessions, disconnect = null))
    }
}
