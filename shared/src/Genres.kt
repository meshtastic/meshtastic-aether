package org.meshtastic.aether

import org.meshtastic.aether.ambient.AmbientGenre
import org.meshtastic.aether.dub.DubGenre
import org.meshtastic.aether.fireplace.FireplaceGenre
import org.meshtastic.aether.holiday.HolidayGenre
import org.meshtastic.aether.house.HouseGenre
import org.meshtastic.aether.lofi.LofiGenre
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.trance.TranceGenre

/**
 * All built-in music genres registered with Aether, in display order.
 * Adding a new genre module registers it here so CLI flags, headless mode, tools, and future UI pickers see it.
 */
object Genres {
    val default: MusicGenre = AmbientGenre

    val all: List<MusicGenre> = listOf(
        AmbientGenre,
        DubGenre,
        TranceGenre,
        HouseGenre,
        LofiGenre,
        HolidayGenre,
        FireplaceGenre,
    )

    /**
     * The genre a session starts on: [launch] (the `--genre` flag) when given, else the [saved] id when it is still a
     * genre, else the default.
     */
    fun starting(launch: MusicGenre?, saved: String?): MusicGenre =
        launch ?: all.firstOrNull { it.id == saved } ?: default

    /** Looks up a genre by its CLI [id] (case-insensitive), or null when unknown. */
    fun byId(id: String): MusicGenre? = all.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    /** Human-readable list of valid genre ids for CLI error messages (for example `ambient or dub`). */
    fun idList(): String = when (all.size) {
        0 -> ""
        1 -> all[0].id
        else -> all.dropLast(1).joinToString(", ") { it.id } + " or " + all.last().id
    }
}
