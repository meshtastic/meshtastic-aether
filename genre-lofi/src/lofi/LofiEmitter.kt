package org.meshtastic.aether.lofi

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

private const val KICK_HZ = 46.0
private const val KICK_VEL = 0.62f
private const val GHOST_KICK_VEL = 0.34f
private const val KICK_BRIGHT = 0.22f
private const val KICK_GATE_STEPS = 1.6

private const val SNARE_HZ = 175.0
private const val SNARE_VEL = 0.38f
private const val SNARE_BRIGHT = 0.35f
private const val SNARE_GATE_STEPS = 0.9

private const val HAT_HZ = 6800.0
private const val HAT_ACCENT_VEL = 0.22f
private const val HAT_OFF_VEL = 0.14f
private const val HAT_GHOST_VEL = 0.08f
private const val HAT_BRIGHT = 0.38f
private const val HAT_GATE_STEPS = 0.45

private const val SUB_VEL = 0.42f
private const val SUB_PUSH_VEL = 0.28f
private const val SUB_BRIGHT = 0.2f
private const val SUB_GATE_STEPS = 8.0
private const val SUB_PUSH_GATE_STEPS = 4.0
private const val SUB_PUSH_STEP = 10
private const val FIFTH_ROLE = 2

private const val PAD_VEL = 0.32f
private const val PAD_SEND = 0.55f
private const val PAD_BRIGHT_BASE = 0.22f
private const val PAD_BRIGHT_DAY = 0.25f

private const val PERC_BASE_HZ = 160.0
private const val PERC_ROLE_HZ = 36.0

private const val CHOP_VEL_FLOOR = 0.14f
private const val CHOP_VEL_SPAN = 0.46f
private const val CHOP_BRIGHT_FLOOR = 0.25f
private const val CHOP_BRIGHT_SPAN = 0.38f
private const val PACKET_VEL_SCALE = 0.8f
private const val BREATH_VEL_SCALE = 0.55f
private const val PACKET_BRIGHT_LIFT = 0.08f
private const val MIN_BRIGHT = 0.12f

/** Dotted 8ths for warm tape echoes. */
private const val ECHO_STEPS = 3
private const val ECHO_VEL_DECAY = 0.45f
private const val ECHO_SEND_LIFT = 0.15f

private const val TEX_BRIGHT_BASE = 0.26
private const val TEX_BRIGHT_DAY = 0.22
private const val TEX_BRIGHT_CHOPS = 0.18
private const val TEX_WET_BASE = 0.38
private const val TEX_WET_TENSION = 0.12
private const val TEX_SIZE_BASE = 0.45
private const val TEX_SIZE_NIGHT = 0.25
private const val TEX_DETUNE_BASE = 0.38f
private const val TEX_DETUNE_TENSION = 0.25f
private const val TEX_NOISE_BASE = 0.35f
private const val TEX_NOISE_NIGHT = 0.3f
private const val TEX_NOISE_TENSION = 0.25f
private const val PAD_LAYER = 0.82f

private const val PLUCK_GATE_STEPS = 1.4
private const val BELL_GATE_STEPS = 3.5
private const val GLASS_GATE_STEPS = 2.5
private const val STAB_GATE_STEPS = 1.8
private const val PERC_GATE_STEPS = 0.7
private const val BREATH_GATE_STEPS = 6.0
private const val PLUCK_SEND = 0.48f
private const val BELL_SEND = 0.62f
private const val STAB_SEND = 0.58f
private const val PERC_SEND = 0.38f
private const val BREATH_SEND = 0.58f
private const val HAT_SEND = 0.12f
private const val SNARE_SEND = 0.32f
private const val DRY_SEND = 0.03f

/** Musical state for one 16th step. */
internal data class LofiStep(
    val at: Long,
    val step: Int,
    val bar: Int,
    val total: Long,
    val stepFrames: Double,
    val keyHz: Double,
    val chord: Chord,
    val dayBrightness: Double,
    /** The grid the step is on, for rolling a burst of packets over the steps after it. */
    val grid: StepGrid,
)

/** Pitch for [voice] on chord [role] of [s]'s chord, [octave] octaves up for melodic voices. */
private fun hz(voice: Voice, s: LofiStep, role: Int = 0, octave: Int = 0): Double {
    val up = (1 shl octave).toDouble()
    return when (voice) {
        Voice.Sub, Voice.Acid -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) / 2
        Voice.Stab, Voice.Pad -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) * up
        Voice.Pluck, Voice.Bell, Voice.Glass -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) * 2 * up
        Voice.Perc -> PERC_BASE_HZ + role * PERC_ROLE_HZ
        Voice.Breath -> Ornaments.BREATH_HZ
        Voice.Kick -> KICK_HZ
        Voice.Snare -> SNARE_HZ
        else -> HAT_HZ
    }
}

private fun gate(s: LofiStep, steps: Double): Long = (s.stepFrames * steps).toLong().coerceAtLeast(1L)

/** Writes the notes of [LofiComposer]: the swung beat, warm seventh chords, node chops and packet hits. */
internal class LofiEmitter(private val nodes: NodeRegistry) {
    /** Swung broken-beat groove: soft syncopated kick, brushy snare on 2 and 4, dusty hats and warm sub. */
    fun emitGroove(s: LofiStep, notes: MutableList<NoteEvent>) {
        if (s.step in LofiPatterns.KICK_STEPS) {
            notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, KICK_VEL, 0f, DRY_SEND, gate(s, KICK_GATE_STEPS), KICK_BRIGHT)
        } else if (s.bar % 2 == 1 && s.step == LofiPatterns.GHOST_KICK_STEP) {
            notes += NoteEvent(
                s.at,
                Voice.Kick,
                KICK_HZ,
                GHOST_KICK_VEL,
                0f,
                DRY_SEND,
                gate(s, KICK_GATE_STEPS),
                KICK_BRIGHT,
            )
        }
        if (s.step in LofiPatterns.SNARE_STEPS) {
            notes += NoteEvent(
                s.at,
                Voice.Snare,
                SNARE_HZ,
                SNARE_VEL,
                0f,
                SNARE_SEND,
                gate(s, SNARE_GATE_STEPS),
                SNARE_BRIGHT,
            )
        }
        emitHats(s, notes)
        if (s.step == 0) {
            notes += NoteEvent(
                s.at,
                Voice.Sub,
                hz(Voice.Sub, s, role = 0),
                SUB_VEL,
                0f,
                0f,
                gate(s, SUB_GATE_STEPS),
                SUB_BRIGHT,
            )
        } else if (s.step == SUB_PUSH_STEP) {
            val role = if (s.bar % 2 == 1) FIFTH_ROLE else 0
            notes += NoteEvent(
                s.at,
                Voice.Sub,
                hz(Voice.Sub, s, role),
                SUB_PUSH_VEL,
                0f,
                0f,
                gate(s, SUB_PUSH_GATE_STEPS),
                SUB_BRIGHT,
            )
        }
    }

    private fun emitHats(s: LofiStep, notes: MutableList<NoteEvent>) {
        val vel = when {
            s.step % LofiPatterns.STEPS_PER_BEAT == 0 -> HAT_ACCENT_VEL
            s.step % 2 == 0 -> HAT_OFF_VEL
            s.step in LofiPatterns.GHOST_HAT_STEPS -> HAT_GHOST_VEL
            else -> return
        }
        notes += NoteEvent(s.at, Voice.HiHatClosed, HAT_HZ, vel, 0f, HAT_SEND, gate(s, HAT_GATE_STEPS), HAT_BRIGHT)
    }

    /** The chord's voices as warm low-passed seventh chords held for [bars] bars. */
    fun emitChord(s: LofiStep, bars: Int, notes: MutableList<NoteEvent>) {
        val frames = (s.stepFrames * LofiPatterns.STEPS_PER_BAR * bars).toLong()
        val bright = (PAD_BRIGHT_BASE + PAD_BRIGHT_DAY * s.dayBrightness).toFloat()
        for (semi in s.chord.voiceSemitones) {
            notes += NoteEvent(s.at, Voice.Pad, s.keyHz * s.chord.ratio(semi), PAD_VEL, 0f, PAD_SEND, frames, bright)
        }
    }

    /** The node chop on this 16th of the two-bar loop, if any. */
    fun emitChop(s: LofiStep, chops: LofiChops, notes: MutableList<NoteEvent>) {
        val c = chops.at(LofiChops.slotOf(s.total)) ?: return
        val vel = CHOP_VEL_FLOOR + CHOP_VEL_SPAN * c.energy
        val bright = CHOP_BRIGHT_FLOOR + CHOP_BRIGHT_SPAN * c.energy
        notes += NoteEvent(
            s.at, c.voice, hz(c.voice, s, c.role, c.octave), vel, nodes.panOf(c.node), sendFor(c.voice),
            gate(s, gateSteps(c.voice)), bright, c.node, nodes.azimuthOf(c.node),
        )
    }

    /**
     * Plays every waiting packet from [s]'s step on, at most [MAX_PACKET_HITS_PER_STEP] to a step of its grid, so a
     * burst rolls over the next steps; a packet older than the ornament TTL is dropped.
     */
    fun emitPackets(
        s: LofiStep,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        cast: LofiNodes,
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
        s: LofiStep,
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
        val pitch = hz(voice, s, role, octave = 1)
        val azimuth = nodes.azimuthOf(e.from)
        notes += NoteEvent(s.at, voice, pitch, vel, pan, send, g, bright, e.from, azimuth)
        if (breath) return
        var echoVel = vel * ECHO_VEL_DECAY
        for (k in 1..Ornaments.echoesFor(e.hopsTaken, e.viaMqtt)) {
            val echoAt = s.at + (s.stepFrames * ECHO_STEPS * k).toLong()
            val echoSend = (send + ECHO_SEND_LIFT).coerceAtMost(1f)
            notes += NoteEvent(echoAt, voice, pitch, echoVel, -pan, echoSend, g, bright, e.from, -azimuth)
            echoVel *= ECHO_VEL_DECAY
        }
    }

    /** The texture at [s]: warm and dusty, with vinyl hiss rising gently at night and under tension. */
    fun buildTexture(s: LofiStep, mood: MoodSnapshot, chopShare: Double): Texture {
        val bright = TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * s.dayBrightness + TEX_BRIGHT_CHOPS * chopShare
        val wet = TEX_WET_BASE + TEX_WET_TENSION * mood.tension
        val size = TEX_SIZE_BASE + TEX_SIZE_NIGHT * (1.0 - s.dayBrightness)
        val noise = TEX_NOISE_BASE + TEX_NOISE_NIGHT * (1.0 - s.dayBrightness).toFloat() +
            TEX_NOISE_TENSION * mood.tension.toFloat()
        return Texture(
            rootHz = s.keyHz,
            brightness = bright.coerceIn(0.0, 1.0).toFloat(),
            reverbSize = size.coerceIn(0.0, 1.0).toFloat(),
            reverbWet = wet.coerceIn(0.0, 1.0).toFloat(),
            detune = (TEX_DETUNE_BASE + TEX_DETUNE_TENSION * mood.tension.toFloat()).coerceIn(0f, 1f),
            shimmer = 0f,
            noise = noise.coerceIn(0f, 1f),
            layerLevels = mapOf(Voice.Pad to PAD_LAYER),
        )
    }

    private fun gateSteps(voice: Voice): Double = when (voice) {
        Voice.Bell -> BELL_GATE_STEPS
        Voice.Glass -> GLASS_GATE_STEPS
        Voice.Stab -> STAB_GATE_STEPS
        Voice.Perc -> PERC_GATE_STEPS
        Voice.Breath -> BREATH_GATE_STEPS
        else -> PLUCK_GATE_STEPS
    }

    private fun sendFor(voice: Voice): Float = when (voice) {
        Voice.Bell, Voice.Glass -> BELL_SEND
        Voice.Stab -> STAB_SEND
        Voice.Perc -> PERC_SEND
        Voice.Breath -> BREATH_SEND
        else -> PLUCK_SEND
    }
}
