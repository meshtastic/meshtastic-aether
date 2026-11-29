package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import org.meshtastic.aether.audio.ChannelLayout

/** A layout's name in Settings: "Stereo", "5.1 surround", "7.1 surround". */
internal fun speakersLabel(layout: ChannelLayout): String =
    if (layout == ChannelLayout.Stereo) "Stereo" else "${layout.label} surround"

/**
 * The line under the speaker choices: when the change applies, and, while a session plays, whether its output took the
 * speakers asked for. [playing] is the running session's layout, null while none plays.
 */
internal fun speakersDetail(choice: ChannelLayout, playing: ChannelLayout?): String = when (playing) {
    null -> "Applies when a session starts. An output with fewer speakers plays stereo."
    choice -> "Playing ${speakersLabel(playing).lowercase()}."
    else -> "Playing ${speakersLabel(playing).lowercase()}. ${speakersLabel(choice)} applies when a session starts, " +
        "on an output that takes it."
}

/** The Speakers section's state: the saved [choice], the running session's [playing] layout, where a change goes. */
@Stable
internal class SpeakersState(
    val choice: ChannelLayout,
    val playing: ChannelLayout?,
    val onChoice: (ChannelLayout) -> Unit,
)

/** The speakers the output is asked for: stereo, 5.1 or 7.1. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SpeakerSettings(state: SpeakersState) {
    val layouts = ChannelLayout.entries
    Column(
        Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        layouts.forEachIndexed { index, layout ->
            val selected = layout == state.choice
            SegmentedListItem(
                selected = selected,
                onClick = { state.onChoice(layout) },
                shapes = ListItemDefaults.segmentedShapes(index, layouts.size),
                leadingContent = { RadioButton(selected = selected, onClick = null) },
                content = { Text(speakersLabel(layout)) },
            )
        }
    }
    Text(
        speakersDetail(state.choice, state.playing),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
