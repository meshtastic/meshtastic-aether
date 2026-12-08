package org.meshtastic.aether.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteEditUiTest {
    // A field that takes typing on focus opens the TV keypad as the D-pad passes over it,
    // and the keypad keeps the D-pad.
    @Test
    fun `on a television a field takes typing only after Select and until focus leaves`() = runComposeUiTest {
        fieldBesideAnother(television = true)
        val field = onNodeWithTag(FIELD)
        field.requestFocus()
        field.assert(editable(false))
        field.performKeyInput { pressKey(Key.DirectionCenter) }
        field.assert(editable(true))
        onNodeWithTag(OTHER).requestFocus()
        field.assert(editable(false))
    }

    // The secret field takes no readOnly: its keypad must stay shut as focus passes and open on Select.
    @Test
    fun `on a television a secret field asks for its keypad only after Select and until focus leaves`() =
        runComposeUiTest {
            var options = KeyboardOptions.Default
            setContent {
                CompositionLocalProvider(LocalTelevision provides true) {
                    Column {
                        val keypad = rememberRemoteKeypad(KeyboardOptions.Default)
                        options = keypad.options
                        OutlinedSecureTextField(
                            rememberTextFieldState(),
                            Modifier.testTag(FIELD).then(keypad.modifier),
                            keyboardOptions = keypad.options,
                        )
                        Box(Modifier.size(10.dp).testTag(OTHER).focusable())
                    }
                }
            }
            val field = onNodeWithTag(FIELD)
            field.requestFocus()
            waitForIdle()
            assertEquals(false, options.showKeyboardOnFocus)
            field.performKeyInput { pressKey(Key.DirectionCenter) }
            waitForIdle()
            assertEquals(true, options.showKeyboardOnFocus)
            onNodeWithTag(OTHER).requestFocus()
            waitForIdle()
            assertEquals(false, options.showKeyboardOnFocus)
        }

    // A screen reader activates a field with a click, never Select,
    // so a field waiting for Select could never be typed in.
    @Test
    fun `under a screen reader a television field takes typing at once`() = runComposeUiTest {
        fieldBesideAnother(television = true, screenReader = true)
        val field = onNodeWithTag(FIELD)
        field.requestFocus()
        field.assert(editable(true))
    }

    @Test
    fun `elsewhere a focused field takes typing at once`() = runComposeUiTest {
        fieldBesideAnother(television = false)
        val field = onNodeWithTag(FIELD)
        field.requestFocus()
        field.assert(editable(true))
    }

    private fun ComposeUiTest.fieldBesideAnother(television: Boolean, screenReader: Boolean = false) {
        setContent {
            CompositionLocalProvider(LocalTelevision provides television, LocalScreenReader provides screenReader) {
                Column {
                    val edit = rememberRemoteEdit()
                    var text by remember { mutableStateOf("") }
                    OutlinedTextField(
                        text,
                        { text = it },
                        Modifier.testTag(FIELD).then(edit.modifier),
                        readOnly = edit.readOnly,
                    )
                    Box(Modifier.size(10.dp).testTag(OTHER).focusable())
                }
            }
        }
        waitForIdle()
    }

    private fun editable(value: Boolean) = SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, value)

    private companion object {
        const val FIELD = "field"
        const val OTHER = "other"
    }
}
