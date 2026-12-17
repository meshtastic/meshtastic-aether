package org.meshtastic.aether.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import org.meshtastic.aether.AppRoot
import org.meshtastic.aether.LaunchOptions
import org.meshtastic.aether.audio.ChannelLayout
import kotlin.test.Test
import kotlin.test.assertEquals

private const val GUTTER = 24

// Shown only in the settings list, under the About row.
private const val ABOUT_SUMMARY = "Version, updates, licenses and links"

@OptIn(ExperimentalTestApi::class)
class SettingsPanesUiTest {
    // On a wide window a topic sits beside the list: a second Back in the topic would only pop the topic, and an empty
    // pane with nothing chosen reads as broken.
    @Test
    fun `a wide window shows a topic beside the list with one Back`() = runDesktopComposeUiTest(1280, 800) {
        setContent { AppRoot(Settings(MemoryStore()), FakePlatform(), LaunchOptions(ask = true)) }
        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("Choose a topic").assertExists()
        onNodeWithText("About").performClick()
        onNodeWithText("Choose a topic").assertDoesNotExist()
        onNodeWithText(ABOUT_SUMMARY).assertExists()
        assertEquals(1, onAllNodesWithContentDescription("Back").fetchSemanticsNodes().size)
        onNodeWithContentDescription("Back").performClick()
        onNodeWithText(ABOUT_SUMMARY).assertDoesNotExist()
        onNodeWithContentDescription("Settings").assertExists()
    }

    // Material 3 gives the list pane 360 dp up to Expanded and 412 dp from Large (1200 dp), with a 24 dp gutter, and
    // the empty detail pane takes the rest of the width. A V1 window size would keep 360 dp on a large window, and an
    // extra pane beside the topic would narrow the detail pane, so both move the placeholder off the centre computed
    // here.
    @Test
    fun `the detail pane fills the width beside a list sized for the window class`() {
        for ((width, list) in listOf(1000 to 360, 1400 to 412, 1800 to 412)) {
            runDesktopComposeUiTest(width, 800) {
                setContent { AppRoot(Settings(MemoryStore()), FakePlatform(), LaunchOptions(ask = true)) }
                onNodeWithContentDescription("Settings").performClick()
                val placeholder = onNodeWithText("Choose a topic").fetchSemanticsNode().boundsInRoot
                val expected = (list + GUTTER + width) / 2f
                assertEquals(expected, placeholder.center.x, 1f, "placeholder centre at $width dp")
            }
        }
    }

    // On a narrow window the topic covers the list and needs its own Back to return to it.
    @Test
    fun `a narrow window shows a topic over the list with its own Back`() = runDesktopComposeUiTest(480, 800) {
        setContent { AppRoot(Settings(MemoryStore()), FakePlatform(), LaunchOptions(ask = true)) }
        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("Choose a topic").assertDoesNotExist()
        onNodeWithText("About").performClick()
        onNodeWithText(ABOUT_SUMMARY).assertDoesNotExist()
        onNodeWithContentDescription("Back").performClick()
        onNodeWithText(ABOUT_SUMMARY).assertExists()
    }
}

@OptIn(ExperimentalTestApi::class)
class KioskConnectUiTest {
    // A kiosk that lands on the connect screen still lets someone pick a connection, but not reach Settings.
    @Test
    fun `a kiosk connect screen has no Settings button`() {
        for (kiosk in listOf(false, true)) {
            runDesktopComposeUiTest(1280, 800) {
                setContent {
                    AppRoot(
                        Settings(MemoryStore()),
                        FakePlatform(),
                        LaunchOptions(ask = true, kiosk = kiosk),
                    )
                }
                waitForIdle()
                val settings = onNodeWithContentDescription("Settings")
                if (kiosk) settings.assertDoesNotExist() else settings.assertExists()
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class SpeakersPaneUiTest {
    // The settings entries outlive the composition that built them, so a choice has to reach the open pane and the
    // list's summary at once, not on the next visit.
    @Test
    fun `choosing speakers shows at once in the pane and the list`() = runDesktopComposeUiTest(1280, 800) {
        val settings = Settings(MemoryStore())
        setContent { AppRoot(settings, FakePlatform(), LaunchOptions(ask = true)) }
        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("Speakers").performClick()
        onNode(speakerChoice("5.1 surround")).performClick()
        onNode(speakerChoice("5.1 surround")).assertIsSelected()
        onNode(speakerChoice("Stereo")).assertIsNotSelected()
        onNode(hasText("Speakers") and hasText("5.1 surround")).assertExists()
        assertEquals(ChannelLayout.Surround51, settings.speakers)
    }
}

private fun speakerChoice(label: String) =
    hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
