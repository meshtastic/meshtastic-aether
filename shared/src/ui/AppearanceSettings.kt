package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt

/** The pane opacity slider moves in steps of this many percent. */
private const val OPACITY_STEP_PERCENT = 5

private const val PERCENT = 100

/** A pane opacity as the slider shows it: "85%". */
internal fun opacityLabel(opacity: Float): String = "${(opacity * PERCENT).roundToInt()}%"

/** [value] on the slider's grid: a whole step of [OPACITY_STEP_PERCENT] within the allowed range. */
internal fun snapOpacity(value: Float): Float {
    val percent = (value * PERCENT / OPACITY_STEP_PERCENT).roundToInt() * OPACITY_STEP_PERCENT
    return (percent.toFloat() / PERCENT).coerceIn(PANE_OPACITY_MIN, 1f)
}

/** The Appearance topic's state: the saved pane [opacity] and where a change goes. */
@Stable
internal class AppearanceState(val opacity: Float, val onOpacity: (Float) -> Unit)

/** How opaque the settings panes are over the scene; the change shows at once on the pane it is made on. */
@Composable
internal fun AppearanceSettings(state: AppearanceState) {
    Text(
        "Pane opacity: ${opacityLabel(state.opacity)}",
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
    )
    val stepCount = ((1f - PANE_OPACITY_MIN) * PERCENT).roundToInt() / OPACITY_STEP_PERCENT - 1
    Slider(
        state = rememberHoistedSliderState(
            state.opacity,
            stepCount,
            PANE_OPACITY_MIN..1f,
        ),
        onValueChange = { v ->
            val snapped = snapOpacity(v)
            if (snapped != state.opacity) state.onOpacity(snapped)
        },
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "Pane opacity"
            stateDescription = opacityLabel(state.opacity)
        },
    )
    Text(
        "How much of the scene shows through Settings while a session plays. The text stays opaque.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
