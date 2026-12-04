@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import org.meshtastic.aether.music.MusicGenre
import kotlin.math.roundToInt

private val LIST_WIDTH = 300.dp
private val ROW_MIN_HEIGHT = 56.dp
private val CHECK_SIZE = 24.dp

/** A list closes after this long untouched: longer than a slider's, to read every description from across a room. */
internal const val PICKER_IDLE_MILLIS = 10_000L

/** The genres in the order the list shows them: the finished ones, then the experimental ones under their heading. */
internal fun genreListOrder(genres: List<MusicGenre>): Pair<List<MusicGenre>, List<MusicGenre>> =
    genres.partition { !it.experimental }

/**
 * The genre as one toolbar button that opens the genre list above it (`docs/brand.md`, HUD); shown only while there
 * is a choice to offer. Picking a genre closes the list, and the engine fades to it.
 */
@Composable
internal fun GenreButton(controls: Controls, tooltips: Boolean, modifier: Modifier = Modifier) {
    if (!controls.choosesGenre) return
    PickerButton(
        "Genre",
        HudIcons.Genre,
        controls.genre.name,
        controls,
        tooltips,
        controls.genreListOpen,
        { controls.genreListOpen = it },
        modifier,
    ) { close ->
        GenreRows(controls.genres, controls.genre) {
            controls.genre = it
            close()
        }
    }
}

/**
 * A list over its HUD button, shared by the genre and visual lists: closes on an outside tap, Esc or Back, or after
 * [PICKER_IDLE_MILLIS] untouched, and [content] closes it on a pick. Focus starts on the row chosen, so a remote's Up
 * and Down move through the list and Select picks. A list taller than [spaceAbove], the pixels above its button,
 * scrolls, and the focused row scrolls into view; a button too near the top for that gets half the window.
 */
@Composable
internal fun PickerPopout(onClose: () -> Unit, spaceAbove: Int, content: @Composable () -> Unit) {
    var touchedAt by remember { mutableLongStateOf(nowMillis()) }
    LaunchedEffect(touchedAt) {
        delay(PICKER_IDLE_MILLIS)
        onClose()
    }
    val density = LocalDensity.current
    val gap = with(density) { POPOUT_GAP.roundToPx() }
    val window = LocalWindowInfo.current.containerSize.height
    val maxHeight = with(density) { maxOf(spaceAbove - 2 * gap, window / 2).toDp() }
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
                    .width(LIST_WIDTH)
                    .heightIn(max = maxHeight)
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
            ) { Box(Modifier.verticalScroll(rememberScrollState())) { content() } }
        }
    }
}

/**
 * A HUD button that opens a [PickerPopout] above it: [open] and [setOpen] hold whether it is open, and it counts as a
 * popout while it is, so the HUD stays. The HUD going away takes the list with it, so it does not come back open.
 */
@Suppress("LongParameterList")
@Composable
internal fun PickerButton(
    label: String,
    icon: ImageVector,
    state: String,
    controls: Controls,
    tooltips: Boolean,
    open: Boolean,
    setOpen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    list: @Composable (close: () -> Unit) -> Unit,
) {
    var closedAt by remember { mutableLongStateOf(0L) }
    var buttonTop by remember { mutableIntStateOf(0) }
    val button = remember { FocusRequester() }
    val returnFocus = rememberFocusReturn(button)
    DisposableEffect(open) {
        if (open) controls.popouts++
        onDispose { if (open) controls.popouts-- }
    }
    DisposableEffect(Unit) { onDispose { setOpen(false) } }
    Box(Modifier.onGloballyPositioned { buttonTop = it.positionInWindow().y.roundToInt() }) {
        HudTooltip(label, tooltips && !open) {
            IconButton(
                onClick = { if (nowMillis() - closedAt > REOPEN_GUARD_MILLIS) setOpen(!open) },
                modifier = modifier.focusRequester(button).size(MinTouch).semantics {
                    contentDescription = label
                    stateDescription = state
                },
            ) { HudIcon(icon) }
        }
        if (open) {
            val close: () -> Unit = {
                setOpen(false)
                closedAt = nowMillis()
                // Focus comes back to this button rather than falling to the scene, where Select hides the HUD.
                returnFocus()
            }
            PickerPopout(close, buttonTop) { list(close) }
        }
    }
}

/** The finished genres, then the experimental ones under a quiet heading; one selectable group. */
@Composable
internal fun GenreRows(genres: List<MusicGenre>, chosen: MusicGenre, onPick: (MusicGenre) -> Unit) {
    val (finished, experimental) = genreListOrder(genres)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.padding(vertical = 8.dp).selectableGroup()) {
        for (g in finished) PickerRow(g.name, g.description, g.id == chosen.id, focus) { onPick(g) }
        if (experimental.isNotEmpty()) {
            if (finished.isNotEmpty()) HorizontalDivider(Modifier.padding(top = 4.dp))
            Text(
                "Experimental",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (g in experimental) PickerRow(g.name, g.description, g.id == chosen.id, focus) { onPick(g) }
        }
    }
}

/** One choice in a picker list: a check while it is chosen, its name, and its one-line description. */
@Composable
internal fun PickerRow(
    name: String,
    description: String,
    selected: Boolean,
    focus: FocusRequester,
    onPick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_MIN_HEIGHT)
            .then(if (selected) Modifier.focusRequester(focus) else Modifier)
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onPick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(CHECK_SIZE)) {
            if (selected) Icon(HudIcons.Check, contentDescription = null, tint = colors.primary)
        }
        Column {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
            )
            Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}
