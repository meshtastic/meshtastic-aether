package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.light.LightOutput
import org.meshtastic.aether.light.LightState
import org.meshtastic.aether.light.LightTarget

private const val LIGHT_STATE_POLL_MILLIS = 1_000L

internal const val LIGHT_ADDRESS_ERROR = "Expected a host or host:port, for example wled.local or 192.168.1.50."
internal val LIGHT_LEDS_ERROR = "Expected a count from ${LightChoice.MIN_LEDS} to ${LightChoice.MAX_LEDS}."

/** The lights after the address field reads [text]: blank turns them off; null for an address it can't read. */
internal fun withAddress(choice: LightChoice, text: String): LightChoice? = when {
    text.isBlank() -> choice.copy(target = null)
    else -> LightTarget.parse(text)?.let { choice.copy(target = it.toString()) }
}

/** The lights after the address and LED count fields read [address] and [leds]; each unreadable one changes nothing. */
internal fun committedLights(choice: LightChoice, address: String, leds: String): LightChoice {
    val withHost = withAddress(choice, address) ?: choice
    return withLeds(withHost, leds) ?: withHost
}

/** The running lights' address and how sending to it is going, for the line under the address field. */
internal fun lightStateNote(name: String, state: LightState): String = when (state) {
    LightState.Sending -> "Sending to $name."
    LightState.NotFound -> "Can't find $name. Check the name, or use its IP address."
    LightState.CantSend -> "Can't send to $name. It tries again in a few seconds."
}

/** The lights after the LED count field reads [text]; null when it is not a count the strip can have. */
internal fun withLeds(choice: LightChoice, text: String): LightChoice? {
    val leds = text.trim().toIntOrNull()?.takeIf { it in LightChoice.MIN_LEDS..LightChoice.MAX_LEDS }
    return leds?.let { choice.copy(leds = it) }
}

/** The `--wled` controller and `--wled-leds` count, each null when absent, or the error a bad value is. */
internal class LightFlags(val target: LightTarget?, val leds: Int?, val error: String?)

/** Reads the values after `--wled` and `--wled-leds`, each null when its flag is absent. */
internal fun lightFlags(targetValue: String?, ledsValue: String?): LightFlags {
    val target = targetValue?.let(LightTarget::parse)
    val leds = ledsValue?.trim()?.toIntOrNull()?.takeIf { it in LightChoice.MIN_LEDS..LightChoice.MAX_LEDS }
    val error = when {
        targetValue != null && target == null ->
            "Cannot use --wled \"$targetValue\": expected host or host:port with a port from 1 to 65535."

        ledsValue != null && leds == null ->
            "Cannot use --wled-leds \"$ledsValue\": expected a count from ${LightChoice.MIN_LEDS} to " +
                "${LightChoice.MAX_LEDS}."

        else -> null
    }
    return LightFlags(target, leds, error)
}

/** What the Lights section says first: when a change applies, and which launch flags stand in for what is saved. */
internal fun lightsIntro(launchTarget: LightTarget?, launchLeds: Int?): String {
    val overrides = listOfNotNull(
        launchTarget?.let { "--wled $it is used in place of the saved address" },
        launchLeds?.let { "--wled-leds $it is used in place of the saved count" },
    )
    val launch = if (overrides.isEmpty()) "" else " For this launch, ${overrides.joinToString(" and ")}."
    return "Paints the scene on a WLED light strip on your network, each node in its own color. It starts with the " +
        "next session.$launch"
}

/** The address field's note for a readable [address]: the UDP port it sends to. */
internal fun lightPortNote(address: String): String =
    "Sends to UDP port ${LightTarget.parse(address)?.port ?: LightTarget.DDP_PORT} (DDP)."

/** The Lights section's state: the saved [choice], where a change goes, and the launch flags that override it. */
@Stable
internal class LightSettingsState(
    val choice: LightChoice,
    val onChoice: (LightChoice) -> Unit,
    val launchTarget: LightTarget? = null,
    val launchLeds: Int? = null,
    val running: () -> LightOutput? = { null },
)

/**
 * Where the scene is also painted: a WLED strip's address and how many LEDs it has, saved when a field is done (Next or
 * Done, focus leaving it, or the pane closing) and only if it reads.
 */
@Composable
internal fun LightSettings(state: LightSettingsState) {
    var address by remember { mutableStateOf(state.choice.target.orEmpty()) }
    var leds by remember { mutableStateOf(state.choice.leds.toString()) }
    val addressError = LIGHT_ADDRESS_ERROR.takeIf { withAddress(state.choice, address) == null }
    val ledsError = LIGHT_LEDS_ERROR.takeIf { withLeds(state.choice, leds) == null }
    Text(
        lightsIntro(state.launchTarget, state.launchLeds),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val commit = {
        val next = committedLights(state.choice, address, leds)
        if (next != state.choice) state.onChoice(next)
    }
    val latestCommit by rememberUpdatedState(commit)
    DisposableEffect(Unit) { onDispose { latestCommit() } }
    val addressEdit = rememberRemoteEdit()
    OutlinedTextField(
        address,
        { address = it },
        Modifier.fillMaxWidth().errorSemantics(addressError).onFocusChanged { if (!it.isFocused) commit() }
            .then(addressEdit.modifier),
        readOnly = addressEdit.readOnly,
        label = { Text("WLED address") },
        placeholder = { Text("wled.local") },
        singleLine = true,
        isError = addressError != null,
        supportingText = { Text(addressError ?: if (address.isBlank()) "Off" else lightPortNote(address)) },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onNext = {
            commit()
            defaultKeyboardAction(ImeAction.Next)
        }),
    )
    LightStateNote(state)
    if (state.choice.target == null) return
    val ledsEdit = rememberRemoteEdit()
    OutlinedTextField(
        leds,
        { leds = it.filter(Char::isDigit) },
        Modifier.fillMaxWidth().errorSemantics(ledsError).onFocusChanged { if (!it.isFocused) commit() }
            .then(ledsEdit.modifier),
        readOnly = ledsEdit.readOnly,
        label = { Text("LEDs") },
        singleLine = true,
        isError = ledsError != null,
        supportingText = { Text(ledsError ?: "How many LEDs the strip has.") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            commit()
            defaultKeyboardAction(ImeAction.Done)
        }),
    )
}

/** How sending to the running session's lights is going, polled; nothing when this session has none. */
@Composable
private fun LightStateNote(state: LightSettingsState) {
    val running = produceState<Pair<String, LightState>?>(null, state) {
        while (true) {
            value = state.running()?.let { it.name to it.state }
            delay(LIGHT_STATE_POLL_MILLIS)
        }
    }.value ?: return
    Text(
        lightStateNote(running.first, running.second),
        style = MaterialTheme.typography.bodySmall,
        color = if (running.second == LightState.Sending) {
            MaterialTheme.colorScheme.onSurfaceVariant
        } else {
            MaterialTheme.colorScheme.error
        },
    )
}

private fun Modifier.errorSemantics(message: String?): Modifier =
    if (message == null) this else semantics { error(message) }
