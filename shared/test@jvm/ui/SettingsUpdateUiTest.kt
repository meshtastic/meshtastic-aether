package org.meshtastic.aether.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.aether.theme.AmbientTheme
import org.meshtastic.aether.update.Asset
import org.meshtastic.aether.update.Change
import org.meshtastic.aether.update.ChangeSection
import org.meshtastic.aether.update.InstallFailure
import org.meshtastic.aether.update.InstallMode
import org.meshtastic.aether.update.InstallState
import org.meshtastic.aether.update.PublishedBuild
import org.meshtastic.aether.update.UpdateState
import org.meshtastic.aether.update.UpdateTrack
import org.meshtastic.aether.update.Updater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val LATEST = PublishedBuild(
    version = "0.1.0-SNAPSHOT-97f44b3",
    code = 50,
    tag = "snapshot",
    assets = mapOf("android" to Asset("aether-android.apk", "0".repeat(64))),
)

private class FakeUpdater(
    installState: InstallState = InstallState.Idle,
    private val mode: InstallMode = InstallMode.INSTALL,
    changes: List<Change> = emptyList(),
) : Updater {
    override val update: StateFlow<UpdateState> = MutableStateFlow(UpdateState.Available(LATEST, changes))
    override val install: StateFlow<InstallState> = MutableStateFlow(installState)
    val installed = mutableListOf<PublishedBuild>()

    override fun modeFor(latest: PublishedBuild) = mode

    override fun follow(track: UpdateTrack) = Unit

    override suspend fun check(): UpdateState = update.value

    override fun install(latest: PublishedBuild) {
        installed += latest
    }

    override fun openPage(latest: PublishedBuild) = Unit
}

@OptIn(ExperimentalTestApi::class)
class SettingsUpdateUiTest {
    private fun androidx.compose.ui.test.ComposeUiTest.settings(
        updater: Updater,
        canBrowse: Boolean,
        onTrack: (UpdateTrack) -> Unit = {},
    ) = setContent {
        AmbientTheme {
            val updates = TrackedUpdates(updater, UpdateTrack.Snapshot, onTrack, canBrowse)
            SettingsTopicPane(SettingsTopic.About, SettingsContent(updates, midi = null), PaneChrome(onBack = {}))
        }
    }

    @Test
    fun `an offered update installs from Settings`() = runComposeUiTest {
        val updater = FakeUpdater()
        settings(updater, canBrowse = false)
        onNodeWithText("Install").performScrollTo().performClick()
        assertEquals(listOf(LATEST), updater.installed)
    }

    @Test
    fun `a TV is not offered the download page after a failed install`() = runComposeUiTest {
        settings(FakeUpdater(InstallState.Failed(InstallFailure.DOWNLOAD)), canBrowse = false)
        onNodeWithText("Try again").performScrollTo()
        onNodeWithText("Open download page").assertDoesNotExist()
    }

    @Test
    fun `elsewhere a failed install offers the download page`() = runComposeUiTest {
        settings(FakeUpdater(InstallState.Failed(InstallFailure.DOWNLOAD)), canBrowse = true)
        onNodeWithText("Open download page").performScrollTo()
    }

    @Test
    fun `a build this platform cannot install offers no button in Settings`() = runComposeUiTest {
        settings(FakeUpdater(mode = InstallMode.OPEN_PAGE), canBrowse = true)
        onNodeWithText("Aether ${LATEST.version} is ready").performScrollTo()
        onNodeWithText("Open download page").assertDoesNotExist()
    }

    @Test
    fun `turning Snapshot builds off in About follows releases`() = runComposeUiTest {
        val picked = mutableListOf<UpdateTrack>()
        settings(FakeUpdater(), canBrowse = true, onTrack = { picked += it })
        onNodeWithText("Snapshot builds").performScrollTo().performClick()
        assertEquals(listOf(UpdateTrack.Release), picked)
    }

    @Test
    fun `the hud marks settings only for an update this platform can install`() = runComposeUiTest {
        setContent {
            if (updateInstallable(FakeUpdater(mode = InstallMode.OPEN_PAGE))) Text("Page")
            if (updateInstallable(FakeUpdater())) Text("Installable")
            if (updateInstallable(null)) Text("None")
        }
        onNodeWithText("Installable").assertExists()
        onNodeWithText("Page").assertDoesNotExist()
        onNodeWithText("None").assertDoesNotExist()
    }

    @Test
    fun `About lists what changed in the offered build above Install`() = runComposeUiTest {
        val changes = listOf(
            Change(50, ChangeSection.FIXED, "The keyboard stays open."),
            Change(49, ChangeSection.ADDED, "A What's new list."),
        )
        settings(FakeUpdater(changes = changes), canBrowse = false)
        onNodeWithText("What's new").performScrollTo()
        val added = onNodeWithText("A What's new list.").fetchSemanticsNode().boundsInRoot.top
        val fixed = onNodeWithText("The keyboard stays open.").fetchSemanticsNode().boundsInRoot.top
        val install = onNodeWithText("Install").fetchSemanticsNode().boundsInRoot.top
        assertTrue(added < fixed, "Added is listed before Fixed")
        assertTrue(fixed < install, "the list sits above Install")
    }

    @Test
    fun `an offered build without notes shows no What's new heading`() = runComposeUiTest {
        settings(FakeUpdater(), canBrowse = false)
        onNodeWithText("Install").performScrollTo()
        onNodeWithText("What's new").assertDoesNotExist()
    }

    @Test
    fun `a long list stops at six lines and says how many more`() = runComposeUiTest {
        val changes = (1..8).map { Change(50L - it, ChangeSection.ADDED, "Change number $it.") }
        settings(FakeUpdater(changes = changes), canBrowse = false)
        onNodeWithText("Change number 6.").performScrollTo()
        onNodeWithText("Change number 7.").assertDoesNotExist()
        onNodeWithText("And 2 more").performScrollTo()
    }
}
