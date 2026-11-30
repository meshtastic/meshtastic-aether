package org.meshtastic.aether.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.aether.theme.AmbientTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class VisualListUiTest {
    private val ambient = TestVisual("ambient")
    private val orbit = TestVisual("orbit")

    @Test
    fun `match genre is chosen until a visual is pinned`() = runComposeUiTest {
        var picked: TestVisual? = ambient
        setContent { AmbientTheme { VisualRows(listOf(ambient, orbit), null, ambient) { picked = it as TestVisual? } } }
        onNodeWithText("Match genre").assertIsSelected()
        onNodeWithText("Follows the genre: Ambient now").assertExists()
        onNodeWithText("Ambient").assertIsNotSelected()
        onNodeWithText("Orbit").performClick()
        assertEquals("orbit", picked?.id)
    }

    @Test
    fun `a pinned visual is marked and match genre unpins it`() = runComposeUiTest {
        var picked: TestVisual? = orbit
        setContent { AmbientTheme { VisualRows(listOf(ambient, orbit), orbit, orbit) { picked = it as TestVisual? } } }
        onNodeWithText("Orbit").assertIsSelected()
        onNodeWithText("Match genre").assertIsNotSelected().performClick()
        assertNull(picked)
    }

    @Test
    fun `the visual button shows only while there is a choice and opens the list`() = runComposeUiTest {
        val alone = Controls(visuals = listOf(ambient))
        val two = Controls(visuals = listOf(ambient, orbit))
        var controls by mutableStateOf(alone)
        setContent { AmbientTheme { VisualButton(controls, tooltips = false) } }
        onNodeWithContentDescription("Visual").assertDoesNotExist()
        controls = two
        onNodeWithContentDescription("Visual").performClick()
        onNodeWithText("Orbit").performClick()
        assertEquals("orbit", two.pinnedVisual?.id)
        assertEquals(false, two.visualListOpen)
    }
}
