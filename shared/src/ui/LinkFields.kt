@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldLabelScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private val PortFieldWidth = 120.dp

/**
 * The pane for [selected]: the demo's note, the Network or MQTT fields, or the Bluetooth or USB radio list.
 * [onEdit] runs on every edit or pick (it cancels a pending reconnect); [choose] starts the link with the pane it came
 * from.
 */
@Composable
internal fun LinkFields(
    selected: Transport,
    form: ConnectForm,
    sideBySide: Boolean,
    onEdit: () -> Unit,
    choose: (Transport, LinkChoice) -> Unit,
) {
    val link = currentLink(selected, form)
    val submit = { link?.let { choose(selected, it) } ?: Unit }
    when (selected) {
        Transport.Demo -> Text(
            "Plays a scripted mesh. No node needed.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Transport.Network -> NetworkFields(form, sideBySide, onEdit, submit)

        Transport.Bluetooth -> BluetoothSection(
            { choose(Transport.Bluetooth, LinkChoice.Ble(it)) },
            onInteract = onEdit
        )

        Transport.Serial -> SerialSection(
            { choose(Transport.Serial, LinkChoice.Serial(it.path, it.label)) },
            onInteract = onEdit,
        )

        Transport.Mqtt -> MqttFields(form, sideBySide, onEdit, submit)
    }
}

/**
 * The address, a host or a `ws://` or `wss://` URL, and the port beside it when there is room and the address is a
 * host. A browser takes only the URL, so it never shows the port. Go on the last field submits.
 */
@Composable
private fun NetworkFields(form: ConnectForm, sideBySide: Boolean, onEdit: () -> Unit, submit: () -> Unit) {
    val entry = networkEntry(form.host, form.port, form.tcp)
    val message = (entry as? NetworkEntry.Invalid)?.message
    val showPort = form.tcp && !isWebSocketAddress(form.host)
    val hostError = message?.takeIf { it != PORT_ERROR }
    val portError = message?.takeIf { it == PORT_ERROR }
    val hostField: @Composable (Modifier) -> Unit = { m ->
        val edit = rememberRemoteEdit()
        OutlinedTextField(
            form.host,
            {
                onEdit()
                form.host = it
            },
            m.errorSemantics(hostError).then(edit.modifier),
            readOnly = edit.readOnly,
            label = { Text("Address") },
            placeholder = { Text(if (form.tcp) "meshtastic.local or ws://…" else "wss://meshtastic.local/api/v1/ws") },
            singleLine = true,
            isError = hostError != null,
            supportingText = hostError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = if (showPort) ImeAction.Next else ImeAction.Go,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
    }
    val portField: @Composable (Modifier) -> Unit = { m ->
        val edit = rememberRemoteEdit()
        OutlinedTextField(
            form.port,
            {
                onEdit()
                form.port = it.filter(Char::isDigit)
            },
            m.errorSemantics(portError).then(edit.modifier),
            readOnly = edit.readOnly,
            label = { Text("Port") },
            singleLine = true,
            isError = portError != null,
            supportingText = portError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
    }
    when {
        !showPort -> hostField(Modifier.fillMaxWidth())
        sideBySide -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            hostField(Modifier.weight(1f))
            portField(Modifier.width(PortFieldWidth))
        }
        else -> {
            hostField(Modifier.fillMaxWidth())
            portField(Modifier.fillMaxWidth())
        }
    }
}

/**
 * The broker, root topic and an optional channel key (PSK) on one row when there is room, and the login on the next.
 * The public broker comes prefilled and its shared login is the firmware's default, so the login row shows only for
 * another broker. Go on the last field submits.
 */
@Composable
private fun MqttFields(form: ConnectForm, sideBySide: Boolean, onEdit: () -> Unit, submit: () -> Unit) {
    val entry = form.mqtt
    fun update(change: MqttEntry) {
        onEdit()
        form.mqtt = change
    }
    val login = !entry.publicBroker
    val brokerHint = if (entry.browser) "wss://broker.example/mqtt" else "host or tls://host"
    FieldRow(
        sideBySide,
        { m ->
            TextEntry(
                Field("Broker", FieldKind.Address, brokerHint),
                entry.broker,
                { update(entry.copy(broker = it)) },
                entry.brokerError,
                m,
            )
        },
        { m ->
            TextEntry(Field("Root topic"), entry.rootTopic, { update(entry.copy(rootTopic = it)) }, entry.rootError, m)
        },
        { m ->
            TextEntry(
                Field("PSK", FieldKind.Secret, "Optional", submit.takeUnless { login }),
                entry.psk,
                { update(entry.copy(psk = it)) },
                entry.pskError,
                m,
            )
        },
    )
    if (login) {
        FieldRow(
            sideBySide,
            { m -> TextEntry(Field("Username"), entry.username, { update(entry.copy(username = it)) }, null, m) },
            { m ->
                TextEntry(
                    Field("Password", FieldKind.Secret, submit = submit),
                    entry.password,
                    { update(entry.copy(password = it)) },
                    null,
                    m,
                )
            },
        )
    }
}

/** [fields] in one row of equal widths when [sideBySide], else one above the other. */
@Composable
private fun FieldRow(sideBySide: Boolean, vararg fields: @Composable (Modifier) -> Unit) {
    if (sideBySide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            fields.forEach { it(Modifier.weight(1f)) }
        }
    } else {
        fields.forEach { it(Modifier.fillMaxWidth()) }
    }
}

/** What a field takes: free text, an address (no autocorrect, a URL keyboard), or a secret shown as dots. */
private enum class FieldKind { Text, Address, Secret }

/** A field's [label], [kind] and [placeholder] (shown inside while empty); a [submit] makes Go its IME action. */
private class Field(
    val label: String,
    val kind: FieldKind = FieldKind.Text,
    val placeholder: String? = null,
    val submit: (() -> Unit)? = null,
)

/** One single-line field of the MQTT pane, with its [error] below it. */
@Composable
private fun TextEntry(field: Field, value: String, onValue: (String) -> Unit, error: String?, modifier: Modifier) {
    val label: @Composable TextFieldLabelScope.() -> Unit = { Text(field.label) }
    val placeholder: (@Composable () -> Unit)? = field.placeholder?.let { { Text(it) } }
    val supporting: (@Composable () -> Unit)? = error?.let { { Text(it) } }
    val keyboard = KeyboardOptions(
        keyboardType = when (field.kind) {
            FieldKind.Text -> KeyboardType.Text
            FieldKind.Address -> KeyboardType.Uri
            FieldKind.Secret -> KeyboardType.Password
        },
        imeAction = if (field.submit != null) ImeAction.Go else ImeAction.Next,
        autoCorrectEnabled = false,
    )
    if (field.kind == FieldKind.Secret) {
        val state = rememberTextFieldState(value)
        val latest by rememberUpdatedState(value to onValue)
        // The caller owns the value: edits flow out through onValue, and a value changed from outside flows in.
        LaunchedEffect(value) {
            if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        }
        LaunchedEffect(state) {
            snapshotFlow { state.text.toString() }.collect { text -> if (text != latest.first) latest.second(text) }
        }
        OutlinedSecureTextField(
            state,
            modifier.errorSemantics(error),
            label = label,
            placeholder = placeholder,
            supportingText = supporting,
            isError = error != null,
            textObfuscationMode = TextObfuscationMode.Hidden,
            // This field takes no readOnly, but unlike the others it honors showKeyboardOnFocus.
            keyboardOptions = if (LocalTelevision.current) keyboard.copy(showKeyboardOnFocus = false) else keyboard,
            onKeyboardAction = { performDefaultAction ->
                field.submit?.invoke() ?: performDefaultAction()
            },
        )
    } else {
        val edit = rememberRemoteEdit()
        OutlinedTextField(
            value,
            onValue,
            modifier.errorSemantics(error).then(edit.modifier),
            readOnly = edit.readOnly,
            label = { Text(field.label) },
            placeholder = placeholder,
            singleLine = true,
            isError = error != null,
            supportingText = supporting,
            keyboardOptions = keyboard,
            keyboardActions = KeyboardActions(onGo = { field.submit?.invoke() }),
        )
    }
}

/** Names a field's own error to a screen reader; Material only marks a field in error with a generic message. */
private fun Modifier.errorSemantics(message: String?): Modifier =
    if (message == null) this else semantics { error(message) }

/** Connect over the pane's link, enabled once the fields describe one. */
@Composable
internal fun PrimaryButton(
    selected: Transport,
    link: LinkChoice?,
    modifier: Modifier = Modifier,
    onConnect: (LinkChoice) -> Unit,
) {
    Button(
        { link?.let(onConnect) },
        ButtonDefaults.shapes(),
        modifier.fillMaxWidth().heightIn(min = MinTouch),
        enabled = link != null,
    ) {
        Text(
            when (selected) {
                Transport.Demo -> "Start"
                else -> "Connect"
            },
        )
    }
}
