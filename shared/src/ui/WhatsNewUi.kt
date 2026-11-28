package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.update.Change
import org.meshtastic.aether.update.whatsNew

private const val WHATS_NEW_MAX_LINES = 3

/** The "and N more" line under a list cut short, or null when it shows every change. */
internal fun moreText(more: Int): String? = if (more > 0) "And $more more" else null

/**
 * What changed between the running build and the offered one, Added and Changed before Fixed, cut short so Install
 * stays on a TV screen. Nothing when the offered build carries no notes.
 */
@Composable
internal fun WhatsNewList(changes: List<Change>, modifier: Modifier = Modifier) {
    if (changes.isEmpty()) return
    val list = whatsNew(changes)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("What's new", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        for (line in list.lines) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("•", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium)
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = WHATS_NEW_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        moreText(list.more)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
