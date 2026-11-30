package org.meshtastic.aether

import org.meshtastic.aether.visual.AmbientVisual
import org.meshtastic.aether.visual.SceneVisual

/**
 * All built-in visuals registered with Aether, in display order, as [Genres] holds the music genres.
 * Adding a new visual module registers it here so the `--visual` flag, the tools and the picker see it.
 */
object Visuals {
    val default: SceneVisual = AmbientVisual

    val all: List<SceneVisual> = listOf(AmbientVisual)

    /** The visual a session starts on: [launch] (the `--visual` flag) when given, else the [saved] id, else default. */
    fun starting(launch: SceneVisual?, saved: String?): SceneVisual =
        launch ?: all.firstOrNull { it.id == saved } ?: default

    /** Looks up a visual by its CLI [id] (case-insensitive), or null when unknown. */
    fun byId(id: String): SceneVisual? = all.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    /** Human-readable list of valid visual ids for CLI error messages (for example `ambient or orbit`). */
    fun idList(): String = when (all.size) {
        0 -> ""
        1 -> all[0].id
        else -> all.dropLast(1).joinToString(", ") { it.id } + " or " + all.last().id
    }
}
