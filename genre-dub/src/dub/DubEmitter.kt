package org.meshtastic.aether.dub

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

private const val KICK_HZ = 52.0
private const val KICK_VEL = 0.5f
private const val KICK_BRIGHT = 0.25f
private const val KICK_SEND = 0.03f
private const val KICK_GATE_STEPS = 1.5

private const val SUB_VEL = 0.34f
private const val SUB_BRIGHT = 0.2f
private const val SUB_GATE_STEPS = 14.0

private const val PAD_VEL = 0.22f
private const val PAD_SEND = 0.65f
private const val PAD_BRIGHT_BASE = 0.25f
private const val PAD_BRIGHT_DAY = 0.3f

private const val HAT_HZ = 7600.0
private const val PERC_BASE_HZ = 170.0
private const val PERC_ROLE_HZ = 38.0
private const val GHOST_VEL_FLOOR = 0.08f
private const val GHOST_VEL_SPAN = 0.14f
private const val GHOST_BRIGHT_FLOOR = 0.22f
private const val GHOST_BRIGHT_SPAN = 0.35f
private const val GHOST_PAN_CENTER = 0.5f
private const val GHOST_PAN_SPREAD = 0.6f

private const val LOOP_VEL_FLOOR = 0.12f
private const val LOOP_VEL_SPAN = 0.5f
private const val LOOP_BRIGHT_FLOOR = 0.3f
private const val LOOP_BRIGHT_SPAN = 0.4f
private const val PACKET_VEL_SCALE = 0.85f
private const val BREATH_VEL_SCALE = 0.6f
private const val PACKET_BRIGHT_LIFT = 0.1f
private const val MIN_BRIGHT = 0.12f

private const val ECHO_STEPS = 3
private const val ECHO_VEL_DECAY = 0.5f
private const val ECHO_SEND_LIFT = 0.2f

private const val TEX_BRIGHT_BASE = 0.3
private const val TEX_BRIGHT_DAY = 0.3
private const val TEX_BRIGHT_DENSITY = 0.15
private const val TEX_WET_BASE = 0.4
private const val TEX_WET_QUIET = 0.15
private const val TEX_WET_TENSION = 0.1
private const val TEX_SIZE_BASE = 0.65
private const val TEX_SIZE_NIGHT = 0.3
private const val TEX_DETUNE_BASE = 0.2f
private const val TEX_DETUNE_TENSION = 0.25f
private const val TEX_NOISE = 0.05f
private const val PAD_LAYER = 0.7f

private const val CLOSED_HAT_GATE_STEPS = 0.5
private const val OPEN_HAT_GATE_STEPS = 2.0
private const val STAB_GATE_STEPS = 1.5
private const val ACID_GATE_STEPS = 1.2
private const val LOOP_SUB_GATE_STEPS = 3.0
private const val BREATH_GATE_STEPS = 6.0
private const val PERC_GATE_STEPS = 0.7
private const val STAB_SEND = 0.7f
private const val BREATH_SEND = 0.6f
private const val PERC_SEND = 0.45f
private const val HAT_SEND = 0.3f
private const val DRY_SEND = 0.05f

/** Musical state for one 16th step. */
internal data class DubStep(
    val at: Long,
    val step: Int,
    val bar: Int,
    val stepFrames: Double,
    val keyHz: Double,
    val chord: Chord,
    val dayBrightness: Double,
    /** The grid the step is on, for rolling a burst of packets over the steps after it. */
    val grid: StepGrid,
)

/** Writes the notes of [DubComposer]: the soft pulse, the chord bed, the node loops and the packet hits. */
internal class DubEmitter(private val nodes: NodeRegistry) {
    /** Pitch for [voice] on chord [role] of [s]'s chord; drums ignore the chord. */
    fun hz(voice: Voice, s: DubStep, role: Int): Double {
        val semi = s.chord.roleSemitone(role)
        return when (voice) {
            Voice.Sub -> s.keyHz * s.chord.ratio(s.chord.rootSemitone) / 2
            Voice.Acid -> s.keyHz * s.chord.ratio(semi) / 2
            Voice.Stab, Voice.Pad -> s.keyHz * s.chord.ratio(semi)
            Voice.Perc -> PERC_BASE_HZ + role * PERC_ROLE_HZ
            Voice.Breath -> Ornaments.BREATH_HZ
            else -> HAT_HZ
        }
    }

    /** The one fixed part: a soft kick on every beat and the chord's root under each bar. */
    fun emitPulse(s: DubStep, notes: MutableList<NoteEvent>) {
        if (s.step % DubPatterns.STEPS_PER_BEAT == 0) {
            val gate = (s.stepFrames * KICK_GATE_STEPS).toLong().coerceAtLeast(1L)
            notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, KICK_VEL, 0f, KICK_SEND, gate, KICK_BRIGHT)
        }
        if (s.step == 0) {
            val gate = (s.stepFrames * SUB_GATE_STEPS).toLong().coerceAtLeast(1L)
            notes += NoteEvent(s.at, Voice.Sub, hz(Voice.Sub, s, 0), SUB_VEL, 0f, 0f, gate, SUB_BRIGHT)
        }
    }

    /** Soft Euclidean ghost percussion accented by the shift register's [level] in [0, 1]. */
    fun emitGhostPerc(s: DubStep, level: Float, notes: MutableList<NoteEvent>) {
        val vel = GHOST_VEL_FLOOR + GHOST_VEL_SPAN * level
        val role = (level * Chord.ROLES).toInt().coerceIn(0, Chord.ROLES - 1)
        val gate = (s.stepFrames * PERC_GATE_STEPS).toLong().coerceAtLeast(1L)
        val pan = (level - GHOST_PAN_CENTER) * GHOST_PAN_SPREAD
        notes += NoteEvent(
            s.at,
            Voice.Perc,
            hz(Voice.Perc, s, role),
            vel,
            pan,
            PERC_SEND,
            gate,
            GHOST_BRIGHT_FLOOR + GHOST_BRIGHT_SPAN * level,
        )
    }

    /** The chord's voices as long, quiet pads held for [bars] bars. */
    fun emitChord(s: DubStep, bars: Int, notes: MutableList<NoteEvent>) {
        val frames = (s.stepFrames * DubPatterns.STEPS_PER_BAR * bars).toLong()
        val bright = (PAD_BRIGHT_BASE + PAD_BRIGHT_DAY * s.dayBrightness).toFloat()
        for (semi in s.chord.voiceSemitones) {
            val hz = s.keyHz * s.chord.ratio(semi)
            notes += NoteEvent(s.at, Voice.Pad, hz, PAD_VEL, 0f, PAD_SEND, frames, bright)
        }
    }

    fun emitLoopHit(s: DubStep, loop: NodeLoop, notes: MutableList<NoteEvent>) {
        val vel = LOOP_VEL_FLOOR + LOOP_VEL_SPAN * loop.energy
        val bright = LOOP_BRIGHT_FLOOR + LOOP_BRIGHT_SPAN * loop.energy
        val gate = (s.stepFrames * gateSteps(loop.voice)).toLong().coerceAtLeast(1L)
        notes += NoteEvent(
            s.at, loop.voice, hz(loop.voice, s, loop.role), vel, nodes.panOf(loop.node), sendFor(loop.voice), gate,
            bright, loop.node, nodes.azimuthOf(loop.node),
        )
    }

    /**
     * Plays every waiting packet from [s]'s step on, at most [MAX_PACKET_HITS_PER_STEP] to a step of its grid, so a
     * burst rolls over the next steps; a packet older than the ornament TTL is dropped. [cast] gives each node's voice
     * and chord role.
     */
    fun emitPackets(
        s: DubStep,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        cast: DubNodes,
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
        s: DubStep,
        e: MeshEvent.PacketHeard,
        voice: Voice,
        role: Int,
        notes: MutableList<NoteEvent>,
    ) {
        val breath = voice == Voice.Breath
        val vel = Ornaments.velocityFor(e.snr) * if (breath) BREATH_VEL_SCALE else PACKET_VEL_SCALE
        val pan = nodes.panOf(e.from)
        val send = maxOf(sendFor(voice), Ornaments.reverbSendFor(e.hopsTaken, e.viaMqtt))
        val gate = (s.stepFrames * gateSteps(voice)).toLong().coerceAtLeast(1L)
        val bright = (Ornaments.brightnessFor(e.kind, e.hopsTaken, e.viaMqtt) + PACKET_BRIGHT_LIFT)
            .coerceIn(MIN_BRIGHT, 1f)
        val hz = hz(voice, s, role)
        val azimuth = nodes.azimuthOf(e.from)
        notes += NoteEvent(s.at, voice, hz, vel, pan, send, gate, bright, e.from, azimuth)
        if (breath) return
        var echoVel = vel * ECHO_VEL_DECAY
        for (k in 1..Ornaments.echoesFor(e.hopsTaken, e.viaMqtt)) {
            val echoAt = s.at + (s.stepFrames * ECHO_STEPS * k).toLong()
            val echoSend = (send + ECHO_SEND_LIFT).coerceAtMost(1f)
            notes += NoteEvent(echoAt, voice, hz, echoVel, -pan, echoSend, gate, bright, e.from, -azimuth)
            echoVel *= ECHO_VEL_DECAY
        }
    }

    fun buildTexture(s: DubStep, mood: MoodSnapshot): Texture {
        val bright = TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * s.dayBrightness + TEX_BRIGHT_DENSITY * mood.density
        val wet = TEX_WET_BASE + TEX_WET_QUIET * (1.0 - mood.density) + TEX_WET_TENSION * mood.tension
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
        Voice.HiHatClosed -> CLOSED_HAT_GATE_STEPS
        Voice.HiHatOpen -> OPEN_HAT_GATE_STEPS
        Voice.Stab -> STAB_GATE_STEPS
        Voice.Acid -> ACID_GATE_STEPS
        Voice.Sub -> LOOP_SUB_GATE_STEPS
        Voice.Breath -> BREATH_GATE_STEPS
        else -> PERC_GATE_STEPS
    }

    private fun sendFor(voice: Voice): Float = when (voice) {
        Voice.Stab -> STAB_SEND
        Voice.Breath -> BREATH_SEND
        Voice.Perc -> PERC_SEND
        Voice.HiHatClosed, Voice.HiHatOpen, Voice.Acid -> HAT_SEND
        else -> DRY_SEND
    }
}
