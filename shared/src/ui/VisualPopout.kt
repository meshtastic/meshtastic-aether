package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.visual.SceneVisual

/** What the Match genre row says it draws now: the visual the genre suggests, or the default. */
internal fun matchGenreDescription(matching: SceneVisual): String = "Follows the genre: ${matching.name} now"

/**
 * The visual as one toolbar button beside the genre's, opening the visual list above it; shown only while there is a
 * choice to offer. Picking a visual pins it until changed, Match genre lets it follow the genre again, and the scene
 * hands over to it node by node.
 */
@Composable
internal fun VisualButton(controls: Controls, tooltips: Boolean, modifier: Modifier = Modifier) {
    if (!controls.choosesVisual) return
    PickerButton(
        "Visual",
        HudIcons.Visual,
        controls.pinnedVisual?.name ?: "Match genre",
        controls,
        tooltips,
        controls.visualListOpen,
        { controls.visualListOpen = it },
        modifier,
    ) { close ->
        VisualRows(controls.visuals, controls.pinnedVisual, controls.visual) {
            controls.pinnedVisual = it
            close()
        }
    }
}

/** Match genre first, then every visual; [pinned] null marks Match genre, and a pick of null returns to it. */
@Composable
internal fun VisualRows(
    visuals: List<SceneVisual>,
    pinned: SceneVisual?,
    drawn: SceneVisual,
    onPick: (SceneVisual?) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val matching = if (pinned == null) drawn else null
    Column(Modifier.padding(vertical = 8.dp).selectableGroup()) {
        PickerRow(
            "Match genre",
            matching?.let(::matchGenreDescription) ?: "Follows the genre",
            pinned == null,
            focus,
        ) { onPick(null) }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        for (v in visuals) PickerRow(v.name, v.description, v.id == pinned?.id, focus) { onPick(v) }
    }
}
