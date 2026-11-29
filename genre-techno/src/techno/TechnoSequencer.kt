package org.meshtastic.aether.techno

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice

private const val MILLIS_PER_SECOND = 1000L
private const val DAY_MS = 86_400_000L
private const val MAX_MESH_HITS_PER_STEP = 3

private const val KICK_HZ = 48.0
private const val SNARE_HZ = 185.0
private const val CLAP_HZ = 1200.0
private const val HAT_HZ = 7800.0
private const val PERC_BASE_HZ = 190.0
private const val PERC_STEP_HZ = 45.0

private const val GHOST_KICK_STEP = 14
private const val FILL_START_STEP = 12
private const val FILL_STEP_BASE = 11
private const val FILL_STEPS = 4f
private const val STAB_STEP_ROOT = 3
private const val STAB_STEP_THIRD = 6
private const val STAB_DEGREE_THIRD = 2
private const val STAB_DEGREE_FIFTH = 4

private const val KICK_VEL = 0.92f
private const val GHOST_KICK_VEL = 0.55f
private const val GHOST_KICK_BRIGHT_SCALE = 0.8f
private const val CLAP_VEL = 0.72f
private const val CLAP_BRIGHT = 0.7f
private const val OPEN_HAT_VEL = 0.52f
private const val OPEN_HAT_PAN = 0.12f
private const val OPEN_HAT_BRIGHT = 0.75f
private const val CLOSED_HAT_PAN = -0.08f
private const val CLOSED_HAT_BRIGHT = 0.65f
private const val CLOSED_HAT_SEND_SCALE = 0.5f
private const val HAT_ENERGY_FLOOR = 0.45f
private const val HAT_ENERGY_RANGE = 0.55f
private const val HAT_ENERGY_MIN = 0.3f
private const val HAT_FULL_DENSITY_ENERGY = 0.7f
private const val FILL_SNARE_VEL = 0.68f
private const val FILL_BRIGHT_BASE = 0.6f
private const val FILL_BRIGHT_SPAN = 0.3f

private const val ACID_VEL = 0.62f
private const val ACID_ACCENT_VEL = 0.84f
private const val ACID_ENERGY_FLOOR = 0.55f
private const val ACID_ENERGY_RANGE = 0.45f
private const val ACID_ACCENT_BRIGHT = 0.75f
private const val ACID_BASE_BRIGHT = 0.40f
private const val ACID_DAY_BRIGHT_SCALE = 0.20f
private const val ACID_BOOST_BRIGHT_SCALE = 0.25f
private const val MIN_BRIGHT = 0.15f

private const val SUB_VEL = 0.68f
private const val SUB_BRIGHT = 0.3f
private const val STAB_VEL = 0.56f
private const val STAB_PAN = -0.22f
private const val STAB_BRIGHT_BASE = 0.45f
private const val STAB_BRIGHT_ENERGY = 0.35f
private const val STAB_BRIGHT_BOOST = 0.20f
private const val STAB_MIN_BRIGHT = 0.2f

private const val PAD_VEL = 0.36f
private const val PAD_LEVEL_BREAKDOWN = 0.85f
private const val PAD_LEVEL_INTRO = 0.55f
private const val PAD_LEVEL_BUILD = 0.45f
private const val PAD_LEVEL_GROOVE = 0.28f
private const val PAD_ALWAYS_THRESHOLD = 0.35f
private const val PAD_BRIGHT_BASE = 0.35f
private const val PAD_BRIGHT_ENERGY = 0.35f
private const val PAD_BRIGHT_BOOST = 0.2f
private const val PAD_MIN_BRIGHT = 0.1f

private const val RING_HIT_VEL_SCALE = 0.45f
private const val RING_ENERGY_FLOOR = 0.65f
private const val RING_ENERGY_RANGE = 0.35f
private const val RING_MIN_VEL = 0.12f
private const val RING_MAX_VEL = 0.75f
private const val RING_BRIGHT_BASE = 0.5f
private const val RING_BRIGHT_SPAN = 0.35f

private const val PACKET_BRIGHT_LIFT = 0.15f
private const val ECHO_VEL_DECAY = 0.55f
private const val ECHO_SEND_LIFT = 0.15f
private const val ECHO_BRIGHT_SCALE = 0.8f
private const val ECHO_OFFSET_STEPS = 2

private const val KICK_GATE_STEPS = 0.95
private const val CLAP_GATE_STEPS = 0.85
private const val CLOSED_HAT_GATE_STEPS = 0.45
private const val OPEN_HAT_GATE_STEPS = 1.6
private const val SNARE_GATE_STEPS = 0.8
private const val PERC_GATE_STEPS = 0.65
private const val SUB_GATE_STEPS = 1.2
private const val STAB_GATE_STEPS = 1.4
private const val BREATH_GATE_STEPS = 4.0

private const val KICK_SEND = 0.04f
private const val CLAP_SEND = 0.32f
private const val HAT_SEND = 0.14f
private const val ACID_SEND = 0.22f
private const val STAB_SEND = 0.68f
private const val PAD_SEND = 0.62f

private const val TEX_BRIGHT_BASE = 0.35
private const val TEX_BRIGHT_DAY = 0.30
private const val TEX_BRIGHT_ENERGY = 0.25
private const val TEX_BRIGHT_BOOST = 0.20
private const val TEX_BRIGHT_MAX = 0.98
private const val TEX_WET_BASE = 0.22
private const val TEX_WET_ENERGY = 0.18
private const val TEX_WET_TENSION = 0.15
private const val TEX_WET_MIN = 0.15
private const val TEX_WET_MAX = 0.65
private const val TEX_SIZE_BASE = 0.35
private const val TEX_SIZE_ENERGY = 0.35
private const val TEX_SIZE_MIN = 0.2
private const val TEX_SIZE_MAX = 0.8
private const val TEX_DETUNE_BASE = 0.18f
private const val TEX_DETUNE_TENSION = 0.22f
private const val TEX_DETUNE_MIN = 0.1f
private const val TEX_DETUNE_MAX = 0.6f
private const val TEX_NOISE_BASE = 0.04f
private const val TEX_NOISE_ENERGY = 0.08f
private const val TEX_NOISE_MAX = 0.25f

/** Snapshot of musical state for one 16th-note step emission. */
internal data class StepState(
    val at: Long,
    val step: Int,
    val bar: Int,
    val stepFrames: Double,
    val section: TechnoSection,
    val turnaround: Boolean,
    val keyHz: Double,
    val mode: Mode,
    val dayBrightness: Double,
    val filterBoost: Float,
)

/** Emits drums, acid bass, sub, dub stabs, pads, and quantized mesh hits for each step of [TechnoComposer]. */
internal class TechnoStepEmitter(
    private val nodes: NodeRegistry,
    private val meshRing: MeshRing,
    private val acidPattern: Array<AcidStep>,
) {
    fun padLevelFor(section: TechnoSection): Float = when (section) {
        TechnoSection.Breakdown -> PAD_LEVEL_BREAKDOWN
        TechnoSection.Intro -> PAD_LEVEL_INTRO
        TechnoSection.Build -> PAD_LEVEL_BUILD
        else -> PAD_LEVEL_GROOVE
    }

    fun buildTexture(s: StepState, snapshot: MoodSnapshot, padLevel: Float): Texture {
        val bright = (
            TEX_BRIGHT_BASE +
                TEX_BRIGHT_DAY * s.dayBrightness +
                TEX_BRIGHT_ENERGY * s.section.energy +
                TEX_BRIGHT_BOOST * s.filterBoost
            ).coerceIn(MIN_BRIGHT.toDouble(), TEX_BRIGHT_MAX)
        val wet = (
            TEX_WET_BASE +
                TEX_WET_ENERGY * (1.0 - s.section.energy) +
                TEX_WET_TENSION * snapshot.tension
            ).coerceIn(TEX_WET_MIN, TEX_WET_MAX)
        val size = (TEX_SIZE_BASE + TEX_SIZE_ENERGY * (1.0 - s.section.energy)).coerceIn(TEX_SIZE_MIN, TEX_SIZE_MAX)
        val detune = (TEX_DETUNE_BASE + TEX_DETUNE_TENSION * snapshot.tension.toFloat())
            .coerceIn(TEX_DETUNE_MIN, TEX_DETUNE_MAX)
        val noise = (TEX_NOISE_BASE + TEX_NOISE_ENERGY * s.section.energy).coerceIn(0f, TEX_NOISE_MAX)
        return Texture(
            rootHz = s.keyHz,
            brightness = bright.toFloat(),
            reverbSize = size.toFloat(),
            reverbWet = wet.toFloat(),
            detune = detune,
            shimmer = 0f,
            noise = noise,
            layerLevels = mapOf(Voice.Pad to padLevel, Voice.Kick to 1f, Voice.Acid to 1f, Voice.Stab to 1f),
        )
    }

    fun emitBarPad(s: StepState, padLevel: Float, notes: MutableList<NoteEvent>) {
        if (padLevel <= PAD_ALWAYS_THRESHOLD && s.bar % 2 != 0) return
        val barFrames = (s.stepFrames * TechnoPatterns.STEPS_PER_BAR).toLong().coerceAtLeast(1L)
        val padHz = TechnoPatterns.stabHz(s.keyHz, s.mode, degree = 0)
        val bright = (PAD_BRIGHT_BASE + PAD_BRIGHT_ENERGY * s.section.energy + PAD_BRIGHT_BOOST * s.filterBoost)
            .coerceIn(PAD_MIN_BRIGHT, 1f)
        notes += NoteEvent(s.at, Voice.Pad, padHz, PAD_VEL * padLevel, 0f, PAD_SEND, barFrames, bright)
    }

    fun emitStep(
        s: StepState,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        notes: MutableList<NoteEvent>,
    ) {
        emitKickAndClap(s, notes)
        emitHatsAndFill(s, notes)
        emitAcidAndBass(s, notes)
        emitMeshRingStep(s, notes)
        drainMeshPackets(s, moment, pending, notes)
    }

    private fun emitKickAndClap(s: StepState, notes: MutableList<NoteEvent>) {
        val kickGate = (s.stepFrames * KICK_GATE_STEPS).toLong().coerceAtLeast(1L)
        if (s.section.hasKick && TechnoPatterns.KICK_STEPS[s.step]) {
            notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, KICK_VEL, 0f, KICK_SEND, kickGate, s.section.energy)
        } else if (s.section.hasKick && s.turnaround && s.step == GHOST_KICK_STEP) {
            val bright = s.section.energy * GHOST_KICK_BRIGHT_SCALE
            notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, GHOST_KICK_VEL, 0f, KICK_SEND, kickGate, bright)
        }
        if (s.section.hasClap && TechnoPatterns.CLAP_STEPS[s.step]) {
            val gate = (s.stepFrames * CLAP_GATE_STEPS).toLong().coerceAtLeast(1L)
            notes += NoteEvent(s.at, Voice.Clap, CLAP_HZ, CLAP_VEL * s.section.energy, 0f, CLAP_SEND, gate, CLAP_BRIGHT)
        }
    }

    private fun emitHatsAndFill(s: StepState, notes: MutableList<NoteEvent>) {
        val hatEnergy = (HAT_ENERGY_FLOOR + HAT_ENERGY_RANGE * s.section.energy).coerceIn(HAT_ENERGY_MIN, 1f)
        if (s.section != TechnoSection.Intro && TechnoPatterns.OPEN_HAT_STEPS[s.step]) {
            val gate = (s.stepFrames * OPEN_HAT_GATE_STEPS).toLong().coerceAtLeast(1L)
            notes += NoteEvent(
                s.at, Voice.HiHatOpen, HAT_HZ, OPEN_HAT_VEL * hatEnergy,
                OPEN_HAT_PAN, HAT_SEND, gate, OPEN_HAT_BRIGHT,
            )
        } else if (s.step % 2 == 0 || s.section.energy >= HAT_FULL_DENSITY_ENERGY) {
            val gate = (s.stepFrames * CLOSED_HAT_GATE_STEPS).toLong().coerceAtLeast(1L)
            val vel = TechnoPatterns.CLOSED_HAT_VELOCITIES[s.step] * hatEnergy
            notes += NoteEvent(
                s.at, Voice.HiHatClosed, HAT_HZ, vel,
                CLOSED_HAT_PAN, HAT_SEND * CLOSED_HAT_SEND_SCALE, gate, CLOSED_HAT_BRIGHT,
            )
        }
        if ((s.section == TechnoSection.Build || s.turnaround) && s.step >= FILL_START_STEP) {
            val gate = (s.stepFrames * SNARE_GATE_STEPS).toLong().coerceAtLeast(1L)
            val ramp = (s.step - FILL_STEP_BASE) / FILL_STEPS
            val bright = FILL_BRIGHT_BASE + FILL_BRIGHT_SPAN * ramp
            notes += NoteEvent(s.at, Voice.Snare, SNARE_HZ, FILL_SNARE_VEL * ramp, 0f, CLAP_SEND, gate, bright)
        }
    }

    private fun emitAcidAndBass(s: StepState, notes: MutableList<NoteEvent>) {
        val acid = acidPattern[s.step]
        if (acid.active && s.section != TechnoSection.Intro) {
            val hz = TechnoPatterns.bassHz(s.keyHz, s.mode, acid.degree, acid.octave)
            val vel = (if (acid.accent) ACID_ACCENT_VEL else ACID_VEL) *
                (ACID_ENERGY_FLOOR + ACID_ENERGY_RANGE * s.section.energy)
            val bright = (
                (if (acid.accent) ACID_ACCENT_BRIGHT else ACID_BASE_BRIGHT) +
                    ACID_DAY_BRIGHT_SCALE * s.dayBrightness.toFloat() +
                    ACID_BOOST_BRIGHT_SCALE * s.filterBoost
                ).coerceIn(MIN_BRIGHT, 1f)
            val gate = (s.stepFrames * acid.gateSteps).toLong().coerceAtLeast(1L)
            notes += NoteEvent(s.at, Voice.Acid, hz, vel, 0f, ACID_SEND, gate, bright)
        }
        if (s.section.hasKick && TechnoPatterns.SUB_STEPS[s.step]) {
            val subHz = TechnoPatterns.bassHz(s.keyHz, s.mode, degree = 0, octave = 0)
            val gate = (s.stepFrames * SUB_GATE_STEPS).toLong().coerceAtLeast(1L)
            notes += NoteEvent(s.at, Voice.Sub, subHz, SUB_VEL * s.section.energy, 0f, 0f, gate, SUB_BRIGHT)
        }
        val playStab = (s.section == TechnoSection.Peak || s.section == TechnoSection.Breakdown) &&
            TechnoPatterns.STAB_STEPS[s.step] &&
            s.bar % 2 == 0
        if (playStab) {
            val deg = when (s.step) {
                STAB_STEP_ROOT -> 0
                STAB_STEP_THIRD -> STAB_DEGREE_THIRD
                else -> STAB_DEGREE_FIFTH
            }
            val hz = TechnoPatterns.stabHz(s.keyHz, s.mode, deg)
            val gate = (s.stepFrames * STAB_GATE_STEPS).toLong().coerceAtLeast(1L)
            val bright = (STAB_BRIGHT_BASE + STAB_BRIGHT_ENERGY * s.section.energy + STAB_BRIGHT_BOOST * s.filterBoost)
                .coerceIn(STAB_MIN_BRIGHT, 1f)
            notes += NoteEvent(s.at, Voice.Stab, hz, STAB_VEL, STAB_PAN, STAB_SEND, gate, bright)
        }
    }

    private fun emitMeshRingStep(s: StepState, notes: MutableList<NoteEvent>) {
        val slot = meshRing.slotAt(s.step) ?: return
        val vel = (slot.energy * RING_HIT_VEL_SCALE * (RING_ENERGY_FLOOR + RING_ENERGY_RANGE * s.section.energy))
            .coerceIn(RING_MIN_VEL, RING_MAX_VEL)
        val pan = nodes.panOf(slot.node)
        val hz = when (slot.voice) {
            Voice.Acid -> TechnoPatterns.bassHz(s.keyHz, s.mode, slot.degree, octave = 1)
            Voice.Stab -> TechnoPatterns.stabHz(s.keyHz, s.mode, slot.degree)
            Voice.Perc -> PERC_BASE_HZ + slot.degree * PERC_STEP_HZ
            else -> CLAP_HZ
        }
        val gate = (s.stepFrames * PERC_GATE_STEPS).toLong().coerceAtLeast(1L)
        val bright = (RING_BRIGHT_BASE + RING_BRIGHT_SPAN * slot.energy).coerceIn(0f, 1f)
        notes += NoteEvent(s.at, slot.voice, hz, vel, pan, HAT_SEND, gate, bright, slot.node)
    }

    private fun drainMeshPackets(
        s: StepState,
        moment: LocalMoment,
        pending: ArrayDeque<MeshEvent.PacketHeard>,
        notes: MutableList<NoteEvent>,
    ) {
        var emitted = 0
        val ttlMs = (Ornaments.TTL_SECONDS * MILLIS_PER_SECOND).toLong()
        while (pending.isNotEmpty() && emitted < MAX_MESH_HITS_PER_STEP) {
            val e = pending.removeFirst()
            val ageMs = moment.epochMillis - e.atMillis
            if (ageMs > DAY_MS || ageMs > ttlMs) continue
            emitPacketHit(s, e, notes)
            emitted++
        }
        while (pending.isNotEmpty()) {
            val ageMs = moment.epochMillis - pending.first().atMillis
            if (ageMs > ttlMs || ageMs > DAY_MS) pending.removeFirst() else break
        }
    }

    private fun emitPacketHit(s: StepState, e: MeshEvent.PacketHeard, notes: MutableList<NoteEvent>) {
        val voice = TechnoPatterns.voiceForPacket(e.kind)
        val vel = Ornaments.velocityFor(e.snr)
        val pan = nodes.panOf(e.from)
        val send = Ornaments.reverbSendFor(e.hopsTaken, e.viaMqtt)
        val degree = MeshRing.degreeFor(e.from)
        val hz = when (voice) {
            Voice.Acid -> TechnoPatterns.bassHz(s.keyHz, s.mode, degree, octave = 1)
            Voice.Stab -> TechnoPatterns.stabHz(s.keyHz, s.mode, degree)
            Voice.Breath -> Ornaments.BREATH_HZ
            Voice.Perc -> PERC_BASE_HZ + degree * PERC_STEP_HZ
            Voice.Snare -> SNARE_HZ
            Voice.Clap -> CLAP_HZ
            else -> HAT_HZ
        }
        val gateSteps = when (voice) {
            Voice.Breath -> BREATH_GATE_STEPS
            Voice.Stab -> STAB_GATE_STEPS
            else -> PERC_GATE_STEPS
        }
        val gate = (s.stepFrames * gateSteps).toLong().coerceAtLeast(1L)
        val bright = (Ornaments.brightnessFor(e.kind, e.hopsTaken, e.viaMqtt) + PACKET_BRIGHT_LIFT)
            .coerceIn(MIN_BRIGHT, 1f)
        notes += NoteEvent(s.at, voice, hz, vel, pan, send, gate, bright, e.from)
        if (voice != Voice.Breath) {
            val echoes = Ornaments.echoesFor(e.hopsTaken, e.viaMqtt)
            var echoVel = vel * ECHO_VEL_DECAY
            for (k in 1..echoes) {
                val echoAt = s.at + (s.stepFrames * ECHO_OFFSET_STEPS * k).toLong()
                val echoSend = (send + ECHO_SEND_LIFT).coerceAtMost(1f)
                notes += NoteEvent(echoAt, voice, hz, echoVel, pan, echoSend, gate, bright * ECHO_BRIGHT_SCALE, e.from)
                echoVel *= ECHO_VEL_DECAY
            }
        }
    }
}
