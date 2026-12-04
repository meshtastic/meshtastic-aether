package org.meshtastic.aether.fireplace

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice

private const val MILLIS_PER_SECOND = 1000L
private const val TEX_BRIGHT_BASE = 0.2
private const val TEX_BRIGHT_DAY = 0.6
private const val TEX_BRIGHT_EMBERS = 0.15
private const val TEX_WET_BASE = 0.3
private const val TEX_WET_TENSION = 0.3
private const val TEX_SIZE = 0.5f
private const val TEX_NOISE_BASE = 0.4
private const val TEX_NOISE_BUSY = 0.5

/** Below this day brightness the bed dims, fully by [NIGHT_FULL]. */
private const val NIGHT_FROM = 0.4
private const val NIGHT_FULL = 0.1

/** Night takes the bed down 3 dB. */
private const val NIGHT_DIM = 0.7079458f

private const val FLURRY_VEL = 0.7f

/**
 * The bed's level rides on the texture's Drone layer: the fire plays no drone, so the layer is free to carry the
 * night dim to [FireSynth].
 */
internal val BED_LEVEL_VOICE = Voice.Drone

/** Writes the notes of [FireplaceComposer]: the hearth's crackles and knocks, and a packet's sound. */
internal class FireplaceEmitter(private val nodes: NodeRegistry, rng: Rng, private val sampleRate: Int) {
    /** The fire under everything; a text spits through it too. */
    val hearth = FireplaceHearth(rng, sampleRate)

    /**
     * A packet is the fire's sound for its node at [at] in the hearth's wood, or a draught when encrypted; a text's
     * flurry keeps only the crackles that fall within [leftMs] of the packet's TTL.
     */
    fun emitPacket(at: Long, e: MeshEvent.PacketHeard, voice: Voice, leftMs: Long, notes: MutableList<NoteEvent>) {
        val breath = voice == Voice.Breath
        val scale = if (breath) FireplacePatterns.BREATH_VEL_SCALE else FireplacePatterns.PACKET_VEL_SCALE
        val vel = Ornaments.velocityFor(e.snr) * scale
        val pan = nodes.panOf(e.from)
        val azimuth = nodes.azimuthOf(e.from)
        val send = Ornaments.reverbSendFor(e.hopsTaken, e.viaMqtt)
        val bright = Ornaments.brightnessFor(e.kind, e.hopsTaken, e.viaMqtt)
        val frames = (FireplacePatterns.seconds(voice) * sampleRate).toLong()
        val pitch = FireplacePatterns.bandHz(voice, e.from, hearth.woodTarget)
        notes += NoteEvent(at, voice, pitch, vel, pan, send, frames, bright, e.from, azimuth)
        if (breath || e.kind != PacketKind.Text) return
        for (offsetMs in FireplacePatterns.FLURRY_OFFSETS_MS) {
            if (offsetMs > leftMs) break
            val flurryAt = at + offsetMs * sampleRate / MILLIS_PER_SECOND
            notes += hearth.crackle(flurryAt, e.from, pan, azimuth, velocityScale = FLURRY_VEL)
        }
    }

    /** Whether night dims the bed, as the bed level 0.708..1. */
    private fun bedLevel(day: DayState): Float {
        val dark = ((NIGHT_FROM - day.brightness) / (NIGHT_FROM - NIGHT_FULL)).coerceIn(0.0, 1.0).toFloat()
        return 1f - (1f - NIGHT_DIM) * dark
    }

    /** The texture: the hour's brightness and the mesh's busyness set the bed, the embers warm it. */
    fun buildTexture(at: Long, day: DayState, mood: MoodSnapshot, emberShare: Double): ControlTexture {
        val busy = FireplacePatterns.burn(mood)
        val bright = TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * day.brightness * (1 - TEX_BRIGHT_EMBERS) +
            TEX_BRIGHT_EMBERS * emberShare
        val wet = TEX_WET_BASE + TEX_WET_TENSION * mood.tension
        val noise = TEX_NOISE_BASE + TEX_NOISE_BUSY * busy
        return ControlTexture(
            at,
            Texture(
                rootHz = day.rootHz,
                brightness = bright.coerceIn(0.0, 1.0).toFloat(),
                reverbSize = TEX_SIZE,
                reverbWet = wet.coerceIn(0.0, 1.0).toFloat(),
                detune = mood.tension.coerceIn(0.0, 1.0).toFloat(),
                shimmer = 0f,
                noise = noise.coerceIn(0.0, 1.0).toFloat(),
                layerLevels = mapOf(BED_LEVEL_VOICE to bedLevel(day)),
            ),
        )
    }

    /** A texture and the frame it takes hold at. */
    class ControlTexture(val at: Long, val texture: Texture)

    /** The age a packet reaches by [at], given the clock now: how long it has waited to sound, in milliseconds. */
    fun ageMillis(e: MeshEvent.PacketHeard, nowMillis: Long, nowFrame: Long, at: Long): Long =
        nowMillis - e.atMillis + (at - nowFrame) * MILLIS_PER_SECOND / sampleRate
}
