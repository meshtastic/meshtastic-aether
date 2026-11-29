package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.log.nodeId
import org.meshtastic.aether.mood.ParamInfo

/** How many packets the per-node rate limit has held back this session. */
internal fun rateLimitText(status: EngineStatus): String = "Rate limit: ${status.limitedTotal} held back"

/** The live value with its unit; a parameter with no unit shows the value alone. */
internal fun paramValueText(p: ParamInfo): String = if (p.unit.isEmpty()) p.value else "${p.value} ${p.unit}"

/** What moves the parameter with its own reading, or why it holds its neutral value. */
internal fun paramDriverText(p: ParamInfo): String = p.driverText

/**
 * The Debug Panel, a settings topic while a session plays: the section, the packets the per-node rate limit held back
 * with the senders held back most, then one row per mesh-driven parameter with its
 * name, live value and unit, and the signal driving it. The settings pane around it scrolls; every row is body text of
 * 16 sp.
 */
@Composable
internal fun DebugPanel(status: EngineStatus, modifier: Modifier = Modifier) {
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
            }
        }
    }
}
