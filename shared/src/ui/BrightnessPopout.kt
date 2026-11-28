package org.meshtastic.aether.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.meshtastic.aether.theme.AmbientPalette
import org.meshtastic.aether.theme.Brightness
import kotlin.math.roundToInt

private const val PERCENT = 100

/**
 * The brightness in force, 0..1 from OLED night up to Projector, and the blackout. A new level is saved for the next
 * launch; a blackout is not, so a launch never starts on a black screen.
 */
@Stable
internal class BrightnessState(initial: Float, private val settings: Settings) {
    var level by mutableFloatStateOf(initial.coerceIn(0f, 1f))
        private set

    var blackout by mutableStateOf(false)

    val palette: AmbientPalette get() = Brightness.palette(level, blackout)

    /** Sets the level, saves it and lifts a blackout. */
    fun set(next: Float) {
        level = next.coerceIn(0f, 1f)
        blackout = false
        settings.brightness = level
    }
}

/** "Standard, 65 percent", or "Standard, 65 percent, blacked out". */
internal fun brightnessStateText(level: Float, blackout: Boolean): String {
    val text = "${Brightness.look(level).label}, ${(level * PERCENT).roundToInt()} percent"
    return if (blackout) "$text, blacked out" else text
}

/**
 * The brightness as one toolbar button that pops a vertical slider through the three looks: OLED night at the bottom,
 * Standard in the middle and Projector at the top. The icon inset on the track blacks the scene out and back.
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
