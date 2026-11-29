@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A deep link's [pending] connection: its question, then Connect ([onConnect]) and Cancel. The question is a polite
 * live region, so a screen reader hears it once.
 */
@Composable
internal fun ConnectBanner(pending: PendingConnect, onConnect: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                pending.text(),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            // Spaced as a standard button group; `ButtonGroup` would compose an unplaced, unnamed overflow button.
            Row(horizontalArrangement = ButtonGroupDefaults.HorizontalArrangement) {
                FilledTonalButton(onConnect, ButtonDefaults.shapes(), Modifier.heightIn(min = MinTouch)) {
                    Text("Connect")
                }
                TextButton(pending::cancel, ButtonDefaults.shapes(), Modifier.heightIn(min = MinTouch)) {
                    Text("Cancel")
                }
            }
        }
    }
}
