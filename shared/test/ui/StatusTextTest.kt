package org.meshtastic.aether.ui

import org.meshtastic.aether.mesh.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StatusTextTest {
    // Regression: the status line said "Listening" while the overlay said "warming up" for the same state.
    @Test
    fun `the status line and the overlay name a link state the same way`() {
        assertEquals("Listening", linkStatusText(ConnectionState.WarmingUp))
        for (s in listOf(
            ConnectionState.Connecting,
            ConnectionState.WarmingUp,
        )) {
            assertEquals(linkStatusText(s), statusLineText(s, null))
        }
        assertEquals("The connection dropped. Retrying.", statusLineText(ConnectionState.Lost, null))
        for (s in ConnectionState.entries) assertTrue(linkStatusText(s).first().isUpperCase(), "$s starts uppercase")
    }

    @Test
    fun `a settled link shows no status line and an error shows in its place`() {
        for (s in listOf(
            ConnectionState.Connected,
            ConnectionState.Simulated,
            ConnectionState.Replaying,
        )) {
            assertNull(statusLineText(s, null), "$s")
        }
        assertEquals(
            "Couldn't reach a:1. Retrying.",
            statusLineText(ConnectionState.Connecting, "Couldn't reach a:1. Retrying."),
        )
    }

    // The line reads "Couldn't reach host:port. Retrying.", never the exception text.
    @Test
    fun `an unreachable host reads as a retry line with the target`() {
        assertEquals("Couldn't reach meshtastic.local:4403. Retrying.", unreachableText("meshtastic.local:4403"))
        assertEquals("Couldn't connect. Retrying.", unreachableText(null))
    }

    @Test
    fun `a start failure keeps our own checks and hides anything else`() {
        assertEquals(
            "TCP is not available on this target",
            startFailureText(IllegalStateException("TCP is not available on this target")),
        )
        assertEquals(
            "Couldn't connect. Check the node and try again.",
            startFailureText(RuntimeException("java.net.ConnectException: Connection refused")),
        )
        assertEquals("Couldn't connect. Check the node and try again.", startFailureText(IllegalArgumentException()))
    }

    // The hint says Click where a keyboard and pointer are the usual input.
    @Test
    fun `the hint says click with a keyboard and tap without`() {
        assertEquals("Click or press H for controls", controlsHint(true))
        assertEquals("Tap for controls", controlsHint(false))
        assertFalse("Tap" in controlsHint(true))
        assertEquals("Press Select for controls", controlsHint(hasKeyboard = false, isTelevision = true))
        assertEquals("Press Select for controls", controlsHint(hasKeyboard = true, isTelevision = true))
    }

    // Regression: the retry line sat at fixed pixels for as long as the link was down (burn-in).
    @Test
    fun `the status line shows 10 s after a change then 10 s each minute`() {
        assertTrue(statusLineVisible(0))
        assertTrue(statusLineVisible(9_999))
        assertFalse(statusLineVisible(10_000))
        assertFalse(statusLineVisible(59_999))
        assertTrue(statusLineVisible(60_000))
        assertTrue(statusLineVisible(69_999))
        assertFalse(statusLineVisible(70_000))
        assertTrue(statusLineVisible(600_000))
        assertFalse(statusLineVisible(-1))
        val visibleSeconds = (0 until 600).count { statusLineVisible(it * 1_000L) }
        assertEquals(100, visibleSeconds)
    }

    @Test
    fun `the status line moves each period and returns after four`() {
        assertEquals(listOf(0, 1, 2, 3, 0), (0..4).map { statusLineShiftSteps(it * 60_000L + 5_000) })
        assertEquals(statusLineShiftSteps(0), statusLineShiftSteps(59_999))
    }

    // Regression: with the Visual button in every build, the shortcut line still offered G for genre but never V.
    @Test
    fun `the shortcut line offers G and V only while their lists have a choice`() {
        assertEquals(
            "H HUD - F fullscreen - G genre - V visual - M mute - P headphones - Up and Down volume - " +
                "D twice to disconnect - Esc close",
            shortcutLine(genre = true, visual = true),
        )
        assertEquals(
            "H HUD - F fullscreen - V visual - M mute - P headphones - Up and Down volume - D twice to disconnect - " +
                "Esc close",
            shortcutLine(genre = false, visual = true),
        )
        assertFalse("G genre" in shortcutLine(genre = false, visual = false))
        assertFalse("V visual" in shortcutLine(genre = true, visual = false))
    }

    // A kiosk hides Disconnect, so the shortcut line must not offer a key that does nothing.
    @Test
    fun `the shortcut line leaves out D where Disconnect is not offered`() {
        assertEquals(
            "H HUD - F fullscreen - G genre - V visual - M mute - P headphones - Up and Down volume - Esc close",
            shortcutLine(genre = true, visual = true, disconnect = false),
        )
    }
}
