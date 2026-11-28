package org.meshtastic.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.roundToInt

private const val PERCENT = 100

/** "60 percent", or "60 percent, muted". */
internal fun volumeStateText(volume: Float, muted: Boolean): String {
    val percent = (volume * PERCENT).roundToInt()
    return if (muted) "$percent percent, muted" else "$percent percent"
}

/** The 5% stop [volume] sits on, 0 to 20. */
internal fun volumeStop(volume: Float): Int = popoutStop(volume)

/**
 * The volume as one toolbar button showing the speaker, or the crossed speaker while muted, that pops a vertical
 * slider. The speaker inset on the track mutes and unmutes; moving the slider unmutes.
 */
@Composable
internal fun VolumeButton(controls: Controls, tooltips: Boolean, modifier: Modifier = Modifier) {
    val muted = controls.muted
    val slider = PopoutSlider(
        label = "Volume",
        icon = if (muted) HudIcons.VolumeOff else HudIcons.VolumeOn,
        stateText = volumeStateText(controls.volume, muted),
        value = controls.volume,
        setValue = {
            controls.volume = it
            controls.muted = false
        },
        toggle = PopoutToggle(muted, offAction = "Mute", onAction = "Unmute") { controls.muted = !controls.muted },
    )
    PopoutButton(slider, controls, tooltips, modifier)
}
