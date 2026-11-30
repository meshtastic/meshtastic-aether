@file:OptIn(ExperimentalComposeUiApi::class)

package org.meshtastic.aether

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.theme.LocalSceneLight
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.BrightnessState
import org.meshtastic.aether.ui.Controls
import org.meshtastic.aether.ui.Effect
import org.meshtastic.aether.ui.HostCommands
import org.meshtastic.aether.ui.HudHost
import org.meshtastic.aether.ui.HudInput
import org.meshtastic.aether.ui.KeyAction
import org.meshtastic.aether.ui.ScreenGutter
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.StatusOverlay
import org.meshtastic.aether.ui.appUpdater
import org.meshtastic.aether.ui.audioTaper
import org.meshtastic.aether.ui.controlsHint
import org.meshtastic.aether.ui.nowMillis
import org.meshtastic.aether.ui.statusLineShiftSteps
import org.meshtastic.aether.ui.statusLineText
import org.meshtastic.aether.ui.statusLineVisible
import org.meshtastic.aether.visual.SpatialViews

private const val SAVE_DEBOUNCE_MS = 500L
private const val HINT_SHOW_MS = 8_000L
private const val STATUS_TICK_MS = 1_000L
private val StatusShift = 12.dp

/** The status line's and the hint's alpha over the scene; text at either must still reach 4.5:1 on every light. */
internal const val STATUS_ALPHA = 0.6f
internal const val HINT_ALPHA = 0.6f

/**
 * Where a running session's window can go: [stop] ends the session and returns to the connect screen, and
 * [openSettings] shows Settings over the scene while the session keeps playing. A kiosk has neither: no Disconnect
 * button, key or menu item, and Back only closes the HUD.
 */
internal class RunningExits(val stop: (() -> Unit)?, val openSettings: (() -> Unit)? = null)

/** The [running] session's window over its scene: the keys and pointer, and the HUD, leaving through [exits]. */
@Composable
internal fun Running(
    running: RunningSession,
    env: AppEnvironment,
    brightness: BrightnessState,
    host: HostWindow,
    exits: RunningExits,
) {
    val onStop = exits.stop
    val sessions = running.sessions
    val platform = env.platform
    val haptics = LocalHapticFeedback.current
    val engine = running.engine
    // A spatial view shows this session only: leaving it (Disconnect, Back) closes the view.
    val spatial = remember(engine) { SpatialViews() }
    DisposableEffect(spatial) { onDispose { spatial.closeAll() } }
    val controls = rememberControls(engine, env.settings)
    val disconnect = onStop?.let { confirmedStop(haptics, it) }
    // One action path for the keys, the host menu and Back, so every route gets the two-press disconnect and the
    // haptics.
    val perform = rememberUpdatedState<(KeyAction) -> Boolean> { action ->
        performAction(action, controls, host, sessions, disconnect)
    }
    HostCommands(host.commands, controls.muted, perform)
    SessionBack(platform.hasSystemBack, controls, onStop)
    MasterVolume(sessions, controls)
    val focus = remember { FocusRequester() }
    // The HUD takes focus when a key opens it; when it closes the scene takes it back, so the next key (Select on a
    // remote) reaches it.
    LaunchedEffect(controls.overlayOpen) { if (!controls.overlayOpen) focus.requestFocus() }
    val input = remember { SceneInput() }
    HudAutoHide(controls, input, host.screenReaderActive)
    MuteHaptics(controls)
    CursorAutoHide(input)
    val cursorIcon = if (!input.cursorVisible && host.hiddenCursor != null) host.hiddenCursor else PointerIcon.Default

    val (link, error) = remember(engine) { derivedStateOf { engine.status.link to engine.status.error } }.value

    Box(
        Modifier.fillMaxSize()
            .pointerHoverIcon(cursorIcon)
            .focusRequester(focus)
            .focusable()
            .sceneKeys(controls, input, perform, LocalFocusManager.current)
            .scenePointer(controls, input),
    ) {
        // The scene itself is drawn beneath the whole stack (App.kt), so Settings can show it; this node carries its
        // semantics and takes its taps.
        Box(Modifier.fillMaxSize().sceneSemantics(controls, statusLineText(link, error)))
        StatusLine(link, error, Modifier.align(Alignment.TopCenter))
        ControlsHint(platform.hasKeyboard, platform.isTelevision, Modifier.align(Alignment.BottomCenter))
        if (controls.overlayOpen) {
            val openSpatial = { spatial.open(engine, brightness::light, controls) }
            StatusOverlay(
                status = engine.status,
                controls = controls,
                host = HudHost(
                    brightness,
                    disconnect,
                    host.onToggleFullscreen,
                    appUpdater,
                    host.onEnterSpatial?.let { enter -> { enter(openSpatial()) } },
                    onOpenSettings = exits.openSettings,
                    transport = running.session.transport,
                ),
                input = HudInput(platform.hasKeyboard, platform.isTelevision),
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

/**
 * The viewer's controls, starting from the saved volume, mute and headphones and the genre and visual the engine plays,
 * and saving their changes. A genre or visual the viewer picks fades in on the engine and is saved for the next
 * session; a visual left on Match genre follows the genre.
 */
@Composable
private fun rememberControls(engine: AmbientEngine, settings: Settings): Controls {
    val controls = remember(engine) {
        val playing = Genres.byId(engine.status.genreId) ?: Genres.default
        val drawn = engine.visual.takeIf { it !== Visuals.matching(playing) } ?: Visuals.pinned(settings.visual)
        Controls(settings.volume, settings.headphones, playing, Genres.all, drawn, Visuals.listed)
            .also { it.muted = settings.muted }
    }
    LaunchedEffect(controls, engine) {
        snapshotFlow { controls.genre }.drop(1).collect {
            engine.genre = it
            settings.genre = it.id
        }
    }
    LaunchedEffect(controls, engine) {
        snapshotFlow { controls.visual }.drop(1).collect { engine.visual = it }
    }
    LaunchedEffect(controls) {
        snapshotFlow { controls.pinnedVisual }.drop(1).collect { settings.visual = it?.id }
    }
    LaunchedEffect(controls.headphones, engine) {
        engine.headphones = controls.headphones
        settings.headphones = controls.headphones
    }
    LaunchedEffect(controls.volume, controls.muted) {
        delay(SAVE_DEBOUNCE_MS)
        settings.volume = controls.volume
        settings.muted = controls.muted
    }
    return controls
}

/** [stop] with the confirm haptic a finished Disconnect plays. */
private fun confirmedStop(haptics: HapticFeedback, stop: () -> Unit): () -> Unit = {
    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    stop()
}

/** Applies [action] and carries out the effect it asks for; true when the action used the key. */
internal fun performAction(
    action: KeyAction,
    controls: Controls,
    host: HostWindow,
    sessions: SessionHost,
    disconnect: (() -> Unit)?,
): Boolean = when {
    // A kiosk offers no Disconnect: the key does nothing, not even arm the confirmation.
    action == KeyAction.Disconnect && disconnect == null -> false
    // While the system holds a pause, mute or play-pause brings the sound back in one press; a muted viewer's press
    // unmutes as usual, which ends the pause too.
    action == KeyAction.ToggleMute && sessions.paused && !controls.muted -> {
        sessions.pause(false)
        true
    }
    else -> applyAction(action, controls, host, disconnect)
}

/** Applies [action] to [controls] and carries out the fullscreen or Disconnect effect it asks for. */
private fun applyAction(action: KeyAction, controls: Controls, host: HostWindow, disconnect: (() -> Unit)?): Boolean {
    val result = controls.apply(action, host.isFullscreen, host.onToggleFullscreen != null)
    when (result.effect) {
        Effect.ToggleFullscreen -> host.onToggleFullscreen?.invoke()
        Effect.Disconnect -> disconnect?.invoke()
        Effect.None -> Unit
    }
    return result.consumed
}

/**
 * Back closes the HUD, then returns to the connect screen; in a kiosk ([onStop] null) it only closes the HUD and
 * never leaves the scene. Only where the system has a Back control: on desktop the handler can be driven by Escape,
 * which already means close the HUD or leave full screen.
 */
@Composable
private fun SessionBack(enabled: Boolean, controls: Controls, onStop: (() -> Unit)?) {
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        backState,
        isBackEnabled = enabled,
        onBackCompleted = { if (controls.overlayOpen) controls.overlayOpen = false else onStop?.invoke() },
    )
}

/**
 * The viewer's volume, silent while muted and on the audio taper, to the session host, which applies its fade-in and
 * any pause; a mute or unmute ends a pause, so the M key is never dead.
 */
@Composable
private fun MasterVolume(sessions: SessionHost, controls: Controls) {
    LaunchedEffect(controls.effectiveVolume) { sessions.setVolume(audioTaper(controls.effectiveVolume)) }
    var muteSeen by remember(controls) { mutableStateOf(controls.muted) }
    LaunchedEffect(controls.muted) {
        if (controls.muted == muteSeen) return@LaunchedEffect
        muteSeen = controls.muted
        sessions.pause(false)
    }
}

/** A haptic tick each time the mute changes, on whichever route changed it. */
@Composable
private fun MuteHaptics(controls: Controls) {
    val haptics = LocalHapticFeedback.current
    var muteSeen by remember(controls) { mutableStateOf(controls.muted) }
    LaunchedEffect(controls.muted) {
        if (controls.muted == muteSeen) return@LaunchedEffect
        muteSeen = controls.muted
        haptics.performHapticFeedback(if (controls.muted) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
    }
}

/**
 * A small line while the link is not up or failing to open, shown for 10 s after the text changes and then for 10 s
 * each minute, a step lower each time so it never sits on the same pixels; the field itself is desaturated by the
 * scene.
 */
@Composable
private fun StatusLine(link: ConnectionState, error: String?, modifier: Modifier = Modifier) {
    val text = statusLineText(link, error)
    var changedAt by remember(text) { mutableLongStateOf(nowMillis()) }
    var now by remember(text) { mutableLongStateOf(changedAt) }
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        while (true) {
            delay(STATUS_TICK_MS)
            now = nowMillis()
        }
    }
    val elapsed = now - changedAt
    val visible = text != null && statusLineVisible(elapsed)
    val alpha by animateFloatAsState(if (visible) STATUS_ALPHA else 0f, MaterialTheme.motionScheme.slowEffectsSpec())
    val shown = remember { StringHolder() }
    if (text != null) shown.text = text
    if (alpha > 0f) {
        Text(
            shown.text,
            // The scene node carries this text for a screen reader, which would otherwise read it twice.
            modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = ScreenGutter + StatusShift * statusLineShiftSteps(elapsed))
                .clearAndSetSemantics {},
            style = MaterialTheme.typography.bodyLarge,
            color = Color(LocalSceneLight.current.text).copy(alpha = alpha),
        )
    }
}

private class StringHolder(var text: String = "")

/** "Click or press H for controls", shown for the first [HINT_SHOW_MS] and then faded out. */
@Composable
private fun ControlsHint(hasKeyboard: Boolean, isTelevision: Boolean, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(HINT_SHOW_MS)
        show = false
    }
    val alpha by animateFloatAsState(if (show) HINT_ALPHA else 0f, MaterialTheme.motionScheme.slowEffectsSpec())
    if (alpha > 0f) {
        Text(
            controlsHint(hasKeyboard, isTelevision),
            modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = ScreenGutter + 4.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = Color(LocalSceneLight.current.text).copy(alpha = alpha),
        )
    }
}
