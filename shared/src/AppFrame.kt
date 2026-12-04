package org.meshtastic.aether

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.meshtastic.aether.theme.LocalSceneLight
import org.meshtastic.aether.ui.FocusVisibilityBox
import org.meshtastic.aether.ui.LocalScreenReader
import org.meshtastic.aether.ui.LocalTelevision
import org.meshtastic.aether.visual.AmbientScene

/**
 * Settings closes after this long untouched, so an install left on a pane goes back to the scene. Longer than the HUD's
 * idle time, which is too short to tune by; and it runs while a control has focus, which on a TV always has one.
 */
internal const val PANE_IDLE_MILLIS = 120_000L

/** Counts the viewer's input over the panes; the idle timer starts again at each. */
@Stable
internal class PaneActivity {
    var inputs by mutableIntStateOf(0)
        private set

    fun touch() {
        inputs++
    }
}

/** Counts every pointer event and key under this node into [activity], leaving each for the panes to handle. */
internal fun Modifier.paneActivity(activity: PaneActivity): Modifier = this
    .pointerInput(activity) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                activity.touch()
            }
        }
    }
    .onPreviewKeyEvent {
        activity.touch()
        false
    }

/**
 * While [open], calls [close] once [activity] has seen no input for [idleMillis]. Never while a screen reader is on,
 * which moves through the panes without the pointer or keys this counts.
 */
@Composable
internal fun PaneAutoClose(
    open: Boolean,
    activity: PaneActivity,
    screenReaderActive: Boolean,
    idleMillis: Long = PANE_IDLE_MILLIS,
    close: () -> Unit,
) {
    val screenReader by rememberUpdatedState(screenReaderActive)
    val onClose by rememberUpdatedState(close)
    LaunchedEffect(open, activity) {
        if (!open) return@LaunchedEffect
        snapshotFlow { activity.inputs }.collectLatest {
            delay(idleMillis)
            if (!screenReader) onClose()
        }
    }
}

/**
 * The window's field with the [running] session's scene under [screens], counting input over them so Settings closes
 * after [PANE_IDLE_MILLIS] untouched (never while a screen reader is on). [television] is what [LocalTelevision] says,
 * and [screenReaderActive] what [LocalScreenReader] does.
 */
@Composable
internal fun AppFrame(
    running: RunningSession?,
    backStack: MutableList<Screen>,
    screenReaderActive: Boolean,
    television: Boolean,
    screens: @Composable () -> Unit,
) {
    val activity = remember { PaneActivity() }
    PaneAutoClose(backStack.any(Screen::isSettings), activity, screenReaderActive, close = backStack::closeSettings)
    val field = Color(LocalSceneLight.current.backgroundBottom)
    CompositionLocalProvider(LocalTelevision provides television, LocalScreenReader provides screenReaderActive) {
        FocusVisibilityBox(Modifier.fillMaxSize().background(field).paneActivity(activity)) {
            SceneUnder(running, backStack)
            screens()
        }
    }
}

/**
 * The [running] session's scene, drawn once beneath every screen while the stack is over that session: the scene's own
 * screen draws only its controls over it, and Settings shows it through its panes.
 */
@Composable
private fun SceneUnder(running: RunningSession?, backStack: List<Screen>) {
    val shown = running?.takeIf { backStack.firstOrNull() == Screen.Playing(it.session) } ?: return
    key(shown.engine) { AmbientScene(shown.engine, Modifier.fillMaxSize()) }
}
