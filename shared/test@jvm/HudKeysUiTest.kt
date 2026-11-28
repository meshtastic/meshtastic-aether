package org.meshtastic.aether

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.theme.AmbientTheme
import org.meshtastic.aether.ui.BrightnessState
import org.meshtastic.aether.ui.Controls
import org.meshtastic.aether.ui.EngineStatus
import org.meshtastic.aether.ui.HudHost
import org.meshtastic.aether.ui.HudInput
import org.meshtastic.aether.ui.KeyAction
import org.meshtastic.aether.ui.MemoryStore
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.StatusOverlay
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class HudKeysUiTest {
    // Up and Down from a toolbar button with nothing above it still change the volume, as they do from the scene.
    @Test
    fun `Up from a toolbar button with nothing above raises the volume`() = runComposeUiTest {
        val controls = Controls().also {
            it.overlayOpen = true
            it.volume = 0.5f
        }
        setContent {
            val input = remember { SceneInput() }
            val perform = rememberUpdatedState<(KeyAction) -> Boolean> { action ->
                controls.apply(action, fullscreen = false, canFullscreen = false).consumed
            }
            AmbientTheme {
                val focus = LocalFocusManager.current
                Box(Modifier.size(1000.dp, 700.dp).focusable().sceneKeys(controls, input, perform, focus)) {
                    StatusOverlay(
                        status = EngineStatus(),
                        controls = controls,
                        host = HudHost(BrightnessState(0.65f, Settings(MemoryStore())), {}, onToggleFullscreen = {}),
                        input = HudInput(hasKeyboard = true, isTelevision = true),
                    )
                }
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Headphones").requestFocus()
        onNodeWithContentDescription("Headphones").performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(0.55f, controls.volume, 0.001f)
        onNodeWithContentDescription("Headphones").assertIsFocused()
    }
}
