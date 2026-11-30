package org.meshtastic.aether

import org.meshtastic.aether.ambient.AmbientGenre
import org.meshtastic.aether.dub.DubGenre
import org.meshtastic.aether.house.HouseGenre
import org.meshtastic.aether.lofi.LofiGenre
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.trance.TranceGenre
import org.meshtastic.aether.update.BuildInfo
import org.meshtastic.aether.update.Channel

/**
 * All built-in music genres registered with Aether, in display order.
 * Adding a new genre module registers it here so CLI flags, headless mode, tools, and future UI pickers see it.
 */
object Genres {
    val default: MusicGenre = AmbientGenre

    val all: List<MusicGenre> = listOf(AmbientGenre, DubGenre, TranceGenre, HouseGenre, LofiGenre)

    /** What the genre list offers: every genre, less the experimental ones when [experimental] is false. */
    fun listed(experimental: Boolean): List<MusicGenre> = if (experimental) all else all.filterNot { it.experimental }

    /** What this build's genre list offers: a release leaves experimental genres out, a snapshot or local build not. */
    val listedHere: List<MusicGenre> get() = listed(BuildInfo.CHANNEL != Channel.RELEASE)

    /**
     * The genre a session starts on: [launch] (the `--genre` flag) when given, else the [saved] id when this build
     * lists it, else the default.
     */
    fun starting(launch: MusicGenre?, saved: String?, listed: List<MusicGenre> = listedHere): MusicGenre =
        launch ?: listed.firstOrNull { it.id == saved } ?: default

    /** Looks up a genre by its CLI [id] (case-insensitive), or null when unknown. */
    fun byId(id: String): MusicGenre? = all.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    /** Human-readable list of valid genre ids for CLI error messages (for example `ambient or dub`). */
    fun idList(): String = when (all.size) {
        0 -> ""
        1 -> all[0].id
        else -> all.dropLast(1).joinToString(", ") { it.id } + " or " + all.last().id
    }
}
