@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.log.nodeId
import org.meshtastic.aether.mood.ParamInfo
import org.meshtastic.aether.mood.ParamKey
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues

/** How many packets the per-node rate limit has held back this session. */
internal fun rateLimitText(status: EngineStatus): String = "Rate limit: ${status.limitedTotal} held back"

/** The live value with its unit; a parameter with no unit shows the value alone. */
internal fun paramValueText(p: ParamInfo): String = if (p.unit.isEmpty()) p.value else "${p.value} ${p.unit}"

/** What moves the parameter with its own reading, or why it holds its neutral value. */
internal fun paramDriverText(p: ParamInfo): String = p.driverText

/** What the Debug Panel shows: the running session's [status], and its [pins] where the panel can set them. */
@Stable
internal class DebugContent(val status: () -> EngineStatus, val pins: DebugPins? = null)

/**
 * The running session's pins: [read] gives the pins in force and [write] replaces them. They last for the session.
 */
@Stable
internal class DebugPins(private val read: () -> ParamPins, private val write: (ParamPins) -> Unit) {
    val current: ParamPins get() = read()

    /** Pins [key] at its value in [live], the parameters in force, or lets the mesh drive it again. */
    fun toggle(key: ParamKey, live: ParamValues) {
        val pins = current
        write(if (key in pins) pins.unpin(key) else pins.pin(key, key.of(live)))
    }

    /**
     * Moves [key]'s pin [steps] steps from the value it holds now; [live] supplies the driven tilt that caps a pinned
     * wobble, so a press past the cap does not pile up unseen.
     */
    fun nudge(key: ParamKey, steps: Int, live: ParamValues) {
        val pins = current
        val held = key.of(pins.applyTo(live))
        write(pins.pin(key, key.nudge(held, steps)))
    }
}

/**
 * The Debug Panel, a settings topic while a session plays: the section, the packets the per-node rate limit held back
 * with the senders held back most, then one row per mesh-driven parameter with its
 * name, live value and unit, and the signal driving it. With [pins], each parameter row has a Pin that holds it at its
 * value for the session, and a pinned row Lower and Raise (or Reverse for the direction) within its comfort range.
 * The settings pane around it scrolls; every row is body text of 16 sp.
 */
@Composable
internal fun DebugPanel(status: EngineStatus, modifier: Modifier = Modifier, pins: DebugPins? = null) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Genre: ${status.genreName}", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
        Text("Section: ${status.section}", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
        Text(rateLimitText(status), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
        for (l in status.limited) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(nodeId(l.node), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                Text(
                    "${l.limited} held back",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        for (p in status.params.describe(status.turningDirection)) {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                    Text(paramValueText(p), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                }
                Text(
                    paramDriverText(p),
                    style = MaterialTheme.typography.bodyLarge,
                    // The mesh's pull is the supporting tertiary blue; green stays the live signal (`docs/brand.md`).
                    color = if (p.driver == null) colors.onSurfaceVariant else colors.tertiary,
                )
                val key = p.key
                if (pins != null && key != null) PinControls(p.name, key, pins, status.params)
            }
        }
    }
}

/** A row's Pin, and while it is pinned the buttons that move the pin. */
@Composable
private fun PinControls(name: String, key: ParamKey, pins: DebugPins, live: ParamValues) {
    val pinned = key in pins.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToggleButton(
            checked = pinned,
            onCheckedChange = { pins.toggle(key, live) },
            modifier = Modifier.heightIn(min = MinTouch).semantics {
                contentDescription = "Pin $name"
                stateDescription = if (pinned) "Pinned" else "Not pinned"
            },
            shapes = ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.MinHeight),
        ) { Text(if (pinned) "Pinned" else "Pin") }
        if (pinned) {
            if (key == ParamKey.RotationDirection) {
                PinStep("Reverse", "Reverse $name") { pins.nudge(key, 1, live) }
            } else {
                PinStep("Lower", "Lower $name") { pins.nudge(key, -1, live) }
                PinStep("Raise", "Raise $name") { pins.nudge(key, 1, live) }
            }
        }
    }
}

@Composable
private fun PinStep(label: String, description: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick,
        ButtonDefaults.shapes(),
        Modifier.heightIn(min = MinTouch).semantics { contentDescription = description },
    ) { Text(label) }
}
