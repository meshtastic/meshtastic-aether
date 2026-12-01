package org.meshtastic.aether.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.meshtastic.aether.Genres
import org.meshtastic.aether.Visuals
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.visual.SceneVisual

/**
 * The genre and visual the viewer picked for a session. The session holds them, so the HUD's lists and the system media
 * controls change the same picks, with or without a window.
 */
@Stable
internal class Picks(genre: MusicGenre = Genres.default, pinnedVisual: SceneVisual? = null) {
    /** The genre chosen; the engine fades to it and the saved setting follows. */
    var genre by mutableStateOf(genre)

    /** The visual the viewer picked by hand, which stays until changed; null is Match genre. Saved as it changes. */
    var pinnedVisual by mutableStateOf(pinnedVisual)

    /** The visual drawn: the pinned one, else the one that matches the [genre]; the engine hands the scene to it. */
    val visual: SceneVisual get() = pinnedVisual ?: Visuals.matching(genre)

    /** Moves to the genre after this one in [genres], wrapping around. */
    fun nextGenre(genres: List<MusicGenre> = Genres.all) {
        genre = following(genres, genre) ?: return
    }

    /**
     * Pins the visual after the one drawn in [visuals], wrapping around; from a visual not in the list, the first.
     */
    fun nextVisual(visuals: List<SceneVisual> = Visuals.listed) {
        pinnedVisual = following(visuals, visual) ?: return
    }
}

/** The item after [current] in [items], wrapping around; the first when [current] is not there; null when empty. */
private fun <T> following(items: List<T>, current: T): T? =
    if (items.isEmpty()) null else items[(items.indexOf(current) + 1) % items.size]
