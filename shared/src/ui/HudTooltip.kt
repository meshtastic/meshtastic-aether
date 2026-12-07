package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A plain tooltip over [content] when [enabled]: shown while a mouse hovers it, and while it has focus only when
 * [LocalFocusVisibility] says the keyboard put it there. Material's own focus trigger shows the tooltip on any focus
 * and keeps it up until a hover ends.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HudTooltip(label: String, enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    // A remote's focus rests on an icon while the viewer reads, so on a TV the label stays until focus moves on.
    val state = rememberTooltipState(isPersistent = LocalTelevision.current)
    val scope = rememberCoroutineScope()
    val visibility = LocalFocusVisibility.current
    val showing = remember(state, scope) { TooltipShowing(state, scope) }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label, style = MaterialTheme.typography.bodyLarge) } },
        state = state,
        enableUserInput = false,
    ) {
        Box(
            Modifier
                .onFocusChanged {
                    when {
                        it.hasFocus && (visibility == null || visibility.keyboard) -> showing.show()
                        !it.hasFocus -> showing.hide()
                    }
                }
                .pointerInput(state) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.firstOrNull()?.type != PointerType.Mouse) continue
                            when (event.type) {
                                PointerEventType.Enter -> showing.show()
                                PointerEventType.Exit -> showing.hide()
                            }
                        }
                    }
                },
        ) { content() }
    }
}

/** Shows [state]'s tooltip until [hide], the latest of hover and focus winning, as Material's own trigger did. */
@OptIn(ExperimentalMaterial3Api::class)
private class TooltipShowing(private val state: TooltipState, private val scope: CoroutineScope) {
    private var job: Job? = null

    fun show() {
        job?.cancel()
        job = scope.launch { state.show() }
    }

    fun hide() {
        job?.cancel()
        job = null
        state.dismiss()
    }
}
