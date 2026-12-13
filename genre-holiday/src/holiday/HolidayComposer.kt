package org.meshtastic.aether.holiday

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.StepGrid
import org.meshtastic.aether.music.TempoSender
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.music.keyNameFor
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

private const val RNG_STREAM = 29
private const val MAX_PENDING_PACKETS = 512

// Node notes per bar while the piano plays, and the extra a bar may take in the piano's rests.
private const val NODE_NOTES_UNDER_MELODY = 4
private const val NODE_NOTES_IN_RESTS = 6

// A broker introduces new nodes all session long, so welcomes wait in a short queue and take one beat a bar at most.
private const val MAX_PENDING_WELCOMES = 8
private const val MILLIS_PER_SECOND = 1000L
private const val TTL_MILLIS = (Ornaments.TTL_SECONDS * MILLIS_PER_SECOND).toLong()
private const val BPM_SLEW = 0.15
private const val PACKET_VEL_SCALE = 0.62f
private const val PACKET_VEL_UNDER_MELODY = 0.45f
private const val MIN_PACKET_BRIGHT = 0.18f
private const val MAX_PACKET_BRIGHT = 0.72f
private const val WELCOME_VEL = 0.28f
private const val WELCOME_SEND = 0.48f
private const val WELCOME_BRIGHT = 0.55f
private const val WELCOME_GATE_STEPS = 3.0
private const val PACKET_GATE_STEPS = 2.8

private data class NodeInfo(var role: String? = null, var hardware: String? = null)

/**
 * Pure, deterministic holiday jazz trio composer, after Vince Guaraldi: tune after tune on a swung triplet grid for
 * piano, upright bass and brushes, with mesh nodes answering on vibraphone, celesta and guitar. Each node owns a
 * three-note cell it plays in the pianist's rests, and a text message gets its sender's cell quoted by the piano.
 * [pinFormFull] holds the band in the head with the whole trio playing. Packet thinning and each part of the band
 * draw from their own random streams.
 */
class HolidayComposer(
    seed: Long,
    private val sampleRate: Int,
    pinFormFull: Boolean = false,
) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val score = HolidayScore(sampleRate, seed, pinFormFull)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val info = LinkedHashMap<Long, NodeInfo>()
    private val licks = HolidayLicks(sampleRate, score, nodes)
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val welcomes = ArrayDeque<Long>()
    private val tempo = TempoSender()

    private var snapshot = MoodSnapshot.NEUTRAL
    private var status: MusicStatus? = null
    private var statusBpm = 0
    private var started = false

    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var nodeNotesThisBar = 0
    private var welcomedThisBar = false
    private var bpm = NEUTRAL_BPM

    override var origin: GeoPoint?
        get() = nodes.origin
        set(value) {
            nodes.origin = value
        }

    /** Current jazz trio tempo in beats per minute. */
    val currentBpm: Double get() = bpm

    override fun moodSnapshot(): MoodSnapshot = snapshot

    override fun params(): ParamValues = snapshot.params

    override var pins: ParamPins by mood::pins

    override fun onEvent(e: MeshEvent) {
        mood.onEvent(e)
        when (e) {
            is MeshEvent.Self -> {
                nodes.selfNode = e.node
                e.position?.let { nodes.origin = it }
            }
            is MeshEvent.NodeSeen -> {
                nodes.place(e.node, e.position)
                val entry = info.getOrPut(e.node) { NodeInfo() }
                if (e.role != null) entry.role = e.role
                if (e.hardware != null) entry.hardware = e.hardware
                if (e.firstThisSession && !mood.warmingUp && welcomes.size < MAX_PENDING_WELCOMES) {
                    welcomes.addLast(e.node)
                }
            }
            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                info.remove(e.node)
                welcomes.remove(e.node)
                licks.remove(e.node)
            }
            is MeshEvent.PacketHeard -> onPacket(e)
            is MeshEvent.Connection,
            is MeshEvent.Environment,
            is MeshEvent.Neighbors,
            is MeshEvent.Route,
            is MeshEvent.Health,
            is MeshEvent.Stats,
            is MeshEvent.Vitals,
            is MeshEvent.Hearing,
            -> Unit
        }
    }

    private fun onPacket(e: MeshEvent.PacketHeard) {
        if (mood.warmingUp) return
        nodes.heard(e.from, e.atMillis)
        val limit = if (e.kind == PacketKind.Encrypted) Ornaments.BREATH_THIN_RATE else Ornaments.THIN_RATE
        val rate = mood.fastRate
        val keep = !e.limited && (rate <= limit || rng.nextDouble() < limit / rate)
        if (keep) {
            if (pending.size >= MAX_PENDING_PACKETS) pending.removeFirst()
            pending.addLast(e)
        }
    }

    override fun estimateDueFrame(renderedFrames: Long, tickFrames: Long, sampleRate: Int): Long {
        val g = grid
        return g?.firstAtOrAfter(renderedFrames + tickFrames)
            ?: super.estimateDueFrame(renderedFrames, tickFrames, sampleRate)
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        if (!started) {
            started = true
            bpm = score.targetBpm(day, snapshot)
            grid = StepGrid(nowFrame.toDouble(), score.stepFramesFor(bpm), swing = 0.0)
            stepsOnGrid = 0L
        }
        var currentGrid = grid!!
        while (currentGrid.frameOf(stepsOnGrid) < windowEnd) {
            val at = currentGrid.frameOf(stepsOnGrid)
            if (stepIndex == 0) {
                bpm += (score.targetBpm(day, snapshot) - bpm) * BPM_SLEW
                currentGrid = currentGrid.retimed(at.toDouble(), score.stepFramesFor(bpm))
                grid = currentGrid
                stepsOnGrid = 0L
                tempo.atStep(stepIndex, at, bpm, controls)
                score.beginBar(at, day, snapshot, controls)
                licks.newBar()
                nodeNotesThisBar = 0
                welcomedThisBar = false
            }
            score.emitStep(JazzStep(at, stepIndex, barIndex, currentGrid.stepFrames, day), notes)
            if (score.bars.kind != SectionKind.Fermata) {
                licks.emit(at, currentGrid.stepFrames, barIndex, stepIndex, mood.packetsPerMinute, notes)
            }
            val stepMillis = moment.epochMillis + (at - nowFrame) * MILLIS_PER_SECOND / sampleRate
            emitPendingAtStep(at, stepMillis, currentGrid.stepFrames, notes)
            stepsOnGrid++
            stepIndex++
            if (stepIndex >= STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        return ComposerOutput(notes, controls)
    }

    override fun statusAt(nowFrame: Long, moment: LocalMoment): MusicStatus {
        val day = Day.at(moment)
        val p = params()
        val m = HolidayModes.jazzMode(day.mode, p.modeLean, p.scalePentatonicBias)
        // The score holds a new day's key until a phrase starts, so the headline names the key being played.
        val key = if (score.keyHz > 0.0) keyNameFor(score.keyPc.toDouble()) else keyNameFor(day.rootSemitones)
        val bpmInt = bpm.roundToInt()
        val last = status
        if (last != null && bpmInt == statusBpm && last.isFor(key, m.name, score.section)) return last
        statusBpm = bpmInt
        return MusicStatus(
            key = key,
            mode = m.name,
            section = score.section,
            headline = "$bpmInt BPM · $key ${HolidayModes.label(m)}",
        ).also { status = it }
    }

    /**
     * A node note lands on a beat or its swung eighth, never the triplet between, one to a step, and only while the bar
     * has room for it: fewer while the piano plays, softer under it. A new node's welcome takes one beat a bar at
     * most. A packet waits for such a step until it is [TTL_MILLIS] old, counted from when it was heard. Nothing
     * plays over the fermata's held last chord.
     */
    private fun emitPendingAtStep(at: Long, stepMillis: Long, stepFrames: Double, notes: MutableList<NoteEvent>) {
        while (pending.isNotEmpty() && stepMillis - pending.first().atMillis > TTL_MILLIS) pending.removeFirst()
        if (score.bars.kind == SectionKind.Fermata) return
        val welcomed = stepIndex % STEPS_PER_BEAT == 0 && emitWelcome(at, stepFrames, notes)
        val melodyRests = score.melodyRests(stepIndex, 1)
        val budget = if (melodyRests) NODE_NOTES_IN_RESTS else NODE_NOTES_UNDER_MELODY
        val gate = (stepFrames * PACKET_GATE_STEPS).toLong().coerceAtLeast(1L)
        val open = !welcomed && pending.isNotEmpty() && stepIndex % STEPS_PER_BEAT != 1 && nodeNotesThisBar < budget
        if (open) {
            emitPacket(pending.removeFirst(), at, gate, melodyRests, notes)
            nodeNotesThisBar++
        }
    }

    private fun emitWelcome(at: Long, stepFrames: Double, notes: MutableList<NoteEvent>): Boolean {
        if (welcomes.isEmpty() || welcomedThisBar || nodeNotesThisBar >= NODE_NOTES_UNDER_MELODY) return false
        val node = welcomes.removeFirst()
        welcomedThisBar = true
        nodeNotesThisBar++
        val gate = (stepFrames * WELCOME_GATE_STEPS).toLong().coerceAtLeast(1L)
        val hz = Pitch.hz(score.nodePitch(Ornaments.role(node), 1))
        val voice = HolidayPalette.voiceFor(info[node]?.role, info[node]?.hardware, node)
        notes += NoteEvent(
            at, voice, hz, WELCOME_VEL, nodes.panOf(node), WELCOME_SEND, gate, WELCOME_BRIGHT,
            node = node, azimuth = nodes.azimuthOf(node),
        )
        return true
    }

    private fun emitPacket(
        p: MeshEvent.PacketHeard,
        at: Long,
        gate: Long,
        melodyRests: Boolean,
        notes: MutableList<NoteEvent>,
    ) {
        val encrypted = p.kind == PacketKind.Encrypted
        val entry = info[p.from]
        val voice = if (encrypted) Voice.Breath else HolidayPalette.voiceFor(entry?.role, entry?.hardware, p.from)
        val band = Ornaments.band(p.from).coerceAtMost(1)
        val hz = if (encrypted) Ornaments.BREATH_HZ else Pitch.hz(score.nodePitch(Ornaments.role(p.from), band))
        val scale = if (melodyRests) PACKET_VEL_SCALE else PACKET_VEL_UNDER_MELODY
        val vel = Ornaments.velocityFor(p.snr) * scale
        val send = Ornaments.reverbSendFor(p.hopsTaken, p.viaMqtt)
        val bright = Ornaments.brightnessFor(p.kind, p.hopsTaken, p.viaMqtt)
            .coerceIn(MIN_PACKET_BRIGHT, MAX_PACKET_BRIGHT)
        notes += NoteEvent(
            at, voice, hz, vel, nodes.panOf(p.from), send, gate, bright,
            node = p.from, azimuth = nodes.azimuthOf(p.from),
        )
        if (!encrypted) licks.claim(p.from, voice)
        if (p.kind == PacketKind.Text) score.requestQuote(Ornaments.role(p.from), cellOf(p.from))
    }
}

private fun MusicStatus.isFor(key: String, mode: String, section: String) =
    this.key == key && this.mode == mode && this.section == section
