@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import org.meshtastic.aether.theme.AmbientTheme
import org.meshtastic.aether.visual.SpatialSource
import kotlin.math.roundToInt

private const val PERCENT = 100

/**
 * A spatial view's own light, 0..1: the camera image's brightness in phone AR, the passthrough's opacity on a headset.
 * [apply] takes the light to show (0 while blacked out) and [save] the level to remember; a blackout is not saved.
 */
@Stable
class ViewLight(initial: Float, private val apply: (Float) -> Unit, private val save: (Float) -> Unit = {}) {
    var level by mutableFloatStateOf(initial.coerceIn(0f, 1f))
        private set

    var off by mutableStateOf(false)
        private set

    /** Sets, shows and saves the level, and lifts a blackout. */
    fun set(next: Float) {
        level = next.coerceIn(0f, 1f)
        off = false
        apply(level)
        save(level)
    }

    fun toggleOff() {
        off = !off
        apply(if (off) 0f else level)
    }
}

/** "55 percent", or "55 percent, blacked out". */
internal fun viewLightStateText(light: ViewLight): String {
    val text = "${(light.level * PERCENT).roundToInt()} percent"
    return if (light.off) "$text, blacked out" else text
}

/**
 * The spatial view's bar: the HUD's volume, genre and headphones on the session's own controls, a brightness slider
 * for the view's [light], and the way back to the flat view. The same popouts as the flat HUD, so the two stay in step
 * (`docs/brand.md`, HUD).
 */
@Composable
fun SpatialHud(source: SpatialSource, light: ViewLight, onExit: () -> Unit, modifier: Modifier = Modifier) =
    SpatialBar(source.controls, light, onExit, modifier)

/** [SpatialHud] at the foot of a panel of its own, as a headset shows it, leaving room above for a popout's slider. */
@Composable
fun SpatialHudPanel(source: SpatialSource, light: ViewLight, onExit: () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SpatialHud(source, light, onExit) }

/** [SpatialHud] on [controls] directly, so a test can drive it without an engine. */
@Composable
internal fun SpatialBar(controls: Controls, light: ViewLight, onExit: () -> Unit, modifier: Modifier = Modifier) {
    AmbientTheme {
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = modifier,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
        ) {
            VolumeButton(controls, tooltips = false)
            ViewLightButton(light, controls)
            GenreButton(controls, tooltips = false)
            VisualButton(controls, tooltips = false)
            HeadphonesButton(controls, tooltips = false)
            HudButton("Leave spatial view", HudIcons.Spatial, tooltips = false, onClick = onExit)
        }
    }
}

@Composable
private fun ViewLightButton(light: ViewLight, controls: Controls) {
    val slider = PopoutSlider(
        label = "Brightness",
        icon = if (light.off) HudIcons.BrightnessOff else HudIcons.Brightness,
        stateText = viewLightStateText(light),
        value = light.level,
        setValue = light::set,
        toggle = PopoutToggle(light.off, offAction = "Black out", onAction = "Restore", toggle = light::toggleOff),
    )
    PopoutButton(slider, controls, tooltips = false)
}
