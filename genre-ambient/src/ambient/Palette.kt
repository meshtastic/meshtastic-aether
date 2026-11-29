package org.meshtastic.aether.ambient

import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.NodeTimbre
import org.meshtastic.aether.music.Voice
/** Instrument families: a node's role picks one, its hardware model picks the voice inside it. */
enum class Family(val voices: List<Voice>) {
    /** Router and router-late: the low, sustained voices. */
    Low(listOf(Voice.Sub, Voice.Drone, Voice.Gong)),

    /** Repeater: struck metal and glass. */
    Ringing(listOf(Voice.Vibes, Voice.Glass)),

    /** Tracker and TAK: plucked and thumbed strings. */
    Plucked(listOf(Voice.Harp, Voice.Pluck, Voice.Kalimba)),

    /** Sensor: clear, small timbres. */
    Sensor(listOf(Voice.Glass, Voice.Kalimba, Voice.Bell)),

    /** Client-base, the fixed node that relays for its favorites: held, sung voices. */
    Base(listOf(Voice.Choir, Voice.Bowed)),

    /** Client, client-mute, client-hidden and any unknown role. */
    Client(listOf(Voice.Marimba, Voice.Bell, Voice.Mallet, Voice.Bowed)),
}

/**
 * Which timbre a node plays: role (as the proto spells it) picks the [Family], the hardware model hash picks the
 * voice. The mapping itself is [NodeTimbre], shared with the other genres.
 */
object Palette {
    fun family(role: String?): Family = when (NodeTimbre.kindOf(role)) {
        NodeKind.Router -> Family.Low
        NodeKind.Repeater -> Family.Ringing
        NodeKind.Tracker -> Family.Plucked
        NodeKind.Sensor -> Family.Sensor
        NodeKind.Base -> Family.Base
        NodeKind.Client -> Family.Client
    }

    /**
     * The voice for a packet from [node]: the same (role, hardware, node) always gives the same voice. With no hardware
     * model (or UNSET) the node number's hash picks inside the family.
     */
    fun voiceFor(role: String?, hardware: String?, node: Long): Voice =
        NodeTimbre.pick(family(role).voices, hardware, node)
}
