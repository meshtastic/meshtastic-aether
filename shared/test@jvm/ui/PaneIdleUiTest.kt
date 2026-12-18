package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.AppRoot
import org.meshtastic.aether.LaunchOptions
import org.meshtastic.aether.PANE_IDLE_MILLIS
import org.meshtastic.aether.PaneActivity
import org.meshtastic.aether.PaneAutoClose
import org.meshtastic.aether.paneActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WAIT = 2_000L

@OptIn(ExperimentalTestApi::class)
class PaneIdleUiTest {
    // An install left on a settings pane goes back to what was under it rather than showing the pane all night. The
    // timer runs on a short wait here: stepping two minutes of frames would outlast the test's own timeout.
    @Test
    fun `settings closes once the panes go untouched and input restarts the wait`() = runComposeUiTest {
        var open by mutableStateOf(true)
        val activity = PaneActivity()
        setContent {
            PaneAutoClose(open, activity, screenReaderActive = false, idleMillis = WAIT) { open = false }
            Box(Modifier.size(100.dp).paneActivity(activity).testTag("pane"))
        }
        mainClock.advanceTimeBy(WAIT - 200)
        assertTrue(open)
        onNodeWithTag("pane").performMouseInput { moveBy(Offset(4f, 0f)) }
        mainClock.advanceTimeBy(WAIT - 200)
        assertTrue(open)
        mainClock.advanceTimeBy(400)
        assertFalse(open)
    }

    // A screen reader moves through the panes without the input the timer counts, so it must not close them under it.
    @Test
    fun `settings stays open while a screen reader is on`() = runComposeUiTest {
        var open by mutableStateOf(true)
        setContent {
            PaneAutoClose(
                open,
                PaneActivity(),
                screenReaderActive = true,
                idleMillis = WAIT,
            ) { open = false }
        }
        mainClock.advanceTimeBy(WAIT * 2)
        assertTrue(open)
    }

    @Test
    fun `the pane wait is two minutes`() = assertEquals(120_000L, PANE_IDLE_MILLIS)

    // The opacity slider sits under Settings > Appearance and is saved as it moves.
    @Test
    fun `the appearance topic shows the saved pane opacity`() = runDesktopComposeUiTest(1280, 800) {
        val settings = Settings(MemoryStore()).apply { paneOpacity = 0.7f }
        setContent { AppRoot(settings, FakePlatform(), LaunchOptions(ask = true)) }
        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("Pane opacity 70%").assertExists()
        onNodeWithText("Appearance").performClick()
        onNodeWithText("Pane opacity: 70%").assertExists()
    }
}
