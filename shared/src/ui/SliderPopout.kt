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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.platform.LocalWindowInfo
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
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** The stops between the ends of a popout slider: 5% steps. */
internal const val POPOUT_STEPS = 19

/** A popout closes after this long untouched. */
internal const val POPOUT_IDLE_MILLIS = 4_000L

/** A press on the button within this long of an outside tap closing the popout only closes it. */
internal const val REOPEN_GUARD_MILLIS = 300L

/**
 * Puts focus back on [button] once the popout over it closes. It asks only after the window has window focus again and
 * a frame has passed: regaining window focus from the popout's window moves focus to the window's first control. After
 * a pointer closes it, focus stays off the HUD, which focus would hold open.
 */
@Composable
internal fun rememberFocusReturn(button: FocusRequester): () -> Unit {
    var asked by remember { mutableIntStateOf(0) }
    val window = LocalWindowInfo.current
    val visibility = LocalFocusVisibility.current
    LaunchedEffect(asked) {
        if (asked == 0) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos {}
        button.requestFocus()
    }
    return { if (visibility?.keyboard != false) asked++ }
}

/** The M3 Expressive medium slider's track. */
private val TRACK_WIDTH = 40.dp
private val TRACK_LENGTH = 176.dp
private val THUMB_LENGTH = 52.dp
private val THUMB_THICKNESS = 4.dp
internal val POPOUT_GAP = 8.dp
private val POPOUT_PADDING = 12.dp
private val ICON_SIZE = 24.dp
private const val OFF_TRACK_ALPHA = 0.38f

/** The share of the track the inset icon covers, from the bottom. */
private val ICON_FRACTION = TRACK_WIDTH / TRACK_LENGTH

/** The 5% stop [value] sits on, 0 to 20. */
internal fun popoutStop(value: Float): Int = (value.coerceIn(0f, 1f) * (POPOUT_STEPS + 1)).roundToInt()

/**
 * The muted or blacked-out state the icon inset on a popout's track toggles, which keeps the value. [offAction] and
 * [onAction] name the toggle for a screen reader.
 */
internal class PopoutToggle(val off: Boolean, val offAction: String, val onAction: String, val toggle: () -> Unit)

/**
 * What one HUD slider popout shows and sets: the [label] a screen reader and the tooltip use, the [icon] on the button
 * and inset on the track, and the [value] 0..1. [setValue] sets the value and leaves the [toggle]'s off state.
 */
internal class PopoutSlider(
    val label: String,
    val icon: ImageVector,
    val stateText: String,
    val value: Float,
    val setValue: (Float) -> Unit,
    val toggle: PopoutToggle,
)

/**
 * A toolbar button that opens a vertical slider growing up from it (`docs/brand.md`, HUD). The HUD stays up while
 * it is open.
 */
@Composable
internal fun PopoutButton(slider: PopoutSlider, controls: Controls, tooltips: Boolean, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var closedAt by remember { mutableLongStateOf(0L) }
    val button = remember { FocusRequester() }
    val returnFocus = rememberFocusReturn(button)
    // The value this effect ran with: reading the state in onDispose would see the next value instead.
    val counted = open
    DisposableEffect(counted) {
        if (counted) controls.popouts++
        onDispose { if (counted) controls.popouts-- }
    }
    Box {
        HudTooltip(slider.label, tooltips && !open) {
            IconButton(
                onClick = { if (nowMillis() - closedAt > REOPEN_GUARD_MILLIS) open = !open },
                modifier = modifier.focusRequester(button).size(MinTouch).semantics {
                    contentDescription = slider.label
                    stateDescription = slider.stateText
                },
            ) { HudIcon(slider.icon) }
        }
        if (open) {
            SliderPopout(slider) {
                open = false
                closedAt = nowMillis()
                // Focus comes back to this button rather than falling to the scene, where Select hides the HUD.
                returnFocus()
            }
        }
    }
}

/**
 * The popout over the button: closes on an outside tap, on Esc or Back, or after [POPOUT_IDLE_MILLIS] untouched. Focus
 * starts on the slider, so a remote's Up and Down adjust it at once.
 */
@Composable
private fun SliderPopout(slider: PopoutSlider, onClose: () -> Unit) {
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
                    .onPreviewKeyEvent {
                        touchedAt = nowMillis()
                        closesPopout(it, onClose)
                    }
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
                PopoutTrack(slider, Modifier.padding(POPOUT_PADDING)) { touchedAt = nowMillis() }
            }
        }
    }
}

/** Esc closes the popout; every other key only counts as a touch. */
internal fun closesPopout(event: KeyEvent, onClose: () -> Unit): Boolean {
    val esc = event.key == Key.Escape
    if (esc && event.type == KeyEventType.KeyDown) onClose()
    return esc
}

/**
 * The slider, with the icon inset at the bottom of its track: tapping the icon toggles [PopoutToggle.off], and moving
 * the slider leaves it. Off keeps the value and greys the track. A screen reader gets the one slider with the toggle
 * as its own action, and Select on a remote toggles.
 */
@Composable
private fun PopoutTrack(slider: PopoutSlider, modifier: Modifier, onTouch: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val focus = remember { FocusRequester() }
    val (state, onValueChange) = rememberPopoutState(slider, onTouch)
    LaunchedEffect(Unit) { focus.requestFocus() }
    val off = slider.toggle.off
    val toggle = {
        haptics.performHapticFeedback(if (off) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        slider.toggle.toggle()
        onTouch()
    }
    val currentToggle by rememberUpdatedState(toggle)
    Box(modifier) {
        PopoutSliderBar(
            state,
            onValueChange,
            off,
            toggle,
            Modifier.focusRequester(focus).semantics {
                contentDescription = slider.label
                stateDescription = slider.stateText
                customActions = listOf(
                    CustomAccessibilityAction(if (off) slider.toggle.onAction else slider.toggle.offAction) {
                        toggle()
                        true
                    },
                )
            },
        )
        val colors = MaterialTheme.colorScheme
        val covered = !off && state.coercedValueAsFraction > ICON_FRACTION
        Icon(
            slider.icon,
            contentDescription = null,
            tint = if (covered) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomCenter)
                .size(TRACK_WIDTH)
                .pointerInput(Unit) { detectTapGestures { currentToggle() } }
                .padding((TRACK_WIDTH - ICON_SIZE) / 2)
                .clearAndSetSemantics {},
        )
    }
}

/**
 * The slider's state on the 5% stops, following [PopoutSlider.value]: a move sets the value, with a tick on each stop
 * and a firmer one at the ends.
 */
@Composable
private fun rememberPopoutState(slider: PopoutSlider, onTouch: () -> Unit): Pair<SliderState, (Float) -> Unit> {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(slider)
    val state = remember { SliderState(value = slider.value, steps = POPOUT_STEPS) }
    LaunchedEffect(slider.value) {
        if (popoutStop(state.value) != popoutStop(slider.value)) state.value = slider.value
    }
    val onValueChange = { next: Float ->
        val stop = popoutStop(next)
        if (stop != popoutStop(current.value)) {
            val end = stop == 0 || stop == POPOUT_STEPS + 1
            haptics.performHapticFeedback(
                if (end) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentFrequentTick,
            )
        }
        state.value = next
        current.setValue(next)
        onTouch()
    }
    return state to onValueChange
}

/** The vertical M3 Expressive medium slider, higher upward, its track and handle greyed while [off]. */
@Composable
private fun PopoutSliderBar(
    state: SliderState,
    onValueChange: (Float) -> Unit,
    off: Boolean,
    toggle: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val greyed = MaterialTheme.colorScheme.onSurface.copy(alpha = OFF_TRACK_ALPHA)
    val colors = if (off) {
        SliderDefaults.colors(thumbColor = greyed, activeTrackColor = greyed, activeTickColor = greyed)
    } else {
        SliderDefaults.colors()
    }
    VerticalSlider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier.height(TRACK_LENGTH).onPreviewKeyEvent { selectToggles(it, toggle) },
        topToBottom = false,
        colors = colors,
        interactionSource = interactions,
        thumb = {
            SliderDefaults.Thumb(
                interactionSource = interactions,
                isVertical = true,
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

/** Select or Enter on the focused slider toggles off and on; the slider has no click of its own. */
private fun selectToggles(event: KeyEvent, toggle: () -> Unit): Boolean {
    val select = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
    if (select && event.type == KeyEventType.KeyDown) toggle()
    return select
}

/** Centers the popout above its anchor, kept inside the window. */
internal class AboveAnchor(private val gap: Int) : PopupPositionProvider {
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
