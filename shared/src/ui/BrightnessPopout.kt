package org.meshtastic.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.roundToInt

private const val PERCENT = 100

/**
 * The brightness in force, 0..1, and the blackout. A new level is saved for the next
 * launch; a blackout is not, so a launch never starts on a black screen.
 */
@Stable
internal class BrightnessState(initial: Float, private val settings: Settings) {
    var level by mutableFloatStateOf(initial.coerceIn(0f, 1f))
        private set

    var blackout by mutableStateOf(false)

    private val derivedLight = derivedStateOf { Brightness.light(level, blackout) }

    /** The scene's light at this level, worked out once per change: a spatial view reads it every frame. */
    val light: SceneLight get() = derivedLight.value

    /** Sets the level, saves it and lifts a blackout. */
    fun set(next: Float) {
        level = next.coerceIn(0f, 1f)
        blackout = false
        settings.brightness = level
    }
}

/** "65 percent", or "65 percent, blacked out". */
internal fun brightnessStateText(level: Float, blackout: Boolean): String {
    val text = "${(level * PERCENT).roundToInt()} percent"
    return if (blackout) "$text, blacked out" else text
}

/**
 * The brightness as one toolbar button that pops a vertical slider from a true-black field at the bottom to a bright
 * one for a projector at the top. The icon inset on the track blacks the scene out and back.
 */
@Composable
internal fun BrightnessButton(
    brightness: BrightnessState,
    controls: Controls,
    tooltips: Boolean,
    modifier: Modifier = Modifier,
) {
    val blackout = brightness.blackout
    val slider = PopoutSlider(
        label = "Brightness",
        icon = if (blackout) HudIcons.BrightnessOff else HudIcons.Brightness,
        stateText = brightnessStateText(brightness.level, blackout),
        value = brightness.level,
        setValue = brightness::set,
        toggle = PopoutToggle(blackout, offAction = "Black out", onAction = "Restore") {
            brightness.blackout = !brightness.blackout
        },
    )
    PopoutButton(slider, controls, tooltips, modifier)
}
