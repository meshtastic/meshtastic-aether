package org.meshtastic.aether.ui

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** Whether the app runs on a television, where a remote's D-pad moves focus and nothing is touched. */
internal val LocalTelevision = staticCompositionLocalOf { false }

/** Whether a screen reader is on: it moves its own focus and activates a control with a click, not a key. */
internal val LocalScreenReader = compositionLocalOf { false }

/** Whether a text field takes typing now, and the [modifier] that decides it; see [rememberRemoteEdit]. */
internal class RemoteEdit(val readOnly: Boolean, val modifier: Modifier)

/**
 * On a television a text field stays read-only until Select, and again once focus leaves it: a field that opens the
 * keypad as focus passes over it hands the D-pad to the keypad. Elsewhere, and under a screen reader, whose click
 * never sends Select, the field is always editable.
 */
@Composable
internal fun rememberRemoteEdit(): RemoteEdit {
    if (!LocalTelevision.current || LocalScreenReader.current) return RemoteEdit(readOnly = false, modifier = Modifier)
    var editing by remember { mutableStateOf(false) }
    val modifier = Modifier
        .onFocusChanged { if (!it.isFocused) editing = false }
        .onPreviewKeyEvent {
            if (editing || !it.key.isSelect()) return@onPreviewKeyEvent false
            if (it.type == KeyEventType.KeyUp) editing = true
            true
        }
    return RemoteEdit(readOnly = !editing, modifier = modifier)
}

/** A state-based field's [KeyboardOptions] and the [modifier] that opens its keypad; see [rememberRemoteKeypad]. */
internal class RemoteKeypad(val options: KeyboardOptions, val modifier: Modifier)

/**
 * [rememberRemoteEdit] for a state-based field, which takes no readOnly: on a television its keypad stays closed as
 * focus passes, and Select turns on [KeyboardOptions.showKeyboardOnFocus], which the focused field applies at once.
 */
@Composable
internal fun rememberRemoteKeypad(options: KeyboardOptions): RemoteKeypad {
    if (!LocalTelevision.current || LocalScreenReader.current) return RemoteKeypad(options, Modifier)
    var editing by remember { mutableStateOf(false) }
    val modifier = Modifier
        .onFocusChanged { if (!it.isFocused) editing = false }
        .onPreviewKeyEvent {
            if (editing || !it.key.isSelect()) return@onPreviewKeyEvent false
            if (it.type == KeyEventType.KeyUp) editing = true
            true
        }
    return RemoteKeypad(options.copy(showKeyboardOnFocus = editing), modifier)
}

private fun Key.isSelect(): Boolean = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter
