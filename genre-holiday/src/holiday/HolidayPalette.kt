package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice

/** Jazz trio & winter instrument families: a node's role picks a family, its hardware picks the voice within it. */
enum class HolidayFamily(val voices: List<Voice>) {
    /** Router and router-late: warm upright bass and deep resonant low piano. */
    Bass(listOf(Voice.Sub, Voice.Drone, Voice.Gong)),

    /** Repeater: cool-jazz vibraphone and warm celesta bells. */
    Vibes(listOf(Voice.Vibes, Voice.Bell, Voice.Glass)),

    /** Tracker and TAK: plucked jazz guitar, harp and kalimba. */
    Plucked(listOf(Voice.Pluck, Voice.Harp, Voice.Kalimba)),

    /** Sensor: delicate celesta chimes and music-box accents. */
    Chimes(listOf(Voice.Bell, Voice.Glass, Voice.Kalimba)),

    /** Client-base: warm jazz piano comping chords and soft vocal hum. */
    Comping(listOf(Voice.Stab, Voice.Pad, Voice.Choir)),

    /** Client and any unknown role: acoustic jazz piano, vibraphone, celesta and plucked guitar. */
    Trio(listOf(Voice.Mallet, Voice.Vibes, Voice.Bell, Voice.Pluck)),
}

/** Maps a node's role and hardware model to a winter jazz voice through shared [NodeTimbre]. */
object HolidayPalette {
    fun family(role: String?): HolidayFamily = when (NodeTimbre.kindOf(role)) {
        NodeKind.Router -> HolidayFamily.Bass
        NodeKind.Repeater -> HolidayFamily.Vibes
        NodeKind.Tracker -> HolidayFamily.Plucked
        NodeKind.Sensor -> HolidayFamily.Chimes
        NodeKind.Base -> HolidayFamily.Comping
        NodeKind.Client -> HolidayFamily.Trio
    }

    fun voiceFor(role: String?, hardware: String?, node: Long): Voice =
        NodeTimbre.pick(family(role).voices, hardware, node)
}
