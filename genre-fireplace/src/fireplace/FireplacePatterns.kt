package org.meshtastic.aether.fireplace

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.NodeKind
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice
import kotlin.math.pow

/** Rates, bands and tables for [FireplaceComposer]. The fire keeps no tempo, key or form. */
internal object FireplacePatterns {
    /** Crackles a second on a quiet mesh, and how many more a busy one adds. */
    const val CRACKLE_RATE = 9.0
    const val CRACKLE_RATE_BUSY = 12.0

    /** A log settles in the grate every this many seconds, give or take [KNOCK_SPREAD_SECONDS]. */
    const val KNOCK_MEAN_SECONDS = 38.0
    const val KNOCK_SPREAD_SECONDS = 18.0

    /** Embers cool once every this many seconds, through `NodeFade`. */
    const val EMBER_COOL_SECONDS = 8.0
    const val MAX_EMBERS = 32

    /** Packets at one grid point before the rest spill to the next. */
    const val PACKETS_PER_POINT = 3

    /** The composer's loudness for a packet's own sound, before SNR scales it. */
    const val PACKET_VEL_SCALE = 1.3f
    const val BREATH_VEL_SCALE = 0.6f

    /** A text adds this many crackles after its sound. */
    val FLURRY_OFFSETS_MS = longArrayOf(70L, 150L, 240L)

    /** The burn level where the headline moves from low to steady, and from steady to roaring. */
    const val STEADY_FROM = 0.33
    const val ROARING_FROM = 0.66

    /** Wood: a weekday's key semitones stretch every band by this many octaves a semitone. */
    private const val SEMITONES_PER_OCTAVE_OF_WOOD = 24.0

    private const val BAND_HASH_SHIFT = 9

    // Band centres by class, in Hz, before the wood stretches them.
    private const val CLAP_LOW_HZ = 650.0
    private const val CLAP_HIGH_HZ = 4200.0
    private const val SNARE_LOW_HZ = 1000.0
    private const val SNARE_HIGH_HZ = 3500.0
    private const val PERC_LOW_HZ = 85.0
    private const val PERC_HIGH_HZ = 140.0
    private const val KICK_LOW_HZ = 60.0
    private const val KICK_HIGH_HZ = 120.0
    private const val OPEN_LOW_HZ = 4500.0
    private const val OPEN_HIGH_HZ = 7500.0
    private const val CLOSED_LOW_HZ = 4000.0
    private const val CLOSED_HIGH_HZ = 8000.0
    private const val DRAUGHT_HZ = 400.0

    // Seconds a class holds a note for.
    private const val KICK_SECONDS = 0.3
    private const val PERC_SECONDS = 0.22
    private const val OPEN_SECONDS = 0.6
    private const val DRAUGHT_SECONDS = 1.5
    private const val SNARE_SECONDS = 0.1
    private const val SNAP_SECONDS = 0.05

    /** The class each kind of node sounds as; the hardware model picks the member, the node number the band centre. */
    fun family(kind: NodeKind): List<Voice> = when (kind) {
        NodeKind.Router -> listOf(Voice.Kick, Voice.Perc)
        NodeKind.Repeater -> listOf(Voice.Perc, Voice.Snare)
        NodeKind.Tracker -> listOf(Voice.HiHatClosed, Voice.Clap)
        NodeKind.Sensor -> listOf(Voice.HiHatOpen, Voice.HiHatClosed)
        NodeKind.Base -> listOf(Voice.Perc, Voice.Clap)
        NodeKind.Client -> listOf(Voice.Clap, Voice.Snare, Voice.HiHatOpen)
    }

    private fun bandLow(voice: Voice): Double = when (voice) {
        Voice.Clap -> CLAP_LOW_HZ
        Voice.Snare -> SNARE_LOW_HZ
        Voice.Perc -> PERC_LOW_HZ
        Voice.Kick -> KICK_LOW_HZ
        Voice.HiHatOpen -> OPEN_LOW_HZ
        Voice.HiHatClosed -> CLOSED_LOW_HZ
        else -> DRAUGHT_HZ
    }

    private fun bandHigh(voice: Voice): Double = when (voice) {
        Voice.Clap -> CLAP_HIGH_HZ
        Voice.Snare -> SNARE_HIGH_HZ
        Voice.Perc -> PERC_HIGH_HZ
        Voice.Kick -> KICK_HIGH_HZ
        Voice.HiHatOpen -> OPEN_HIGH_HZ
        Voice.HiHatClosed -> CLOSED_HIGH_HZ
        else -> DRAUGHT_HZ
    }

    /** [wood] for the weekday key's [rootSemitones]. */
    fun woodFor(rootSemitones: Double): Double = 2.0.pow(rootSemitones / SEMITONES_PER_OCTAVE_OF_WOOD)

    /** The band centre of [node] on [voice], which [wood] stretches. */
    fun bandHz(voice: Voice, node: Long, wood: Double): Double {
        val u = Rng.unitDouble(Rng.mix(node) ushr BAND_HASH_SHIFT)
        val lo = bandLow(voice)
        return lo * (bandHigh(voice) / lo).pow(u) * wood
    }

    /** How long [voice] holds a note for, in seconds: the synth shapes its own tail. */
    fun seconds(voice: Voice): Double = when (voice) {
        Voice.Kick -> KICK_SECONDS
        Voice.Perc -> PERC_SECONDS
        Voice.HiHatOpen -> OPEN_SECONDS
        Voice.Breath -> DRAUGHT_SECONDS
        Voice.Snare -> SNARE_SECONDS
        else -> SNAP_SECONDS
    }

    /** How much of the mesh's activity burns, 0..1. */
    fun burn(mood: MoodSnapshot): Double = (mood.density * mood.activityConfidence).coerceIn(0.0, 1.0)

    /** Crackles a second: a busier mesh makes a livelier fire. */
    fun crackleRate(mood: MoodSnapshot): Double = CRACKLE_RATE + CRACKLE_RATE_BUSY * burn(mood)

    fun headline(burn: Double): String = when {
        burn >= ROARING_FROM -> "Roaring fire"
        burn >= STEADY_FROM -> "Steady fire"
        else -> "Low fire"
    }

    /** Encrypted packets are breaths: heard, not read. Here they are the draught. */
    fun isBreath(kind: PacketKind): Boolean = kind == PacketKind.Encrypted
}
