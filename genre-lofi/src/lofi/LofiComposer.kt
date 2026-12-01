package org.meshtastic.aether.lofi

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
import org.meshtastic.aether.music.keyNameFor
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.roundToInt

/** The composer's own random stream; [Harmony] draws stream 1. */
private const val RNG_STREAM = 19
private const val SECONDS_PER_MINUTE = 60.0
private const val MAX_PENDING_PACKETS = 64
private const val HEARD_ENERGY = 1f
private const val WELCOME_ENERGY = 0.6f
private const val TOPOLOGY_ENERGY = 0.7f

/** Frames per 16th at [bpm]. */
private fun stepFramesAt(sampleRate: Int, bpm: Double): Double =
    sampleRate.toDouble() * SECONDS_PER_MINUTE / (bpm * LofiPatterns.STEPS_PER_BEAT)

/**
 * Pure, deterministic lo-fi downtempo: a swung broken-beat groove under warm seventh chords and drifting node chops.
 *
 * The beat runs at 76 to 86 BPM with a generous boom-bap swing, soft syncopated kick, brushy snare, dusty hats and
 * warm sub under two-bar chords from the shared [Harmony]. Each heard node claims a slot in a two-bar chop loop in its
 * own voice (role picks the family, hardware the voice, as in ambient) that repeats and gently fades when quiet.
 */
class LofiComposer(seed: Long, private val sampleRate: Int, private val pinFormFull: Boolean = false) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val harmony = Harmony(seed)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val cast = LofiNodes()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val emitter = LofiEmitter(nodes)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    /** The grid being played; published for [estimateDueFrame] on the main thread. */
    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var totalSteps = 0L
    private var bpm = LofiPatterns.NEUTRAL_BPM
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

    /** The chops heard nodes have placed in the two-bar loop. */
    internal val chops: LofiChops get() = cast.chops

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
        if (!LofiPatterns.isBreath(e.kind)) cast.claim(e.from, HEARD_ENERGY)
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            bpm = LofiPatterns.targetBpm(snapshot)
            grid = StepGrid(nowFrame.toDouble(), stepFramesAt(sampleRate, bpm), LofiPatterns.SWING)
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
            if (stepIndex == 0) {
                val share = cast.chops.size.toDouble() / LofiPatterns.CHOP_STEPS
                controls += ControlEvent.SetTexture(s.at, emitter.buildTexture(s, snapshot, share))
            }
            if (newChord) emitter.emitChord(s, LofiPatterns.BARS_PER_CHORD, notes)
            emitter.emitGroove(s, notes)
            emitter.emitChop(s, cast.chops, notes)
            stepsOnGrid++
            totalSteps++
            stepIndex++
            if (stepIndex >= LofiPatterns.STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        notes.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    /** Starts a bar: the tempo may move at a phrase, the chops fade each loop, the chord changes every two bars. */
    private fun beginBar(day: DayState): Boolean {
        if (barIndex % LofiPatterns.BARS_PER_PHRASE == 0) bpm = LofiPatterns.targetBpm(snapshot)
        val loopBars = LofiPatterns.CHOP_STEPS / LofiPatterns.STEPS_PER_BAR
        val loopsPerFade = if (pinFormFull) 2 else 1
        if (barIndex > 0 && barIndex % (loopBars * loopsPerFade) == 0) {
            cast.chops.decayLoop(fadeEvery(loopBars))
        }
        val changes = barIndex > 0 && barIndex % LofiPatterns.BARS_PER_CHORD == 0
        if (changes) {
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            chord = harmony.next(day.mode)
        }
        return barIndex == 0 || changes
    }

    /**
     * The chops' decay for a fade every [bars] bars at the current tempo, slower on a quiet mesh.
     * Demo mode applies it half as often, so it holds parts twice as long on any mesh.
     */
    private fun fadeEvery(bars: Int): Float = NodeFade.decay(
        LofiChops.LOOP_DECAY,
        LofiChops.ENERGY_FLOOR,
        bars * LofiPatterns.STEPS_PER_BAR * checkNotNull(grid).stepFrames / sampleRate,
        mood.packetsPerMinute,
    )

    private fun stepAt(at: Long, g: StepGrid, day: DayState) = LofiStep(
        at = at,
        step = stepIndex,
        bar = barIndex,
        total = totalSteps,
        stepFrames = g.stepFrames,
        keyHz = keyHz,
        chord = chord,
        dayBrightness = day.brightness,
        grid = g,
    )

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
            section = "$bpmInt BPM · bar ${barIndex + 1} · ${cast.chops.size} chops",
            headline = "$bpmInt BPM · $key ${mode.lowercase()}",
        )
    }
}
