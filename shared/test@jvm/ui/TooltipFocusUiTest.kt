package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import org.meshtastic.aether.AppRoot
import org.meshtastic.aether.LaunchOptions
import org.meshtastic.aether.theme.AmbientTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TooltipFocusUiTest {
    private fun ComposeUiTest.tooltips(label: String) =
        onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.focused(description: String) =
        onNodeWithContentDescription(description).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused)

    private fun ComposeUiTest.hud(controls: Controls) = setContent {
        AmbientTheme {
            FocusVisibilityBox(Modifier.fillMaxSize()) {
                StatusOverlay(
                    EngineStatus(),
                    controls,
                    HudHost(BrightnessState(0.65f, Settings(MemoryStore())), {}, onToggleFullscreen = {}),
                    HudInput(hasKeyboard = true),
                )
            }
        }
    }

    // Regression: a click on the scene focused Volume, so its tooltip stayed up and the HUD never hid on its own.
    @Test
    fun `a click on the scene opens the hud with no control focused`() = runDesktopComposeUiTest(1000, 700) {
        val controls = Controls().also { it.togglePointer() }
        hud(controls)
        waitForIdle()
        assertEquals(false, focused("Volume"))
        assertFalse(controls.focusWithin)
        assertEquals(0, tooltips("Volume"))
    }

    // H and Select still put focus on Volume so the arrows and the D-pad start in the toolbar.
    @Test
    fun `a key after a click opens the hud with focus on volume`() {
        val controls = Controls()
        controls.togglePointer()
        controls.togglePointer()
        controls.apply(KeyAction.ToggleOverlay, fullscreen = false, canFullscreen = false)
        assertEquals(true, controls.overlayOpen)
        assertEquals(true, controls.focusOnOpen)
    }

    // The tooltip follows the mouse itself now, so a hover still names a button and leaving still hides it, though
    // the click left focus on the button.
    @Test
    fun `a clicked toolbar button names itself on hover and drops the name when the mouse leaves`() = runDesktopComposeUiTest(
        1000,
        700
    ) {
        val controls = Controls().also { it.togglePointer() }
        hud(controls)
        waitForIdle()
        onNodeWithContentDescription("Headphones").performMouseInput { click() }
        waitForIdle()
        assertEquals(true, focused("Headphones"))
        assertEquals(1, tooltips("Headphones"))
        onNodeWithContentDescription("Volume").performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(0, tooltips("Headphones"))
    }

    // Regression: opening Settings with the mouse moved focus to Back, whose tooltip stayed up until hovered.
    @Test
    fun `settings opened with the mouse shows no Back tooltip until the keyboard moves focus`() =
        runDesktopComposeUiTest(1000, 800) {
            setContent { AppRoot(Settings(MemoryStore()), FakePlatform(), LaunchOptions(ask = true)) }
            waitForIdle()
            onNodeWithContentDescription("Settings").performMouseInput {
                click()
                moveTo(Offset(-1000f, -1000f))
            }
            waitForIdle()
            assertEquals(0, tooltips("Back"))
            // Tab off Back and Shift+Tab onto it again: keyboard focus still names it.
            onRoot().performKeyInput { pressKey(Key.Tab) }
            onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
            waitForIdle()
            assertEquals(true, focused("Back"))
            assertEquals(1, tooltips("Back"))
        }

    // Regression: a popout the mouse opened put focus back on its button when it closed, which held the HUD open.
    @Test
    fun `a popout opened with the mouse leaves focus off the hud when it closes`() = runDesktopComposeUiTest(
        1000,
        700
    ) {
        val controls = Controls().also { it.togglePointer() }
        hud(controls)
        waitForIdle()
        onNodeWithContentDescription("Volume").performMouseInput { click() }
        waitForIdle()
        assertTrue(controls.popoutOpen)
        mainClock.advanceTimeBy(POPOUT_IDLE_MILLIS + 500)
        waitForIdle()
        assertFalse(controls.popoutOpen)
        assertEquals(false, focused("Volume"))
        assertFalse(controls.focusWithin)
    }
}
