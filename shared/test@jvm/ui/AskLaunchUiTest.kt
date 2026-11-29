package org.meshtastic.aether.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.aether.AppRoot
import org.meshtastic.aether.LaunchOptions
import org.meshtastic.aether.Platform
import kotlin.test.Test

internal class FakePlatform : Platform {
    override val name = "test"
    override val supportsTcp = true
    override val lookaheadMillis = 250
    override val needsTapToStart = false
    override val hasKeyboard = true
    override val autoConnects = true
    override val hasSystemBack = false

    override fun resumeAudio() = Unit
}

@OptIn(ExperimentalTestApi::class)
class AskLaunchUiTest {
    private fun settingsWithSavedLink(link: LinkChoice = LinkChoice.Tcp("node.local", 4403)) =
        Settings(MemoryStore()).also { it.link = link }

    // Regression: a saved link reconnected with no way to ask for the connect screen.
    @Test
    fun `ask shows the connect screen though a link is saved`() = runComposeUiTest {
        setContent { AppRoot(settingsWithSavedLink(), FakePlatform(), LaunchOptions(ask = true)) }
        onNodeWithText("Connect over Network").assertExists()
    }

}
