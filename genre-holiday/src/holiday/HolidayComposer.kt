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
import org.meshtastic.aether.music.NodeFade
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.SlotAllocator
import org.meshtastic.aether.music.StepGrid
import org.meshtastic.aether.music.TempoSender
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.music.keyNameFor
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

private const val RNG_STREAM = 29
private const val LOOP_BARS = 2
private const val LOOP_STEPS = LOOP_BARS * STEPS_PER_BAR
private const val MAX_PENDING_PACKETS = 512
private const val MAX_HITS_PER_STEP = 3
private const val MAX_TRIO_NODES = 12
private const val BPM_SLEW = 0.15
private const val LICK_BASE_DECAY = 0.72f
private const val LICK_FLOOR = 0.12f
private const val LICK_VEL_SCALE = 0.34f
private const val LICK_GATE_STEPS = 2.6
private const val LICK_SEND = 0.44f
private const val LICK_BRIGHT = 0.48f
private const val PACKET_VEL_SCALE = 0.62f
private const val MIN_PACKET_BRIGHT = 0.18f
private const val MAX_PACKET_BRIGHT = 0.72f
private const val WELCOME_VEL = 0.28f
private const val WELCOME_SEND = 0.48f
private const val WELCOME_BRIGHT = 0.55f
private const val WELCOME_GATE_STEPS = 3.0
private const val PACKET_GATE_STEPS = 2.8

private data class NodeInfo(var role: String? = null, var hardware: String? = null)

private class NodeLick(val node: Long, val voice: Voice, val slot: Int, var energy: Float)

/**
 * Pure, deterministic holiday jazz trio composer, after Vince Guaraldi: swung triplet-grid acoustic piano, walking
 * upright double bass and brushed drums, with mesh nodes joining on vibraphone, celesta and piano licks.
 */
class HolidayComposer(
    seed: Long,
    private val sampleRate: Int,
    @Suppress("UnusedPrivateProperty") private val pinFormFull: Boolean = false,
) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val harmony = HolidayHarmony(seed)
    private val score = HolidayScore(sampleRate, harmony, rng)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val info = LinkedHashMap<Long, NodeInfo>()
    private val licks = LinkedHashMap<Long, NodeLick>()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val welcomes = ArrayDeque<Long>()
    private val slots = SlotAllocator(Ornaments.SLOT_CAP)
    private val tempo = TempoSender()

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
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
                if (e.firstThisSession && !mood.warmingUp && welcomes.size < MAX_PENDING_PACKETS) {
                    welcomes.addLast(e.node)
                }
            }
            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                info.remove(e.node)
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
                score.beginBar(at, barIndex, day, snapshot, controls)
            }
            score.emitStep(JazzStep(at, stepIndex, barIndex, currentGrid.stepFrames, day), notes)
            emitNodeLicks(at, currentGrid.stepFrames, notes)
            emitPendingAtStep(at, windowEnd, currentGrid.stepFrames, notes)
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
        val m = harmony.jazzMode(day.mode, p.modeLean, p.scalePentatonicBias)
        val key = keyNameFor(day.rootSemitones)
        val bpmInt = bpm.roundToInt()
        return MusicStatus(
            key = key,
            mode = m.name,
            section = "trio",
            headline = "$bpmInt BPM · $key ${m.name.lowercase()}",
        )
    }

    private fun emitPendingAtStep(
        at: Long,
        windowEnd: Long,
        stepFrames: Double,
        notes: MutableList<NoteEvent>,
    ) {
        if (welcomes.isNotEmpty() && stepIndex % STEPS_PER_BEAT == 0) {
            val node = welcomes.removeFirst()
            val gate = (stepFrames * WELCOME_GATE_STEPS).toLong().coerceAtLeast(1L)
            val hz = Ornaments.pitchHz(Ornaments.role(node), 1, score.chord, score.keyHz)
            notes += NoteEvent(
                at, Voice.Vibes, hz, WELCOME_VEL, nodes.panOf(node), WELCOME_SEND, gate, WELCOME_BRIGHT,
                node = node, azimuth = nodes.azimuthOf(node),
            )
        }
        val ttlFrames = (Ornaments.TTL_SECONDS * sampleRate).toLong()
        val deadline = minOf(windowEnd + ttlFrames, at + ttlFrames)
        var emitted = 0
        while (pending.isNotEmpty() && emitted < MAX_HITS_PER_STEP) {
            val p = pending.removeFirst()
            val encrypted = p.kind == PacketKind.Encrypted
            val entry = info[p.from]
            val voice = if (encrypted) Voice.Breath else HolidayPalette.voiceFor(entry?.role, entry?.hardware, p.from)
            val gate = (stepFrames * PACKET_GATE_STEPS).toLong().coerceAtLeast(1L)
            val due = slots.allocate(at, gate, deadline)
            if (due != null) {
                val band = Ornaments.band(p.from).coerceAtMost(1)
                val hz = if (encrypted) {
                    Ornaments.BREATH_HZ
                } else {
                    Ornaments.pitchHz(Ornaments.role(p.from), band, score.chord, score.keyHz)
                }
                val vel = Ornaments.velocityFor(p.snr) * PACKET_VEL_SCALE
                val send = Ornaments.reverbSendFor(p.hopsTaken, p.viaMqtt)
                val bright = Ornaments.brightnessFor(p.kind, p.hopsTaken, p.viaMqtt)
                    .coerceIn(MIN_PACKET_BRIGHT, MAX_PACKET_BRIGHT)
                notes += NoteEvent(
                    due, voice, hz, vel, nodes.panOf(p.from), send, gate, bright,
                    node = p.from, azimuth = nodes.azimuthOf(p.from),
                )
                if (!encrypted) claimLick(p.from, voice)
                emitted++
            }
        }
    }

    private fun claimLick(node: Long, voice: Voice) {
        val existing = licks[node]
        if (existing != null) {
            existing.energy = 1f
            return
        }
        if (licks.size >= MAX_TRIO_NODES) {
            licks.values.minByOrNull { it.energy }?.let { licks.remove(it.node) }
        }
        // Place the node on a swung jazz slot (beat or triplet pickup) in the 2-bar call-and-response loop.
        val slot = SWING_SLOTS[(Rng.mix(node) ushr 1).mod(SWING_SLOTS.size.toLong()).toInt()]
        licks[node] = NodeLick(node, voice, slot, energy = 1f)
    }

    private fun emitNodeLicks(at: Long, stepFrames: Double, notes: MutableList<NoteEvent>) {
        if (licks.isEmpty()) return
        val loopStep = (barIndex % LOOP_BARS) * STEPS_PER_BAR + stepIndex
        val loopSeconds = LOOP_STEPS * stepFrames / sampleRate
        val decay = NodeFade.decay(LICK_BASE_DECAY, LICK_FLOOR, loopSeconds, mood.packetsPerMinute)
        val gate = (stepFrames * LICK_GATE_STEPS).toLong().coerceAtLeast(1L)
        val it = licks.entries.iterator()
        while (it.hasNext()) {
            val lick = it.next().value
            if (lick.slot == loopStep) {
                lick.energy *= decay
                if (lick.energy < LICK_FLOOR) {
                    it.remove()
                } else {
                    val band = Ornaments.band(lick.node).coerceAtMost(1)
                    val hz = Ornaments.pitchHz(Ornaments.role(lick.node), band, score.chord, score.keyHz)
                    notes += NoteEvent(
                        atFrame = at,
                        voice = lick.voice,
                        pitchHz = hz,
                        velocity = lick.energy * LICK_VEL_SCALE,
                        pan = nodes.panOf(lick.node),
                        reverbSend = LICK_SEND,
                        durationFrames = gate,
                        brightness = LICK_BRIGHT,
                        node = lick.node,
                        azimuth = nodes.azimuthOf(lick.node),
                    )
                }
            }
        }
    }

    private companion object {
        // Swung triplet slots across a 2-bar (24-step) phrase where node vibes/celesta responses sit naturally.
        val SWING_SLOTS = intArrayOf(2, 5, 8, 11, 14, 17, 20, 23)
    }
}
