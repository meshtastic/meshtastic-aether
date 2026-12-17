package org.meshtastic.aether.music

/**
 * The timbres synths build: the ambient voice palette followed by drum and electronic synth voices for rhythmic genres.
 * Percussion voices carry a General MIDI drum key ([gmDrumKey]) so MIDI outputs can route them to a drum channel
 * (10 in plain mode, 16 outside the MPE zone).
 */
enum class Voice(val gmDrumKey: Int? = null) {
    Bell,
    Mallet,
    Pluck,
    Breath,
    Pad,
    Drone,
    Shimmer,
    Marimba,
    Vibes,
    Kalimba,
    Glass,
    Harp,
    Gong,
    Bowed,
    Choir,
    Sub,
    Kick(gmDrumKey = 36),
    Snare(gmDrumKey = 38),
    Clap(gmDrumKey = 39),
    HiHatClosed(gmDrumKey = 42),
    HiHatOpen(gmDrumKey = 46),
    Perc(gmDrumKey = 37),
    Acid,
    Stab,
    ;

    /** True for drum and percussion voices that carry a fixed General MIDI drum key rather than a melodic pitch. */
    val isPercussion: Boolean get() = gmDrumKey != null
}

/** One sounding note. [atFrame] is in the audio sample counter, the app's single clock. */
data class NoteEvent(
    val atFrame: Long,
    val voice: Voice,
    val pitchHz: Double,
    val velocity: Float,
    val pan: Float,
    val reverbSend: Float,
    val durationFrames: Long,
    val brightness: Float,
    /** The mesh node this note stands for (ornaments, echoes, memory notes), null for the bed. */
    val node: Long? = null,
    /**
     * Where the note sits around the listener for surround output: radians clockwise from north (front), so east is
     * pi/2 and south pi. NaN, as for the bed and for nodes with no position, places it by [pan] on the front stage.
     * Stereo ignores it: [pan] is already the east-west part of the same bearing.
     */
    val azimuth: Float = Float.NaN,
)

/** Global sound character, changed slowly. All fields 0..1 except [rootHz]. */
data class Texture(
    val rootHz: Double,
    val brightness: Float,
    val reverbSize: Float,
    val reverbWet: Float,
    val detune: Float,
    val shimmer: Float,
    val noise: Float,
    val layerLevels: Map<Voice, Float>,
)

sealed interface ControlEvent {
    val atFrame: Long

    data class SetTexture(override val atFrame: Long, val texture: Texture) : ControlEvent

    /**
     * The beat runs at [bpm] from [atFrame], which falls on a beat (a step-sequenced genre sends one when its grid
     * starts and at each bar its tempo changes); MIDI outputs carry it as a tempo and a clock. Ambient sends none.
     */
    data class SetTempo(override val atFrame: Long, val bpm: Double) : ControlEvent {
        init {
            require(bpm > 0.0 && bpm.isFinite()) { "a tempo is a positive number of beats a minute: $bpm" }
        }
    }
}

data class ComposerOutput(val notes: List<NoteEvent>, val controls: List<ControlEvent>)

/** The seam a MIDI/OSC output would implement; the synth is the one implementation now. */
interface NoteSink {
    fun schedule(output: ComposerOutput)
}

/**
 * Wall-clock view the composer needs; [dayOfWeek] is 1 = Monday .. 7 = Sunday. Built by the app from the platform
 * UTC offset.
 */
data class LocalMoment(val dayOfWeek: Int, val minuteOfDay: Int, val epochMillis: Long)
