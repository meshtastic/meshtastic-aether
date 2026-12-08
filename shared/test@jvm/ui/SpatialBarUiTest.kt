package org.meshtastic.aether.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SpatialBarUiTest {
    // Regression: the AR view had its own SeekBar and no volume, so it drifted from the flat HUD.
    @Test
    fun `the spatial bar carries the HUD controls and a way back`() = runComposeUiTest {
        var exits = 0
        setContent { SpatialBar(Controls(), ViewLight(0.5f, apply = {}), onExit = { exits++ }) }
        for (label in listOf("Volume", "Brightness", "Headphones", "Leave spatial view")) {
            onNodeWithContentDescription(label).assertExists(label)
        }
        onNodeWithContentDescription("Leave spatial view").performClick()
        waitForIdle()
        assertEquals(1, exits)
    }

    @Test
    fun `the brightness slider sets the view light in five percent steps`() = runComposeUiTest {
        var shown = -1f
        val light = ViewLight(0.5f, apply = { shown = it })
        val controls = Controls()
        setContent { SpatialBar(controls, light, onExit = {}) }
        onNodeWithContentDescription("Brightness").performClick()
        waitForIdle()
        assertTrue(controls.popoutOpen)
        val slider =
            onNode(hasContentDescription("Brightness") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        slider.requestFocus()
        slider.performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(0.55f, light.level, 0.001f)
        assertEquals(0.55f, shown, 0.001f)
    }

    // The bar shares the session's controls, so a change in the view is the same change the flat HUD shows.
    @Test
    fun `the volume on the spatial bar is the session volume`() = runComposeUiTest {
        val controls = Controls(volume = 0.5f)
        setContent { SpatialBar(controls, ViewLight(0.5f, apply = {}), onExit = {}) }
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        val slider =
            onNode(hasContentDescription("Volume") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        slider.requestFocus()
        slider.performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        assertEquals(0.45f, controls.volume, 0.001f)
    }
}
