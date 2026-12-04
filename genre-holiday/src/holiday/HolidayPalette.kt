package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/**
 * Winter instrument families for the nodes: a node's role picks a family, its hardware picks the voice within it. None
 * holds the trio's own piano or bass, so a node is heard beside the band and never as a stray note of it.
 */
enum class HolidayFamily(val voices: List<Voice>) {
    /** Router and router-late: a deep struck gong, low vibraphone and glass. */
    Gongs(listOf(Voice.Gong, Voice.Vibes, Voice.Glass)),

    /** Repeater: cool-jazz vibraphone and warm celesta bells. */
    Vibes(listOf(Voice.Vibes, Voice.Bell, Voice.Glass)),

    /** Tracker and TAK: plucked jazz guitar, harp and kalimba. */
    Plucked(listOf(Voice.Pluck, Voice.Harp, Voice.Kalimba)),

    /** Sensor: delicate celesta chimes and music-box accents. */
    Chimes(listOf(Voice.Bell, Voice.Glass, Voice.Kalimba)),

    /** Client-base: harp, plucked guitar and vibraphone. */
    Strings(listOf(Voice.Harp, Voice.Pluck, Voice.Vibes)),

    /** Client and any unknown role: vibraphone, celesta and plucked guitar. */
    Trio(listOf(Voice.Vibes, Voice.Bell, Voice.Pluck)),
}

/** Maps a node's role and hardware model to a winter jazz voice through shared [NodeTimbre]. */
object HolidayPalette {
    fun family(role: String?): HolidayFamily = when (NodeTimbre.kindOf(role)) {
        NodeKind.Router -> HolidayFamily.Gongs
        NodeKind.Repeater -> HolidayFamily.Vibes
        NodeKind.Tracker -> HolidayFamily.Plucked
        NodeKind.Sensor -> HolidayFamily.Chimes
        NodeKind.Base -> HolidayFamily.Strings
        NodeKind.Client -> HolidayFamily.Trio
    }

    fun voiceFor(role: String?, hardware: String?, node: Long): Voice =
        NodeTimbre.pick(family(role).voices, hardware, node)
}
