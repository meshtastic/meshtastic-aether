package org.meshtastic.aether.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.theme.AmbientTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DebugPanelUiTest {
    // Regression: the Drivers rows were bodyMedium and bodySmall, under the 16 sp floor.
    @Test
    fun `every debug panel text is at least 16 sp`() = runComposeUiTest {
        val status = EngineStatus(section = "1 - opening")
        setContent { AmbientTheme { SettingsTopicPane(SettingsTopic.Debug, content { status }, PaneChrome({})) } }
        waitForIdle()
        val rows = ParamValues.NEUTRAL.describe()
        assertTrue(rows.isNotEmpty())
        val texts = listOf("Section: 1 - opening") + rows.flatMap { listOf(it.name, paramDriverText(it)) }
        for (text in texts) {
            val node = onAllNodes(hasText(text)).fetchSemanticsNodes().firstOrNull()
            assertNotNull(node, text)
            val results = ArrayList<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val size = results.single().layoutInput.style.fontSize
            assertTrue(size.value >= 16f, "$text is ${size.value} sp")
        }
    }

    @Test
    fun `the debug panel follows the running status`() = runComposeUiTest {
        var status by mutableStateOf(EngineStatus(section = "1 - opening"))
        setContent { AmbientTheme { SettingsTopicPane(SettingsTopic.Debug, content { status }, PaneChrome({})) } }
        onNodeWithText("Section: 1 - opening").assertExists()
        status = EngineStatus(section = "2 - rising")
        waitForIdle()
        onNodeWithText("Section: 2 - rising").assertExists()
    }

    // Drivers moved from the HUD into Settings: the topic is there while a session plays and gone otherwise.
    @Test
    fun `settings lists the debug panel only while a session plays`() = runComposeUiTest {
        var playing by mutableStateOf(true)
        setContent {
            AmbientTheme {
                val content = if (playing) content { EngineStatus() } else SettingsContent(updates = null, midi = null)
                SettingsList(content, selected = null, onTopic = {}, chrome = PaneChrome({}))
            }
        }
        onNodeWithText("Debug Panel").assertExists()
        playing = false
        waitForIdle()
        onNodeWithText("Debug Panel").assertDoesNotExist()
        assertEquals(listOf(SettingsTopic.About), SettingsContent(updates = null, midi = null).topics)
    }

    private fun content(status: () -> EngineStatus) = SettingsContent(updates = null, midi = null, debug = status)
}
