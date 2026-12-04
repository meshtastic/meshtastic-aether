package org.meshtastic.aether

import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.visual.AmbientVisual
import org.meshtastic.aether.visual.ConstellationVisual
import org.meshtastic.aether.visual.ContourVisual
import org.meshtastic.aether.visual.FireplaceVisual
import org.meshtastic.aether.visual.HolidayVisual
import org.meshtastic.aether.visual.SceneVisual
import org.meshtastic.aether.visual.StrandsVisual

/**
 * All built-in visuals registered with Aether, in display order, as [Genres] holds the music genres.
 * Adding a new visual module registers it here so the `--visual` flag, the tools and the picker see it.
 */
object Visuals {
    val default: SceneVisual = AmbientVisual

    val all: List<SceneVisual> = listOf(
        AmbientVisual,
        ConstellationVisual,
        ContourVisual,
        StrandsVisual,
        HolidayVisual,
        FireplaceVisual,
    )

    /** The visuals the picker offers: every one but the drafts, which only `--visual` and the tools reach. */
    val listed: List<SceneVisual> get() = all.filterNot { it.experimental }

    /**
     * The visual a session starts on: [launch] (the `--visual` flag) when given, else the [saved] pick, else the one
     * that matches [genre].
     */
    fun starting(launch: SceneVisual?, saved: String?, genre: MusicGenre): SceneVisual =
        launch ?: pinned(saved) ?: matching(genre)

    /** The visual the viewer pinned by its saved id; null when they left it on Match genre or it is gone. */
    fun pinned(saved: String?): SceneVisual? = listed.firstOrNull { it.id == saved }

    /** The visual Match genre draws for [genre]: its suggestion when this build has it, else the default. */
    fun matching(genre: MusicGenre): SceneVisual = genre.suggestedVisual?.let(::byId) ?: default

    /** Looks up a visual by its CLI [id] (case-insensitive), or null when unknown. */
    fun byId(id: String): SceneVisual? = all.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    /** Human-readable list of valid visual ids for CLI error messages (for example `ambient or orbit`). */
    fun idList(): String = when (all.size) {
        0 -> ""
        1 -> all[0].id
        else -> all.dropLast(1).joinToString(", ") { it.id } + " or " + all.last().id
    }
}
