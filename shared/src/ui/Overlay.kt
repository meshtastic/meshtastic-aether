@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.meshtastic.aether.update.Updater
import org.meshtastic.aether.visual.ReducedMotion

/**
 * The shortcut line shown where a keyboard is the usual input: G for the genre list and V for the visual list appear
 * only while there is a choice of each, as their buttons do, and D only where Disconnect is offered (not in a kiosk).
 */
internal fun shortcutLine(genre: Boolean, visual: Boolean, disconnect: Boolean = true): String =
    listOfNotNull(
        "H HUD",
        "F fullscreen",
        "G genre".takeIf { genre },
        "V visual".takeIf { visual },
        "M mute",
        "P headphones",
        "Up and Down volume",
        "D twice to disconnect".takeIf { disconnect },
        "Esc close",
    ).joinToString(" - ")

/** The line that appears after the first Disconnect press. */
internal const val DISCONNECT_HINT = "Press Disconnect again to confirm"

/** The same line when Back made the first press, on a TV. */
internal const val BACK_DISCONNECT_HINT = "Press Back again to disconnect"

/**
 * What the HUD needs from the session around it: the brightness the slider sets, the Disconnect action (null in a
 * kiosk, which hides the button),
 * the host's fullscreen switch (null where it has none), the updater (null where the build has none), the way into
 * the host's headset or AR view (null where it has none), the way into Settings over the running scene (null where
 * there is none), and the session's [transport], which picks the Disconnect icon (null for Demo Mode and the replay).
 */
@Immutable
internal data class HudHost(
    val brightness: BrightnessState,
    val onDisconnect: (() -> Unit)?,
    val onToggleFullscreen: (() -> Unit)?,
    val updater: Updater? = null,
    val onEnterSpatial: (() -> Unit)? = null,
    val onOpenSettings: (() -> Unit)? = null,
    val transport: Transport? = null,
)

/**
 * How the viewer drives the HUD: a keyboard gets tooltips and the shortcut line, a television remote gets D-pad
 * handling on the volume slider.
 */
@Immutable
internal data class HudInput(val hasKeyboard: Boolean, val isTelevision: Boolean = false)

/**
 * The hidden HUD, filling its parent and drawing nothing while closed: a floating toolbar at bottom-center (volume,
 * brightness, genre, headphones, fullscreen, Settings, Disconnect), a small status surface at top-start, and the
 * Disconnect hint. Opens and closes on [Controls.overlayOpen]; not part of the scene.
 */
@Composable
internal fun StatusOverlay(
    status: EngineStatus,
    controls: Controls,
    host: HudHost,
    input: HudInput,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val open = controls.overlayOpen
    // Starts hidden so the first open animates in even when this composable is created already open.
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = open
    val armed = controls.disconnect.armed
    HudLifecycle(controls)
    // Under reduced motion the toolbar only fades; read on each open, so a changed setting applies the next time.
    val still = ReducedMotion.enabled
    val enter = fadeIn(motion.defaultEffectsSpec()) +
        if (still) EnterTransition.None else slideInVertically(motion.defaultSpatialSpec()) { it / 2 }
    val exit = fadeOut(motion.slowEffectsSpec()) +
        if (still) ExitTransition.None else slideOutVertically(motion.defaultSpatialSpec()) { it / 2 }

    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val compact = widthClass(maxWidth) == WidthClass.Compact

        AnimatedVisibility(
            visibleState = visible,
            modifier = Modifier.align(Alignment.TopStart),
            enter = fadeIn(motion.defaultEffectsSpec()),
            exit = fadeOut(motion.slowEffectsSpec()),
        ) {
            StatusSurface(
                status,
                controls,
                input,
                showDisconnect = host.onDisconnect != null,
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = FloatingToolbarDefaults.ScreenOffset),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DisconnectHint(armed, controls.disconnect.byBack)
            AnimatedVisibility(visibleState = visible, enter = enter, exit = exit) {
                HudToolbar(controls, host, input, stacked = compact)
            }
        }
    }
}

/** Disarms an armed Disconnect after its window, and drops the HUD's hold on the timer when the HUD goes away. */
@Composable
private fun HudLifecycle(controls: Controls) {
    // Keyed on the arming time, so a press that re-arms after the window restarts the countdown.
    LaunchedEffect(controls.disconnect.armedAt) {
        if (!controls.disconnect.armed) return@LaunchedEffect
        delay(DISCONNECT_CONFIRM_MILLIS)
        controls.disconnect.clear()
    }
    DisposableEffect(Unit) {
        onDispose {
            controls.disconnect.clear()
            controls.focusWithin = false
            controls.pressed = false
        }
    }
}

/** [DISCONNECT_HINT], or [BACK_DISCONNECT_HINT], in an error card while the first press waits for the second. */
@Composable
private fun DisconnectHint(armed: Boolean, byBack: Boolean) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = armed,
        enter = fadeIn(motion.defaultEffectsSpec()),
        exit = fadeOut(motion.slowEffectsSpec()),
    ) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
            Text(
                if (byBack) BACK_DISCONNECT_HINT else DISCONNECT_HINT,
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

/**
 * The key and mode in the serif italic, then the connection and node count, the genre and visual with icons, any
 * error and the shortcut line.
 * The app's name and glyph stay off the HUD (`docs/brand.md`, Glyph).
 */
@Composable
private fun StatusSurface(
    status: EngineStatus,
    controls: Controls,
    input: HudInput,
    showDisconnect: Boolean,
) {
    val showGenre = controls.choosesGenre
    val showVisual = controls.choosesVisual
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.padding(ScreenGutter / 2).widthIn(max = MaxContentWidth),
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val title = status.headline.ifEmpty { "${status.key} ${status.mode.lowercase()}" }
            Text(title, style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(
                listOfNotNull(
                    linkStatusText(status.link),
                    nodeCount(status.nodes),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
            )
            if (showGenre || showVisual) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showGenre) IconLabel(HudIcons.Genre, "Genre", status.genreName)
                    if (showVisual) IconLabel(HudIcons.Visual, "Visual", controls.visual.name)
                }
            }
            status.error?.let { Text("Error: $it", style = MaterialTheme.typography.bodyLarge, color = colors.error) }
            Text(
                when {
                    input.isTelevision -> "Back to hide"
                    input.hasKeyboard -> shortcutLine(showGenre, showVisual, showDisconnect)
                    else -> "Tap to hide"
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** A small [icon] read as [role], then [text]: one indicator on the status surface's genre and visual line. */
@Composable
private fun IconLabel(icon: ImageVector, role: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = role, Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Tracks whether a pointer is down or focus is inside, so the auto-hide timer waits while the viewer is
 * mid-gesture.
 */
internal fun Modifier.holdsHud(controls: Controls): Modifier = this
    .onFocusChanged { controls.focusWithin = it.hasFocus }
    .pointerInput(controls) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                controls.pressed = event.changes.any { it.pressed }
            }
        }
    }

/** "1 node", "150 nodes". */
internal fun nodeCount(nodes: Int): String = if (nodes == 1) "1 node" else "$nodes nodes"
