package org.meshtastic.aether

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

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
