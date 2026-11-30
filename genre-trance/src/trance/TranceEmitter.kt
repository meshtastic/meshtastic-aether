package org.meshtastic.aether.trance

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.StepGrid
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice

private const val MILLIS_PER_SECOND = 1000L
private const val MAX_PACKET_HITS_PER_STEP = 3
private const val OFFBEAT = 2
private const val BACKBEAT_BEATS = 2
private const val ROLL_EIGHTHS = 2

private const val KICK_HZ = 50.0
private const val KICK_VEL = 0.9f
private const val KICK_BRIGHT = 0.5f
private const val KICK_GATE_STEPS = 1.5

private const val BASS_VEL = 0.55f
private const val BASS_BRIGHT = 0.3f
private const val BASS_GATE_STEPS = 1.2

private const val HAT_HZ = 8200.0
private const val HAT_VEL = 0.32f
private const val CLAP_HZ = 1200.0
private const val CLAP_VEL = 0.45f
private const val ROLL_VEL_FLOOR = 0.12f
private const val ROLL_VEL_SPAN = 0.55f
private const val SNARE_HZ = 190.0

private const val PAD_VEL = 0.24f
private const val PAD_VEL_BREAKDOWN = 0.32f
private const val PAD_SEND = 0.6f
private const val PAD_BRIGHT_BASE = 0.35f
private const val PAD_BRIGHT_DAY = 0.3f
private const val SUB_VEL = 0.3f

private const val ARP_VEL_FLOOR = 0.15f
private const val ARP_VEL_SPAN = 0.5f
private const val ARP_BRIGHT_FLOOR = 0.35f
private const val ARP_BRIGHT_SPAN = 0.45f
private const val PACKET_VEL_SCALE = 0.85f
private const val BREATH_VEL_SCALE = 0.6f
private const val PACKET_BRIGHT_LIFT = 0.15f
private const val MIN_BRIGHT = 0.15f

/** Dotted 8ths, the classic trance echo. */
private const val ECHO_STEPS = 3
private const val ECHO_VEL_DECAY = 0.5f
private const val ECHO_SEND_LIFT = 0.15f

private const val TEX_BRIGHT_BASE = 0.4
private const val TEX_BRIGHT_DAY = 0.25
private const val TEX_BRIGHT_DENSITY = 0.15
private const val TEX_BRIGHT_BREAKDOWN = 0.15
private const val TEX_BRIGHT_ROLL = 0.35
private const val TEX_WET_BASE = 0.35
private const val TEX_WET_BREAKDOWN = 0.2
private const val TEX_WET_TENSION = 0.1
private const val TEX_SIZE_BASE = 0.45
private const val TEX_SIZE_NIGHT = 0.25
private const val TEX_SIZE_BREAKDOWN = 0.2
private const val TEX_DETUNE_BASE = 0.55f
private const val TEX_DETUNE_TENSION = 0.3f
private const val TEX_NOISE = 0.04f
private const val PAD_LAYER = 0.8f

private const val HAT_GATE_STEPS = 1.0
private const val CLAP_GATE_STEPS = 1.0
private const val ROLL_GATE_STEPS = 0.6
private const val PLUCK_GATE_STEPS = 1.0
private const val BELL_GATE_STEPS = 3.0
private const val GLASS_GATE_STEPS = 2.0
private const val STAB_GATE_STEPS = 1.5
private const val BREATH_GATE_STEPS = 6.0
private const val PLUCK_SEND = 0.45f
private const val BELL_SEND = 0.6f
private const val STAB_SEND = 0.55f
private const val BREATH_SEND = 0.6f
private const val HAT_SEND = 0.12f
private const val CLAP_SEND = 0.3f
private const val DRY_SEND = 0.03f

/** Musical state for one 16th step. */
internal data class TranceStep(
    val at: Long,
    val step: Int,
    val bar: Int,
    val stepFrames: Double,
    val keyHz: Double,
    val chord: Chord,
    val dayBrightness: Double,
    /** The grid the step is on, for rolling a burst of packets over the steps after it. */
    val grid: StepGrid,
    /** Kick, bass, hats and clap play; false in a breakdown. */
    val drive: Boolean,
    /** The last bar of a breakdown that leads back into the drive: a snare roll and a rising filter. */
    val roll: Boolean,
)

/** Pitch for [voice] on chord [role] of [s]'s chord, [octave] octaves up for melodic voices; drums ignore both. */
private fun hz(voice: Voice, s: TranceStep, role: Int, octave: Int = 0): Double {
    val up = (1 shl octave).toDouble()
    return when (voice) {
        Voice.Sub, Voice.Acid -> s.keyHz * s.chord.ratio(s.chord.rootSemitone) / 2
        Voice.Stab, Voice.Pad -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) * up
        Voice.Pluck, Voice.Bell, Voice.Glass -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) * 2 * up
        Voice.Breath -> Ornaments.BREATH_HZ
        Voice.Kick -> KICK_HZ
        Voice.Snare -> SNARE_HZ
        Voice.Clap -> CLAP_HZ
        else -> HAT_HZ
    }
}

private const val HAT_BRIGHT = 0.6f
private const val CLAP_BRIGHT = 0.55f

private fun drumBright(voice: Voice): Float = when (voice) {
    Voice.Kick -> KICK_BRIGHT
    Voice.Acid -> BASS_BRIGHT
    Voice.Clap, Voice.Snare -> CLAP_BRIGHT
    else -> HAT_BRIGHT
}

private fun gate(s: TranceStep, steps: Double): Long = (s.stepFrames * steps).toLong().coerceAtLeast(1L)

private fun drum(s: TranceStep, voice: Voice, vel: Float, gateSteps: Double, send: Float) =
    NoteEvent(s.at, voice, hz(voice, s, 0), vel, 0f, send, gate(s, gateSteps), drumBright(voice))

/** Writes the notes of [TranceComposer]: the drive, the chord bed, the arpeggio and the packet hits. */
internal class TranceEmitter(private val nodes: NodeRegistry) {
    /**
     * The fixed part. In the drive: a kick on every beat, the root as an offbeat bass, an open hat on the off 8ths and
     * a clap on two and four. In a breakdown nothing, except a snare roll that builds through the bar before the drive
     * returns.
     */
    fun emitDrive(s: TranceStep, notes: MutableList<NoteEvent>) {
        val inBeat = s.step % TrancePatterns.STEPS_PER_BEAT
        if (s.drive) {
            if (inBeat == 0) notes += drum(s, Voice.Kick, KICK_VEL, KICK_GATE_STEPS, DRY_SEND)
            if (inBeat == OFFBEAT) {
                notes += drum(s, Voice.Acid, BASS_VEL, BASS_GATE_STEPS, DRY_SEND)
                notes += drum(s, Voice.HiHatOpen, HAT_VEL, HAT_GATE_STEPS, HAT_SEND)
            }
            if (inBeat == 0 && (s.step / TrancePatterns.STEPS_PER_BEAT) % BACKBEAT_BEATS == 1) {
                notes += drum(s, Voice.Clap, CLAP_VEL, CLAP_GATE_STEPS, CLAP_SEND)
            }
        } else if (s.roll) {
            // Eighths on the front half, every 16th on the back half, louder all the way.
            val half = s.step >= TrancePatterns.STEPS_PER_BAR / 2
            if (half || s.step % ROLL_EIGHTHS == 0) {
                val vel = ROLL_VEL_FLOOR + ROLL_VEL_SPAN * s.step / (TrancePatterns.STEPS_PER_BAR - 1)
                notes += drum(s, Voice.Snare, vel, ROLL_GATE_STEPS, CLAP_SEND)
            }
        }
    }

    /** The chord as supersaw pads held for [bars] bars, fuller in a breakdown, with the root under them there. */
    fun emitChord(s: TranceStep, bars: Int, notes: MutableList<NoteEvent>) {
        val frames = (s.stepFrames * TrancePatterns.STEPS_PER_BAR * bars).toLong()
        val bright = (PAD_BRIGHT_BASE + PAD_BRIGHT_DAY * s.dayBrightness).toFloat()
        val vel = if (s.drive) PAD_VEL else PAD_VEL_BREAKDOWN
        for (semi in s.chord.voiceSemitones) {
            notes += NoteEvent(s.at, Voice.Pad, s.keyHz * s.chord.ratio(semi), vel, 0f, PAD_SEND, frames, bright)
        }
        if (!s.drive) notes += NoteEvent(s.at, Voice.Sub, hz(Voice.Sub, s, 0), SUB_VEL, 0f, 0f, frames, bright)
    }

    /** The arp step lit on this 16th, if any. */
    fun emitArp(s: TranceStep, arp: TranceArp, notes: MutableList<NoteEvent>) {
        val a = arp.at(s.step) ?: return
        val vel = ARP_VEL_FLOOR + ARP_VEL_SPAN * a.energy
        val bright = ARP_BRIGHT_FLOOR + ARP_BRIGHT_SPAN * a.energy
        notes += NoteEvent(
            s.at, a.voice, hz(a.voice, s, a.role, a.octave), vel, nodes.panOf(a.node), sendFor(a.voice),
            gate(s, gateSteps(a.voice)), bright, a.node, nodes.azimuthOf(a.node),
        )
    }

    /**
     * Plays every waiting packet from [s]'s step on, at most [MAX_PACKET_HITS_PER_STEP] to a step of its grid, so a
     * burst rolls over the next steps; a packet older than the ornament TTL is dropped. [cast] gives each node's voice
     * and chord role.
     */
    fun emitPackets(
        s: TranceStep,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        cast: TranceNodes,
        notes: MutableList<NoteEvent>,
    ) {
        val ttlMs = (Ornaments.TTL_SECONDS * MILLIS_PER_SECOND).toLong()
        var at = s.at
        var onStep = 0
        while (pending.isNotEmpty()) {
            val e = pending.removeFirst()
            if (moment.epochMillis - e.atMillis > ttlMs) continue
            if (onStep == MAX_PACKET_HITS_PER_STEP) {
                at = s.grid.firstAtOrAfter(at + 1)
                onStep = 0
            }
            emitPacketHit(s.copy(at = at), e, cast.voiceFor(e), cast.roleOf(e.from), notes)
            onStep++
        }
    }

    private fun emitPacketHit(
        s: TranceStep,
        e: MeshEvent.PacketHeard,
        voice: Voice,
        role: Int,
        notes: MutableList<NoteEvent>,
    ) {
        val breath = voice == Voice.Breath
        val vel = Ornaments.velocityFor(e.snr) * if (breath) BREATH_VEL_SCALE else PACKET_VEL_SCALE
        val pan = nodes.panOf(e.from)
        val send = maxOf(sendFor(voice), Ornaments.reverbSendFor(e.hopsTaken, e.viaMqtt))
        val g = gate(s, gateSteps(voice))
        val bright = (Ornaments.brightnessFor(e.kind, e.hopsTaken, e.viaMqtt) + PACKET_BRIGHT_LIFT)
            .coerceIn(MIN_BRIGHT, 1f)
        // A packet sounds an octave above the arp, so it reads as a lead over it.
        val hz = hz(voice, s, role, octave = 1)
        val azimuth = nodes.azimuthOf(e.from)
        notes += NoteEvent(s.at, voice, hz, vel, pan, send, g, bright, e.from, azimuth)
        if (breath) return
        var echoVel = vel * ECHO_VEL_DECAY
        for (k in 1..Ornaments.echoesFor(e.hopsTaken, e.viaMqtt)) {
            val echoAt = s.at + (s.stepFrames * ECHO_STEPS * k).toLong()
            val echoSend = (send + ECHO_SEND_LIFT).coerceAtMost(1f)
            notes += NoteEvent(echoAt, voice, hz, echoVel, -pan, echoSend, g, bright, e.from, -azimuth)
            echoVel *= ECHO_VEL_DECAY
        }
    }

    /** The texture at [s]: darker and wetter in a breakdown, opening up through a roll bar. */
    fun buildTexture(s: TranceStep, mood: MoodSnapshot): Texture {
        val rollRise = if (s.roll) TEX_BRIGHT_ROLL * s.step / TrancePatterns.STEPS_PER_BAR else 0.0
        val dip = if (s.drive) 0.0 else TEX_BRIGHT_BREAKDOWN
        val bright = TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * s.dayBrightness + TEX_BRIGHT_DENSITY * mood.density -
            dip + rollRise
        val wet = TEX_WET_BASE + (if (s.drive) 0.0 else TEX_WET_BREAKDOWN) + TEX_WET_TENSION * mood.tension
        val size = TEX_SIZE_BASE + TEX_SIZE_NIGHT * (1.0 - s.dayBrightness) +
            (if (s.drive) 0.0 else TEX_SIZE_BREAKDOWN)
        return Texture(
            rootHz = s.keyHz,
            brightness = bright.coerceIn(0.0, 1.0).toFloat(),
            reverbSize = size.coerceIn(0.0, 1.0).toFloat(),
            reverbWet = wet.coerceIn(0.0, 1.0).toFloat(),
            detune = (TEX_DETUNE_BASE + TEX_DETUNE_TENSION * mood.tension.toFloat()).coerceIn(0f, 1f),
            shimmer = 0f,
            noise = TEX_NOISE,
            layerLevels = mapOf(Voice.Pad to PAD_LAYER),
        )
    }

    private fun gateSteps(voice: Voice): Double = when (voice) {
        Voice.Bell -> BELL_GATE_STEPS
        Voice.Glass -> GLASS_GATE_STEPS
        Voice.Stab -> STAB_GATE_STEPS
        Voice.Breath -> BREATH_GATE_STEPS
        else -> PLUCK_GATE_STEPS
    }

    private fun sendFor(voice: Voice): Float = when (voice) {
        Voice.Bell, Voice.Glass -> BELL_SEND
        Voice.Stab -> STAB_SEND
        Voice.Breath -> BREATH_SEND
        else -> PLUCK_SEND
    }
}
