package org.meshtastic.aether.house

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
import kotlin.math.roundToLong

/** The composer's own random stream; [Harmony] draws stream 1. */
private const val RNG_STREAM = 17
private const val SECONDS_PER_MINUTE = 60.0
private const val MAX_PENDING_PACKETS = 64

/** Frames per 16th at [bpm]. */
private fun stepFramesAt(sampleRate: Int, bpm: Double): Double =
    sampleRate.toDouble() * SECONDS_PER_MINUTE / (bpm * HousePatterns.STEPS_PER_BEAT)

/**
 * Pure, deterministic melodic house: a warm, steady groove under a melody packets write.
 *
 * The groove is fixed: a round kick on every beat, closed hats and a shaker, a clap on two and four and a rolling
 * bassline, at 118 to 124 BPM with a light shuffle, under warm pads on the shared [Harmony]'s chords, which change
 * every four bars. The melody is the mesh: a packet sounds its node's voice (role picks the family, hardware the voice,
 * as in ambient) on the next 16th, a step or two along the scale from the last note, and stays in a two-bar loop that
 * repeats it, fainter each time round, so a run of packets becomes a phrase that slowly fades and is rewritten. The
 * filter opens as the melody fills.
 */
class HouseComposer(seed: Long, private val sampleRate: Int, private val pinFormFull: Boolean = false) :
    MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val harmony = Harmony(seed)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val cast = HouseNodes()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val emitter = HouseEmitter(nodes)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    /** The grid being played; published for [estimateDueFrame] on the main thread. */
    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var totalSteps = 0L
    private var bpm = HousePatterns.NEUTRAL_BPM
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

    /** The melody packets have written so far. */
    internal val melody: HouseMelody get() = cast.melody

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
            }
            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                cast.gone(e.node)
            }
            is MeshEvent.PacketHeard -> onPacket(e)
            is MeshEvent.Neighbors, is MeshEvent.Route, is MeshEvent.Connection, is MeshEvent.Environment,
            is MeshEvent.Health, is MeshEvent.Stats, is MeshEvent.Vitals, is MeshEvent.Hearing,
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
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            bpm = HousePatterns.targetBpm(snapshot)
            grid = StepGrid(nowFrame.toDouble(), stepFramesAt(sampleRate, bpm), HousePatterns.SWING)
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
            val s = stepAt(max(g.frameOf(stepsOnGrid), nowFrame), totalSteps, g, day)
            if (stepIndex == 0) {
                val share = cast.melody.size.toDouble() / HousePatterns.MELODY_STEPS
                controls += ControlEvent.SetTexture(s.at, emitter.buildTexture(s, snapshot, share))
            }
            if (newChord) emitter.emitChord(s, HousePatterns.BARS_PER_CHORD, notes)
            emitter.emitGroove(s, notes)
            emitter.emitMelody(s, cast.melody, notes)
            stepsOnGrid++
            totalSteps++
            stepIndex++
            if (stepIndex >= HousePatterns.STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        notes.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    /** Starts a bar: the tempo may move at a phrase, the melody fades each time round, the chord every four bars. */
    private fun beginBar(day: DayState): Boolean {
        if (barIndex % HousePatterns.BARS_PER_PHRASE == 0) bpm = HousePatterns.targetBpm(snapshot)
        val loopBars = HousePatterns.MELODY_STEPS / HousePatterns.STEPS_PER_BAR
        // Demo mode holds the melody twice as long, so a short demo script keeps a full one.
        val loopsPerFade = if (pinFormFull) 2 else 1
        if (barIndex > 0 && barIndex % (loopBars * loopsPerFade) == 0) {
            cast.melody.decayLoop(fadeEvery(loopBars))
        }
        val changes = barIndex > 0 && barIndex % HousePatterns.BARS_PER_CHORD == 0
        if (changes) {
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            chord = harmony.next(day.mode)
        }
        return barIndex == 0 || changes
    }

    /**
     * The melody's decay for a fade every [bars] bars at the current tempo, slower on a quiet mesh.
     * Demo mode applies it half as often, so it holds parts twice as long on any mesh.
     */
    private fun fadeEvery(bars: Int): Float = NodeFade.decay(
        HouseMelody.LOOP_DECAY,
        HouseMelody.ENERGY_FLOOR,
        bars * HousePatterns.STEPS_PER_BAR * checkNotNull(grid).stepFrames / sampleRate,
        mood.packetsPerMinute,
    )

    private fun stepAt(at: Long, total: Long, g: StepGrid, day: DayState) = HouseStep(
        at = at,
        step = (total % HousePatterns.STEPS_PER_BAR).toInt(),
        total = total,
        stepFrames = g.stepFrames,
        keyHz = keyHz,
        chord = chord,
        dayBrightness = day.brightness,
        grid = g,
    )

    /**
     * Packets wait for the first step at or after [nowFrame], not the next unscheduled one, so they sound as soon as
     * the grid allows and on the frame [estimateDueFrame] predicted for their ripple. That step may already be
     * scheduled; counting back from the next unscheduled one gives its place, so the melody repeats it from there.
     */
    private fun placePackets(nowFrame: Long, moment: LocalMoment, day: DayState, notes: MutableList<NoteEvent>) {
        if (pending.isEmpty()) return
        val g = checkNotNull(grid)
        val at = g.firstAtOrAfter(nowFrame)
        val back = ((g.frameOf(stepsOnGrid) - at) / g.stepFrames).roundToLong().coerceAtLeast(0L)
        emitter.emitPackets(stepAt(at, totalSteps - back, g, day), moment, pending, cast, notes)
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
            section = "$bpmInt BPM · bar ${barIndex + 1} · ${cast.melody.size} melody notes",
            headline = "$bpmInt BPM · $key ${mode.lowercase()}",
        )
    }
}
