package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.theme.AmbientTheme
import org.meshtastic.aether.theme.PaletteChoice
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.aether.update.Asset
import org.meshtastic.aether.update.InstallMode
import org.meshtastic.aether.update.InstallState
import org.meshtastic.aether.update.PublishedBuild
import org.meshtastic.aether.update.UpdateState
import org.meshtastic.aether.update.UpdateTrack
import org.meshtastic.aether.update.Updater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class HudUiTest {
    private val toolbarLabels = listOf(
        "Volume", "Look", "Headphones", "Fullscreen", "Settings", "Disconnect",
    )

    private fun androidx.compose.ui.test.ComposeUiTest.hud(
        controls: Controls,
        palette: PaletteChoice = PaletteChoice.Standard,
        widthDp: Int = 1000,
        heightDp: Int = 700,
        onPalette: (PaletteChoice) -> Unit = {},
        onDisconnect: () -> Unit = {},
        onOpenSettings: () -> Unit = {},
        isTelevision: Boolean = false,
        updater: Updater? = null,
    ) = setContent {
        AmbientTheme {
            Box(Modifier.size(widthDp.dp, heightDp.dp)) {
                StatusOverlay(
                    status = EngineStatus(nodes = 3, key = "D", mode = "Dorian", section = "1 - opening"),
                    controls = controls,
                    host = HudHost(
                        palette,
                        onPalette,
                        onDisconnect,
                        onToggleFullscreen = {},
                        updater = updater,
                        onOpenSettings = onOpenSettings,
                    ),
                    input = HudInput(hasKeyboard = true, isTelevision = isTelevision),
                )
            }
        }
    }

    private fun SemanticsNodeInteraction.minSideDp(density: Float): Float {
        val node = fetchSemanticsNode()
        return minOf(node.size.width, node.size.height) / density
    }

    // Regression: an icon-only button with no description is unnamed to a screen reader, and under 44 dp it is a missed tap.
    @Test
    fun `every toolbar control is named and at least 44 dp at every width class`() {
        for (width in listOf(360, 700, 1000)) {
            runComposeUiTest {
                val controls = Controls().also { it.overlayOpen = true }
                hud(controls, widthDp = width)
                waitForIdle()
                for (label in toolbarLabels) {
                    val node = onNodeWithContentDescription(label)
                    node.assertExists("$label at $width dp")
                    assertTrue(node.minSideDp(density.density) >= 44f - 0.5f, "$label is under 44 dp at $width dp")
                }
            }
        }
    }

    @Test
    fun `the headphones button is a toggle on the controls flag`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        waitForIdle()
        val button = onNodeWithContentDescription("Headphones")
        assertEquals(ToggleableState.Off, button.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        button.performClick()
        waitForIdle()
        assertTrue(controls.headphones)
        assertEquals(ToggleableState.On, onNodeWithContentDescription("Headphones").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
    }

    private fun androidx.compose.ui.test.ComposeUiTest.slider() =
        onNode(hasContentDescription("Volume") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun androidx.compose.ui.test.ComposeUiTest.sliderCount() =
        onAllNodes(hasContentDescription("Volume") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .fetchSemanticsNodes().size

    @Test
    fun `the volume button opens a slider and Up and Down move it in five percent steps`() = runComposeUiTest {
        val controls = Controls(volume = 0.5f).also { it.overlayOpen = true }
        hud(controls, isTelevision = true)
        waitForIdle()
        assertEquals(0, sliderCount())
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        assertTrue(controls.held)
        slider().requestFocus()
        slider().performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(0.55f, controls.volume, 0.001f)
        slider().performKeyInput { pressKey(Key.DirectionDown) }
        slider().performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
        assertEquals(0.45f, controls.volume, 0.001f)
    }

    // On a remote the slider has no click, so Select mutes; moving the slider again unmutes.
    @Test
    fun `select on the slider mutes and keeps the level and moving it unmutes`() = runComposeUiTest {
        val controls = Controls(volume = 0.5f).also { it.overlayOpen = true }
        hud(controls, isTelevision = true)
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        slider().requestFocus()
        slider().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        assertTrue(controls.muted)
        assertEquals(0.5f, controls.volume, 0.001f)
        val state = slider().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("50 percent, muted", state)
        slider().performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertFalse(controls.muted)
    }

    @Test
    fun `a screen reader mutes from the slider with its own action`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        slider().performCustomAccessibilityActionWithLabel("Mute")
        waitForIdle()
        assertTrue(controls.muted)
        slider().performCustomAccessibilityActionWithLabel("Unmute")
        waitForIdle()
        assertFalse(controls.muted)
    }

    @Test
    fun `the volume popout closes on Esc`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        slider().requestFocus()
        slider().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(0, sliderCount())
        assertFalse(controls.popoutOpen)
    }

    @Test
    fun `the volume popout closes after four seconds untouched`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        onNodeWithContentDescription("Volume").performClick()
        waitForIdle()
        assertEquals(1, sliderCount())
        mainClock.advanceTimeBy(POPOUT_IDLE_MILLIS + 500)
        waitForIdle()
        assertEquals(0, sliderCount())
    }

    // Mute folded into the volume control: the toolbar has no second mute button.
    @Test
    fun `there is no separate mute button`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        waitForIdle()
        assertEquals(0, onAllNodes(hasContentDescription("Mute")).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasContentDescription("Drivers")).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodes(hasContentDescription("Update")).fetchSemanticsNodes().size)
    }

    // Regression: three always-visible look buttons took three toolbar slots for one choice; one menu button takes one.
    @Test
    fun `the look button names the current look and its menu marks exactly that one as selected`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls, palette = PaletteChoice.Projector)
        waitForIdle()
        val button = onNodeWithContentDescription("Look")
        assertEquals("Projector", button.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(androidx.compose.ui.semantics.Role.DropdownList, button.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        onNodeWithText("Standard").assertDoesNotExist()
        button.performClick()
        waitForIdle()
        for (choice in PaletteChoice.entries) {
            val node = onNode(hasText(choice.label) and hasClickAction()).fetchSemanticsNode()
            assertEquals(choice == PaletteChoice.Projector, node.config.getOrNull(SemanticsProperties.Selected), choice.name)
        }
    }

    @Test
    fun `choosing a look from the menu reports it and closes the menu`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        var chosen: PaletteChoice? = null
        hud(controls, onPalette = { chosen = it })
        waitForIdle()
        onNodeWithContentDescription("Look").performClick()
        waitForIdle()
        onNode(hasText("OLED night") and hasClickAction()).performClick()
        waitForIdle()
        assertEquals(PaletteChoice.OledNight, chosen)
        onNodeWithText("OLED night").assertDoesNotExist()
    }

    // Regression: an open menu takes focus into its popup, so the HUD's idle timer would close the HUD under it.
    @Test
    fun `the hud is held while the look menu is open and released when it closes`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        waitForIdle()
        assertFalse(controls.menuOpen)
        onNodeWithContentDescription("Look").performClick()
        waitForIdle()
        assertTrue(controls.menuOpen)
        assertTrue(controls.held)
        onNode(hasText("Standard") and hasClickAction()).performClick()
        waitForIdle()
        assertFalse(controls.menuOpen)
    }

    // Regression: the Disconnect button ended the session on one tap.
    @Test
    fun `the disconnect button needs a second press and shows the hint after the first`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        var disconnects = 0
        hud(controls, onDisconnect = { disconnects++ })
        waitForIdle()
        onNodeWithContentDescription("Disconnect").performClick()
        waitForIdle()
        assertEquals(0, disconnects)
        onNodeWithText(DISCONNECT_HINT).assertExists()
        onNodeWithContentDescription("Disconnect").performClick()
        waitForIdle()
        assertEquals(1, disconnects)
    }

    // The hint is a live region, so a screen reader speaks it without a focus move.
    @Test
    fun `the disconnect hint disappears after three seconds`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        waitForIdle()
        onNodeWithContentDescription("Disconnect").performClick()
        waitForIdle()
        assertTrue(controls.disconnect.armed)
        mainClock.advanceTimeBy(DISCONNECT_CONFIRM_MILLIS + 100)
        waitForIdle()
        assertFalse(controls.disconnect.armed)
    }

    // Regression: the HUD must leave no pixels while idle, or a still frame burns in.
    @Test
    fun `a closed hud composes no toolbar`() = runComposeUiTest {
        val controls = Controls()
        hud(controls)
        waitForIdle()
        assertEquals(0, onAllNodes(hasContentDescription("Volume")).fetchSemanticsNodes().size)
        controls.overlayOpen = true
        waitForIdle()
        onNodeWithContentDescription("Volume").assertExists()
        controls.overlayOpen = false
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(0, onAllNodes(hasContentDescription("Volume")).fetchSemanticsNodes().size)
    }

    // Regression: opening the HUD left focus on the scene, so Tab and a screen reader never reached the toolbar.
    @Test
    fun `opening the hud moves focus into the toolbar and marks it held`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls)
        waitForIdle()
        assertTrue(controls.focusWithin)
        assertTrue(controls.held)
        assertEquals(true, onNodeWithContentDescription("Volume").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused))
    }

    @Test
    fun `fullscreen is absent when the host has no switch`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        setContent {
            AmbientTheme {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    StatusOverlay(EngineStatus(), controls, HudHost(PaletteChoice.Standard, {}, {}, null), HudInput(false))
                }
            }
        }
        waitForIdle()
        assertEquals(0, onAllNodes(hasContentDescription("Fullscreen")).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Volume").assertExists()
    }

    @Test
    fun `the volume button reads its percent and a mute`() = runComposeUiTest {
        val controls = Controls(volume = 0.5f).also {
            it.overlayOpen = true
            it.muted = true
        }
        hud(controls)
        waitForIdle()
        val state = onNodeWithContentDescription("Volume").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("50 percent, muted", state)
    }

    @Test
    fun `settings carries a dot while an update is ready to install`() = runComposeUiTest {
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls, updater = ReadyUpdater())
        waitForIdle()
        val state = onNodeWithContentDescription("Settings").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Update available", state)
    }

    // Settings was reachable only from the connect screen, so changing MIDI or updates meant ending the session.
    @Test
    fun `the settings button opens settings without disconnecting`() = runComposeUiTest {
        var opened = 0
        var disconnected = 0
        val controls = Controls().also { it.overlayOpen = true }
        hud(controls, onOpenSettings = { opened++ }, onDisconnect = { disconnected++ })
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        assertEquals(1, opened)
        assertEquals(0, disconnected)
    }
}

private class ReadyUpdater : Updater {
    private val build = PublishedBuild(
        version = "0.2.0",
        code = 99,
        tag = "v0.2.0",
        assets = mapOf("android" to Asset("aether-android.apk", "0".repeat(64))),
    )
    override val update: StateFlow<UpdateState> = MutableStateFlow(UpdateState.Available(build))
    override val install: StateFlow<InstallState> = MutableStateFlow(InstallState.Idle)

    override fun modeFor(latest: PublishedBuild) = InstallMode.INSTALL

    override fun follow(track: UpdateTrack) = Unit

    override suspend fun check(): UpdateState = update.value

    override fun install(latest: PublishedBuild) = Unit

    override fun openPage(latest: PublishedBuild) = Unit
}
