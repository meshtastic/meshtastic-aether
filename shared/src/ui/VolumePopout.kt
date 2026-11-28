@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalSlider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val PERCENT = 100

/** The stops between silence and full: 5% steps. */
private const val VOLUME_STEPS = 19

/** A popout closes after this long untouched. */
internal const val POPOUT_IDLE_MILLIS = 4_000L

/** A press on the button within this long of an outside tap closing the popout only closes it. */
private const val REOPEN_GUARD_MILLIS = 300L

/** The M3 Expressive medium slider's track. */
private val TRACK_WIDTH = 40.dp
private val TRACK_LENGTH = 176.dp
private val THUMB_LENGTH = 52.dp
private val THUMB_THICKNESS = 4.dp
private val POPOUT_GAP = 8.dp
private val POPOUT_PADDING = 12.dp

/** The share of the track the inset icon covers, from the bottom. */
private val ICON_FRACTION = TRACK_WIDTH / TRACK_LENGTH

/** "60 percent", or "60 percent, muted". */
internal fun volumeStateText(volume: Float, muted: Boolean): String {
    val percent = (volume * PERCENT).roundToInt()
    return if (muted) "$percent percent, muted" else "$percent percent"
}

/** The 5% stop [volume] sits on, 0 to 20. */
internal fun volumeStop(volume: Float): Int = (volume.coerceIn(0f, 1f) * (VOLUME_STEPS + 1)).roundToInt()

/**
 * The volume as one toolbar button showing the speaker, or the crossed speaker while muted. It opens a vertical slider
 * that grows up from it (`docs/brand.md`, HUD).
 */
@Composable
internal fun VolumeButton(controls: Controls, tooltips: Boolean, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var closedAt by remember { mutableLongStateOf(Long.MIN_VALUE) }
    LaunchedEffect(open) { controls.popoutOpen = open }
    DisposableEffect(Unit) { onDispose { controls.popoutOpen = false } }
    Box {
        HudTooltip("Volume", tooltips && !open) {
            IconButton(
                onClick = { if (nowMillis() - closedAt > REOPEN_GUARD_MILLIS) open = !open },
                modifier = modifier.size(MinTouch).semantics {
                    contentDescription = "Volume"
                    stateDescription = volumeStateText(controls.volume, controls.muted)
                },
            ) { HudIcon(if (controls.muted) HudIcons.VolumeOff else HudIcons.VolumeOn) }
        }
        if (open) {
            VolumePopout(controls) {
                open = false
                closedAt = nowMillis()
            }
        }
    }
}

/**
 * The popout over the button: closes on an outside tap, on Esc or Back, or after [POPOUT_IDLE_MILLIS] untouched. Focus
 * starts on the slider, so a remote's Up and Down adjust it at once.
 */
@Composable
private fun VolumePopout(controls: Controls, onClose: () -> Unit) {
    var touchedAt by remember { mutableLongStateOf(nowMillis()) }
    LaunchedEffect(touchedAt) {
        delay(POPOUT_IDLE_MILLIS)
        onClose()
    }
    val gap = with(LocalDensity.current) { POPOUT_GAP.roundToPx() }
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = true
    Popup(
        popupPositionProvider = remember(gap) { AboveAnchor(gap) },
        onDismissRequest = onClose,
        properties = PopupProperties(focusable = true),
    ) {
        AnimatedVisibility(visibleState = shown, enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec())) {
            Surface(
                Modifier
                    .onPreviewKeyEvent { closesPopout(it, onClose) }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                touchedAt = nowMillis()
                            }
                        }
                    },
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.large,
            ) {
                VolumeTrack(controls, Modifier.padding(POPOUT_PADDING)) { touchedAt = nowMillis() }
            }
        }
    }
}

/** Esc closes the popout; every other key only counts as a touch. */
private fun closesPopout(event: KeyEvent, onClose: () -> Unit): Boolean {
    val esc = event.key == Key.Escape
    if (esc && event.type == KeyEventType.KeyDown) onClose()
    return esc
}

/**
 * The slider, with the speaker inset at the bottom of its track: tapping the icon mutes and unmutes, and moving the
 * slider unmutes. Muting keeps the level and greys the track. A screen reader gets the one slider with a Mute or
 * Unmute action, and Select on a remote mutes.
 */
@Composable
private fun VolumeTrack(controls: Controls, modifier: Modifier, onTouch: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val focus = remember { FocusRequester() }
    val state = rememberVolumeState(controls, onTouch)
    LaunchedEffect(Unit) { focus.requestFocus() }
    val toggleMute = {
        controls.muted = !controls.muted
        haptics.performHapticFeedback(if (controls.muted) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
        onTouch()
    }
    val muted = controls.muted
    Box(modifier) {
        VolumeSlider(
            state,
            muted,
            toggleMute,
            Modifier.focusRequester(focus).semantics {
                contentDescription = "Volume"
                stateDescription = volumeStateText(controls.volume, muted)
                customActions = listOf(
                    CustomAccessibilityAction(if (muted) "Unmute" else "Mute") {
                        toggleMute()
                        true
                    },
                )
            },
        )
        val colors = MaterialTheme.colorScheme
        val covered = !muted && state.coercedValueAsFraction > ICON_FRACTION
        Icon(
            if (muted) HudIcons.VolumeOff else HudIcons.VolumeOn,
            contentDescription = null,
            tint = if (covered) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter)
                .size(TRACK_WIDTH)
                .pointerInput(Unit) { detectTapGestures { toggleMute() } }
                .padding((TRACK_WIDTH - ICON_SIZE) / 2)
                .clearAndSetSemantics {},
        )
    }
}

/**
 * The slider's state on the 5% stops, following [Controls.volume]: a move sets the volume and unmutes, with a tick on
 * each stop and a firmer one at the ends.
 */
@Composable
private fun rememberVolumeState(controls: Controls, onTouch: () -> Unit): SliderState {
    val haptics = LocalHapticFeedback.current
    val state = remember { SliderState(value = controls.volume, steps = VOLUME_STEPS) }
    LaunchedEffect(controls.volume) {
        if (volumeStop(state.value) != volumeStop(controls.volume)) state.value = controls.volume
    }
    state.onValueChange = { next ->
        val stop = volumeStop(next)
        if (stop != volumeStop(controls.volume)) {
            val end = stop == 0 || stop == VOLUME_STEPS + 1
            haptics.performHapticFeedback(
                if (end) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentFrequentTick,
            )
        }
        state.value = next
        controls.volume = next
        controls.muted = false
        onTouch()
    }
    return state
}

/** The vertical M3 Expressive medium slider, louder upward, its track and handle greyed while [muted]. */
@Composable
private fun VolumeSlider(state: SliderState, muted: Boolean, toggleMute: () -> Unit, modifier: Modifier) {
    val interactions = remember { MutableInteractionSource() }
    val greyed = MaterialTheme.colorScheme.onSurface.copy(alpha = MUTED_TRACK_ALPHA)
    val colors = if (muted) {
        SliderDefaults.colors(thumbColor = greyed, activeTrackColor = greyed, activeTickColor = greyed)
    } else {
        SliderDefaults.colors()
    }
    VerticalSlider(
        state = state,
        modifier = modifier.height(TRACK_LENGTH).onPreviewKeyEvent { selectMutes(it, toggleMute) },
        reverseDirection = true,
        colors = colors,
        interactionSource = interactions,
        thumb = {
            SliderDefaults.Thumb(
                interactionSource = interactions,
                sliderState = it,
                colors = colors,
                thumbSize = DpSize(THUMB_LENGTH, THUMB_THICKNESS),
            )
        },
        track = {
            SliderDefaults.Track(
                sliderState = it,
                modifier = Modifier.width(TRACK_WIDTH),
                colors = colors,
                drawTick = { _, _ -> },
            )
        },
    )
}

/** Select or Enter on the focused slider mutes and unmutes; the slider has no click of its own. */
private fun selectMutes(event: KeyEvent, toggleMute: () -> Unit): Boolean {
    val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
    if (select && event.type == KeyEventType.KeyDown) toggleMute()
    return select
}

private const val MUTED_TRACK_ALPHA = 0.38f
private val ICON_SIZE = 24.dp

/** Centers the popout above its anchor, kept inside the window. */
private class AboveAnchor(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val y = anchorBounds.top - gap - popupContentSize.height
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        return IntOffset(x.coerceIn(0, maxX), y.coerceAtLeast(0))
    }
}
