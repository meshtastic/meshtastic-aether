package org.meshtastic.aether.debug

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.ui.EngineStatus
import org.meshtastic.aether.update.Channel
import org.meshtastic.aether.update.PublishedBuild
import org.meshtastic.aether.update.UpdateState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsTest {
    // Regression: a release carrying debug logging and adb hooks would be slower and expose state to anyone with adb.
    @Test
    fun `only a release goes without diagnostics`() {
        assertFalse(Diagnostics.enabledFor(Channel.RELEASE))
        assertTrue(Diagnostics.enabledFor(Channel.SNAPSHOT))
        assertTrue(Diagnostics.enabledFor(Channel.DEV))
    }

    @Test
    fun `a report names the build the update and the session with every parameter`() {
        val status = EngineStatus(
            link = ConnectionState.Connected,
            nodes = 12,
            key = "D",
            mode = "Dorian",
            section = "2 - gathering",
        )
        val update = UpdateState.Available(PublishedBuild("0.2.0-SNAPSHOT-abc1234", 60, "snapshot", emptyMap()))
        val text = report(update, status, "Tcp", paused = false)
        assertTrue("update available 0.2.0-SNAPSHOT-abc1234 (60)" in text)
        assertTrue("session Tcp paused=false link=Connected nodes=12" in text)
        assertTrue("music D Dorian section=2 - gathering" in text)
        assertEquals(status.params.describe().size, text.lines().count { it.startsWith("param ") })
    }

    @Test
    fun `a report without a session or updater says so`() {
        val text = report(null, null, null, null)
        assertTrue("update none in this build" in text)
        assertTrue(text.endsWith("session none"))
    }

    // Regression: an unbounded copy of the log grows for as long as a TV plays, and a share over 1 MB fails outright.
    @Test
    fun `recent lines keep the newest within both bounds`() {
        val lines = RecentLines(maxLines = 3, maxChars = 100)
        (1..5).forEach { lines.add("line $it") }
        assertEquals("line 3\nline 4\nline 5", lines.text())
        val small = RecentLines(maxLines = 10, maxChars = 12)
        small.add("aaaaa")
        small.add("bbbbb")
        small.add("ccccc")
        assertEquals("bbbbb\nccccc", small.text())
        small.add("x".repeat(50))
        assertEquals("x".repeat(50), small.text())
    }
}
