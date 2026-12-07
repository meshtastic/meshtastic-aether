package org.meshtastic.aether.ui

import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** A [SliderState] that shows the caller-owned [value]; drags report through `onValueChange` and never move it. */
@Composable
internal fun rememberHoistedSliderState(
    value: Float,
    steps: Int,
    valueRange: ClosedFloatingPointRange<Float>,
): SliderState {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    state.value = value
    return state
}
