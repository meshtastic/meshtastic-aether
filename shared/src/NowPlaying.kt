package org.meshtastic.aether

import org.meshtastic.aether.ui.Picks
import org.meshtastic.aether.ui.Transport
import org.meshtastic.aether.ui.nodeCount

/**
 * What the system media controls show for a running session: a TV remote's Now Playing card, a phone's media controls
 * and the playback notification. The piece is endless, so it has no duration.
 */
data class NowPlaying(
    /** The genre playing, for example `Ambient`. */
    val title: String,
    /** The visual, where the mesh comes from and the nodes heard: `Constellation · MQTT · 38 nodes heard`. */
    val subtitle: String,
)

/** The [NowPlaying] for a session drawing [picks] over [transport] (null for the replay) with [nodes] heard. */
internal fun nowPlaying(picks: Picks, transport: Transport?, nodes: Int): NowPlaying = NowPlaying(
    title = picks.genre.name,
    subtitle = listOfNotNull(picks.visual.name, transport?.let(::sourceName), "${nodeCount(nodes)} heard")
        .joinToString(" · "),
)

/** The transport as Now Playing names it: Demo Mode by its full name, so it never reads as a live mesh. */
private fun sourceName(transport: Transport): String =
    if (transport == Transport.Demo) "Demo Mode" else transport.label
