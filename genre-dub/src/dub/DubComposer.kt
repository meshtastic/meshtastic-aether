package org.meshtastic.aether.dub

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.Euclidean
import org.meshtastic.aether.music.Harmony
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NodeFade
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.StepGrid
import org.meshtastic.aether.music.TempoSender
import org.meshtastic.aether.music.TuringRegister
import org.meshtastic.aether.music.keyNameFor
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.roundToInt

/** The composer's own random stream; [Harmony] draws stream 1. */
private const val RNG_STREAM = 11
private const val SECONDS_PER_MINUTE = 60.0
private const val MAX_PENDING_PACKETS = 64
private const val HEARD_ENERGY = 1f
private const val WELCOME_ENERGY = 0.6f
private const val TOPOLOGY_ENERGY = 0.7f
private const val REGISTER_SALT = 0xD0B1L
private const val REGISTER_BASE_MUTATION = 0.04
private const val REGISTER_ACTIVITY_MUTATION = 0.22
private const val EUCLID_MIN_PULSES = 2
private const val EUCLID_EXTRA_PULSES = 3

/** Frames per 16th at [bpm]. */
private fun stepFramesAt(sampleRate: Int, bpm: Double): Double =
    sampleRate.toDouble() * SECONDS_PER_MINUTE / (bpm * DubPatterns.STEPS_PER_BEAT)

/**
 * Pure, deterministic dub: a slow, soft pulse with packet hits over it.
 *
 * Only the pulse is fixed: a soft kick on each beat and the chord's root under each bar, at 108 to 118 BPM, with the
 * chords from the shared [Harmony] in the day's key and mode. Everything else is the mesh. A packet strikes its node's
 * voice on the next 16th and leaves the node a loop of its own length that keeps playing, quieter every bar, until the
 * node goes quiet; loops of unequal lengths drift against each other. A node's role picks its instrument family and
 * its hardware model the voice inside it, as in ambient. Long reverb and echo tails carry the hits.
 */
class DubComposer(seed: Long, private val sampleRate: Int, private val pinFormFull: Boolean = false) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val register = TuringRegister(seed xor REGISTER_SALT)
    private val harmony = Harmony(seed)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val cast = DubNodes()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val emitter = DubEmitter(nodes)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    /** The grid being played; published for [estimateDueFrame] on the main thread. */
    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var totalSteps = 0L
    private var bpm = DubPatterns.NEUTRAL_BPM
    private val tempo = TempoSender()
    private var keySemitones = 0.0
    private var keyHz = 0.0
    private var chord: Chord = harmony.current

    override var origin: GeoPoint?
        get() = nodes.origin
        set(value) {
            nodes.origin = value
        }

    /** Current tempo in beats per minute. */
    val currentBpm: Double get() = bpm

    /** The node loops playing now. */
    internal val loops: NodeLoops get() = cast.loops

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
                cast.seen(e.node, e.role, e.hardware)
                if (e.firstThisSession && !mood.warmingUp) cast.claim(e.node, WELCOME_ENERGY)
            }
            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                cast.gone(e.node)
            }
            is MeshEvent.PacketHeard -> onPacket(e)
            is MeshEvent.Neighbors ->
                if (e.neighbors.isNotEmpty() && !mood.warmingUp) cast.claim(e.node, TOPOLOGY_ENERGY)
            is MeshEvent.Route ->
                e.nodes.firstOrNull()?.takeIf { !mood.warmingUp }?.let { cast.claim(it, TOPOLOGY_ENERGY) }
            is MeshEvent.Connection, is MeshEvent.Environment, is MeshEvent.Health,
            is MeshEvent.Stats, is MeshEvent.Vitals, is MeshEvent.Hearing,
            -> Unit
        }
    }

    private fun onPacket(e: MeshEvent.PacketHeard) {
        if (mood.warmingUp) return
        nodes.heard(e.from, e.atMillis)
        val limit = if (e.kind == PacketKind.Encrypted) Ornaments.BREATH_THIN_RATE else Ornaments.THIN_RATE
        val keep = !e.limited && (mood.fastRate <= limit || rng.nextDouble() < limit / mood.fastRate)
        // The mood took it already; a sender over its rate is still alive but plays nothing, text or not.
        if (!keep && (e.limited || e.kind != PacketKind.Text)) return
        if (!DubPatterns.isBreath(e.kind)) {
            cast.claim(e.from, HEARD_ENERGY)
            register.perturb(e.from)
        }
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            bpm = DubPatterns.targetBpm(snapshot)
            grid = StepGrid(nowFrame.toDouble(), stepFramesAt(sampleRate, bpm), DubPatterns.SWING)
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            chord = harmony.next(day.mode)
        }
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        placePackets(nowFrame, moment, day, notes)
        while (true) {
            var g = checkNotNull(grid)
            if (g.straightAt(stepsOnGrid) >= windowEnd.toDouble()) break
            val newChord = stepIndex == 0 && beginBar(day)
            if (stepIndex == 0 && g.stepFrames != stepFramesAt(sampleRate, bpm)) {
                g = g.retimed(g.straightAt(stepsOnGrid), stepFramesAt(sampleRate, bpm))
                grid = g
                stepsOnGrid = 0L
            }
            tempo.atStep(stepIndex, g.frameOf(stepsOnGrid), bpm, controls)
            val s = stepAt(max(g.frameOf(stepsOnGrid), nowFrame), g, day)
            if (stepIndex == 0) controls += ControlEvent.SetTexture(s.at, emitter.buildTexture(s, snapshot))
            if (newChord) emitter.emitChord(s, DubPatterns.BARS_PER_CHORD, notes)
            emitter.emitPulse(s, notes)
            val mutation = REGISTER_BASE_MUTATION + REGISTER_ACTIVITY_MUTATION * snapshot.activity
            val regGate = register.step(rng, mutation)
            val pulses = EUCLID_MIN_PULSES + (snapshot.density * EUCLID_EXTRA_PULSES).toInt()
            if (
                cast.loops.size > 0 && regGate &&
                Euclidean.hit(totalSteps, pulses, DubPatterns.STEPS_PER_BAR, rotation = barIndex / 4)
            ) {
                emitter.emitGhostPerc(s, register.level, notes)
            }
            cast.loops.forEachHit(totalSteps) { emitter.emitLoopHit(s, it, notes) }
            stepsOnGrid++
            totalSteps++
            stepIndex++
            if (stepIndex >= DubPatterns.STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        notes.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    /** Starts a bar: the tempo may move at a phrase, the chord every two bars; loops fade. True on a new chord. */
    private fun beginBar(day: DayState): Boolean {
        if (barIndex % DubPatterns.BARS_PER_PHRASE == 0) bpm = DubPatterns.targetBpm(snapshot)
        // Demo mode holds the loops twice as long, so a short demo script keeps a full groove.
        val barsPerFade = if (pinFormFull) 2 else 1
        if (barIndex > 0 && barIndex % barsPerFade == 0) cast.loops.decayBar(fadeEvery(1))
        val changes = barIndex > 0 && barIndex % DubPatterns.BARS_PER_CHORD == 0
        if (changes) {
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            chord = harmony.next(day.mode)
        }
        return barIndex == 0 || changes
    }

    /**
     * The loops' decay for a fade every [bars] bars at the current tempo, slower on a quiet mesh.
     * Demo mode applies it half as often, so it holds parts twice as long on any mesh.
     */
    private fun fadeEvery(bars: Int): Float = NodeFade.decay(
        NodeLoops.BAR_DECAY,
        NodeLoops.ENERGY_FLOOR,
        bars * DubPatterns.STEPS_PER_BAR * checkNotNull(grid).stepFrames / sampleRate,
        mood.packetsPerMinute,
    )

    private fun stepAt(at: Long, g: StepGrid, day: DayState) =
        DubStep(at, stepIndex, barIndex, g.stepFrames, keyHz, chord, day.brightness, g)

    /**
     * Packets wait for the first step at or after [nowFrame], not the next unscheduled one, so they sound as soon as
     * the grid allows and on the frame [estimateDueFrame] predicted for their ripple.
     */
    private fun placePackets(nowFrame: Long, moment: LocalMoment, day: DayState, notes: MutableList<NoteEvent>) {
        if (pending.isEmpty()) return
        val g = checkNotNull(grid)
        val s = stepAt(g.firstAtOrAfter(nowFrame), g, day)
        emitter.emitPackets(s, moment, pending, cast, notes)
    }

    override fun estimateDueFrame(renderedFrames: Long, tickFrames: Long, sampleRate: Int): Long =
        grid?.firstAtOrAfter(renderedFrames + tickFrames)
            ?: super.estimateDueFrame(renderedFrames, tickFrames, sampleRate)

    override fun statusAt(nowFrame: Long, moment: LocalMoment): MusicStatus {
        val day = Day.at(moment)
        val key = keyNameFor(if (started) keySemitones else day.rootSemitones)
        val mode = (if (started) chord.mode else day.mode).name
        val bpmInt = bpm.roundToInt()
        return MusicStatus(
            key = key,
            mode = mode,
            section = "$bpmInt BPM · bar ${barIndex + 1} · ${cast.loops.size} loops",
            headline = "$bpmInt BPM · $key ${mode.lowercase()}",
        )
    }
}
