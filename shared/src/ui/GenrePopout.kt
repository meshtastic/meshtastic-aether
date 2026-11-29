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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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

private val LIST_WIDTH = 300.dp
private val ROW_MIN_HEIGHT = 56.dp
private val CHECK_SIZE = 24.dp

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
    val open = controls.genreListOpen
    var closedAt by remember { mutableLongStateOf(0L) }
    DisposableEffect(open) {
        if (open) controls.popouts++
        onDispose { if (open) controls.popouts-- }
    }
    // The HUD going away takes the list with it, so it does not come back open with the HUD.
    DisposableEffect(Unit) { onDispose { controls.genreListOpen = false } }
    Box {
        HudTooltip("Genre", tooltips && !open) {
            IconButton(
                onClick = {
                    if (nowMillis() - closedAt > REOPEN_GUARD_MILLIS) controls.genreListOpen = !open
                },
                modifier = modifier.size(MinTouch).semantics {
                    contentDescription = "Genre"
                    stateDescription = controls.genre.name
                },
            ) { HudIcon(HudIcons.Genre) }
        }
        if (open) {
            GenreList(controls) {
                controls.genreListOpen = false
                closedAt = nowMillis()
            }
        }
    }
}

/**
 * The list over the button: closes on a pick, an outside tap, Esc or Back, or after [POPOUT_IDLE_MILLIS] untouched.
 * Focus starts on the genre playing, so a remote's Up and Down move through the list and Select picks.
 */
@Composable
private fun GenreList(controls: Controls, onClose: () -> Unit) {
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
                    .width(LIST_WIDTH)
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
                GenreRows(controls.genres, controls.genre) {
                    controls.genre = it
                    onClose()
                }
            }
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
        for (g in finished) GenreRow(g, g.id == chosen.id, focus, onPick)
        if (experimental.isNotEmpty()) {
            if (finished.isNotEmpty()) HorizontalDivider(Modifier.padding(top = 4.dp))
            Text(
                "Experimental",
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (g in experimental) GenreRow(g, g.id == chosen.id, focus, onPick)
        }
    }
}

/** One genre: a check while it is chosen, its name, and its one-line description. */
@Composable
private fun GenreRow(genre: MusicGenre, selected: Boolean, focus: FocusRequester, onPick: (MusicGenre) -> Unit) {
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
                onPick(genre)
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
                genre.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) colors.onSecondaryContainer else colors.onSurface,
            )
            Text(genre.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}
