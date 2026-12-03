package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Whether focus is the keyboard's to show, as a browser's `:focus-visible` decides: a key press makes it so, a pointer
 * press takes it away. Desktop Compose focuses a clicked button, and moves focus to the next screen's first control
 * when the clicked one leaves, so a tooltip shown on any focus stays up under a mouse user.
 */
@Stable
internal class FocusVisibility {
    var keyboard by mutableStateOf(false)
}

/** The app's [FocusVisibility]; without one, as in a host that drives only part of the UI, any focus shows. */
internal val LocalFocusVisibility = staticCompositionLocalOf<FocusVisibility?> { null }

/** Feeds [visibility] from the keys and pointer presses that reach this node or the ones inside it. */
private fun Modifier.tracksFocusVisibility(visibility: FocusVisibility): Modifier = this
    .onPreviewKeyEvent {
        visibility.keyboard = true
        false
    }
    .pointerInput(visibility) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) visibility.keyboard = false
            }
        }
    }

/** A box that keeps a [FocusVisibility] for the [HudTooltip]s inside it; a television's focus is always the remote's. */
@Composable
internal fun FocusVisibilityBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val television = LocalTelevision.current
    val visibility = remember { FocusVisibility().apply { keyboard = television } }
    CompositionLocalProvider(LocalFocusVisibility provides visibility) {
        Box(modifier.tracksFocusVisibility(visibility), content = content)
    }
}
