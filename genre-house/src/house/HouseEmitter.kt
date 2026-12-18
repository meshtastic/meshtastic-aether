package org.meshtastic.aether.house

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

private const val KICK_HZ = 48.0
private const val KICK_VEL = 0.75f
private const val KICK_BRIGHT = 0.35f
private const val KICK_GATE_STEPS = 1.8

private const val BASS_VEL = 0.5f
private const val BASS_BRIGHT = 0.3f
private const val BASS_GATE_STEPS = 1.6

private const val HAT_HZ = 8000.0
private const val HAT_VEL = 0.3f
private const val SHAKER_VEL = 0.12f
private const val CLAP_HZ = 1100.0
private const val CLAP_VEL = 0.4f

private const val PAD_VEL = 0.26f
private const val PAD_SEND = 0.7f
private const val PAD_BRIGHT_BASE = 0.25f
private const val PAD_BRIGHT_DAY = 0.3f

private const val MELODY_VEL_FLOOR = 0.15f
private const val MELODY_VEL_SPAN = 0.55f
private const val MELODY_BRIGHT_FLOOR = 0.3f
private const val MELODY_BRIGHT_SPAN = 0.45f
private const val PACKET_VEL_SCALE = 0.85f
private const val BREATH_VEL_SCALE = 0.6f
private const val PACKET_BRIGHT_LIFT = 0.1f
private const val MIN_BRIGHT = 0.15f

/** Dotted 8ths. */
private const val ECHO_STEPS = 3
private const val ECHO_VEL_DECAY = 0.45f
private const val ECHO_SEND_LIFT = 0.15f

private const val TEX_BRIGHT_BASE = 0.3
private const val TEX_BRIGHT_DAY = 0.25
private const val TEX_BRIGHT_MELODY = 0.25
private const val TEX_WET_BASE = 0.4
private const val TEX_WET_TENSION = 0.1
private const val TEX_SIZE_BASE = 0.5
private const val TEX_SIZE_NIGHT = 0.3
private const val TEX_DETUNE_BASE = 0.35f
private const val TEX_DETUNE_TENSION = 0.25f
private const val TEX_NOISE = 0.04f
private const val PAD_LAYER = 0.75f

private const val HAT_GATE_STEPS = 0.5
private const val CLAP_GATE_STEPS = 1.2
private const val PLUCK_GATE_STEPS = 1.2
private const val BELL_GATE_STEPS = 4.0
private const val GLASS_GATE_STEPS = 2.5
private const val STAB_GATE_STEPS = 1.5
private const val BREATH_GATE_STEPS = 6.0
private const val PLUCK_SEND = 0.5f
private const val BELL_SEND = 0.65f
private const val STAB_SEND = 0.6f
private const val BREATH_SEND = 0.6f
private const val HAT_SEND = 0.1f
private const val CLAP_SEND = 0.45f
private const val DRY_SEND = 0.03f

/** Musical state for one 16th step. */
internal data class HouseStep(
    val at: Long,
    val step: Int,
    /** The step's place in the whole run, counting 16ths from the first. */
    val total: Long,
    val stepFrames: Double,
    val keyHz: Double,
    val chord: Chord,
    val dayBrightness: Double,
    /** The grid the step is on, for rolling a burst of packets over the steps after it. */
    val grid: StepGrid,
)

/** Pitch of scale [degree] for a melodic voice, of chord [role] for the bass and stabs; drums ignore both. */
private fun hz(voice: Voice, s: HouseStep, degree: Int = 0, role: Int = 0): Double = when (voice) {
    Voice.Sub, Voice.Acid -> s.keyHz * s.chord.ratio(s.chord.roleSemitone(role)) / 2

    Voice.Pluck, Voice.Bell, Voice.Glass, Voice.Stab ->
        s.keyHz * s.chord.ratio(s.chord.mode.semitoneOfStep(degree)) * 2

    Voice.Breath -> Ornaments.BREATH_HZ

    Voice.Kick -> KICK_HZ

    Voice.Clap -> CLAP_HZ

    else -> HAT_HZ
}

private const val HAT_BRIGHT = 0.6f
private const val CLAP_BRIGHT = 0.55f

private fun drumBright(voice: Voice): Float = when (voice) {
    Voice.Kick -> KICK_BRIGHT
    Voice.Acid -> BASS_BRIGHT
    Voice.Clap, Voice.Snare -> CLAP_BRIGHT
    else -> HAT_BRIGHT
}

private fun gate(s: HouseStep, steps: Double): Long = (s.stepFrames * steps).toLong().coerceAtLeast(1L)

private fun drum(s: HouseStep, voice: Voice, vel: Float, gateSteps: Double, send: Float) =
    NoteEvent(s.at, voice, hz(voice, s), vel, 0f, send, gate(s, gateSteps), drumBright(voice))

/** Writes the notes of [HouseComposer]: the groove, the chord bed, the melody and the packets that write it. */
internal class HouseEmitter(private val nodes: NodeRegistry) {
    /**
     * The steady groove: a kick on every beat, a closed hat on the off 8ths with a quiet shaker on the other 16ths, a
     * clap on two and four, and a rolling bassline on the root and fifth.
     */
    fun emitGroove(s: HouseStep, notes: MutableList<NoteEvent>) {
        val inBeat = s.step % HousePatterns.STEPS_PER_BEAT
        if (inBeat == 0) notes += drum(s, Voice.Kick, KICK_VEL, KICK_GATE_STEPS, DRY_SEND)
        if (inBeat == OFFBEAT) {
            notes += drum(s, Voice.HiHatClosed, HAT_VEL, HAT_GATE_STEPS, HAT_SEND)
        } else if (inBeat % 2 == 1) {
            notes += drum(s, Voice.HiHatClosed, SHAKER_VEL, HAT_GATE_STEPS, HAT_SEND)
        }
        if (inBeat == 0 && (s.step / HousePatterns.STEPS_PER_BEAT) % BACKBEAT_BEATS == 1) {
            notes += drum(s, Voice.Clap, CLAP_VEL, CLAP_GATE_STEPS, CLAP_SEND)
        }
        val b = HousePatterns.BASS_STEPS.indexOf(s.step)
        if (b >= 0) {
            val hz = hz(Voice.Acid, s, role = HousePatterns.BASS_ROLES[b])
            notes += NoteEvent(s.at, Voice.Acid, hz, BASS_VEL, 0f, DRY_SEND, gate(s, BASS_GATE_STEPS), BASS_BRIGHT)
        }
    }

    /** The chord as warm pads held for [bars] bars. */
    fun emitChord(s: HouseStep, bars: Int, notes: MutableList<NoteEvent>) {
        val frames = (s.stepFrames * HousePatterns.STEPS_PER_BAR * bars).toLong()
        val bright = (PAD_BRIGHT_BASE + PAD_BRIGHT_DAY * s.dayBrightness).toFloat()
        for (semi in s.chord.voiceSemitones) {
            notes += NoteEvent(s.at, Voice.Pad, s.keyHz * s.chord.ratio(semi), PAD_VEL, 0f, PAD_SEND, frames, bright)
        }
    }

    /** The melody note on this 16th, if one was written before it. */
    fun emitMelody(s: HouseStep, melody: HouseMelody, notes: MutableList<NoteEvent>) {
        val m = melody.at(HouseMelody.slotOf(s.total)) ?: return
        if (s.total <= m.born) return
        val vel = MELODY_VEL_FLOOR + MELODY_VEL_SPAN * m.energy
        val bright = MELODY_BRIGHT_FLOOR + MELODY_BRIGHT_SPAN * m.energy
        notes += NoteEvent(
            s.at, m.voice, hz(m.voice, s, degree = m.degree), vel, nodes.panOf(m.node), sendFor(m.voice),
            gate(s, gateSteps(m.voice)), bright, m.node, nodes.azimuthOf(m.node),
        )
    }

    /**
     * Plays every waiting packet from [s]'s step on, at most [MAX_PACKET_HITS_PER_STEP] to a step of its grid, so a
     * burst rolls over the next steps; a packet older than the ornament TTL is dropped. Each packet but a breath writes
     * its note into [cast]'s melody at the 16th it sounds, so the loop repeats it from the next time round.
     */
    fun emitPackets(
        s: HouseStep,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        cast: HouseNodes,
        notes: MutableList<NoteEvent>,
    ) {
        val ttlMs = (Ornaments.TTL_SECONDS * MILLIS_PER_SECOND).toLong()
        var at = s.at
        var total = s.total
        var onStep = 0
        while (pending.isNotEmpty()) {
            val e = pending.removeFirst()
            if (moment.epochMillis - e.atMillis > ttlMs) continue
            if (onStep == MAX_PACKET_HITS_PER_STEP) {
                at = s.grid.firstAtOrAfter(at + 1)
                total++
                onStep = 0
            }
            val voice = cast.voiceFor(e)
            val degree = if (voice == Voice.Breath) 0 else cast.melody.write(e.from, voice, total, 1f).degree
            emitPacketHit(s.copy(at = at, total = total), e, voice, degree, notes)
            onStep++
        }
    }

    private fun emitPacketHit(
        s: HouseStep,
        e: MeshEvent.PacketHeard,
        voice: Voice,
        degree: Int,
        notes: MutableList<NoteEvent>,
    ) {
        val breath = voice == Voice.Breath
        val vel = Ornaments.velocityFor(e.snr) * if (breath) BREATH_VEL_SCALE else PACKET_VEL_SCALE
        val pan = nodes.panOf(e.from)
        val send = maxOf(sendFor(voice), Ornaments.reverbSendFor(e.hopsTaken, e.viaMqtt))
        val g = gate(s, gateSteps(voice))
        val bright = (Ornaments.brightnessFor(e.kind, e.hopsTaken, e.viaMqtt) + PACKET_BRIGHT_LIFT)
            .coerceIn(MIN_BRIGHT, 1f)
        val hz = hz(voice, s, degree = degree)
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

    /** The texture at [s]: the filter opens as the melody fills. */
    fun buildTexture(s: HouseStep, mood: MoodSnapshot, melodyShare: Double): Texture {
        val bright = TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * s.dayBrightness + TEX_BRIGHT_MELODY * melodyShare
        val wet = TEX_WET_BASE + TEX_WET_TENSION * mood.tension
        val size = TEX_SIZE_BASE + TEX_SIZE_NIGHT * (1.0 - s.dayBrightness)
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
