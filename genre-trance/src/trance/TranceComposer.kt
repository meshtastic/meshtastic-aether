package org.meshtastic.aether.trance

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
private const val RNG_STREAM = 13
private const val SECONDS_PER_MINUTE = 60.0
private const val MAX_PENDING_PACKETS = 64
private const val HEARD_ENERGY = 1f
private const val WELCOME_ENERGY = 0.6f
private const val TOPOLOGY_ENERGY = 0.7f

/** Frames per 16th at [bpm]. */
private fun stepFramesAt(sampleRate: Int, bpm: Double): Double =
    sampleRate.toDouble() * SECONDS_PER_MINUTE / (bpm * TrancePatterns.STEPS_PER_BEAT)

/**
 * Pure, deterministic trance: a four-on-the-floor drive with an arpeggio that fills in as nodes are heard.
 *
 * The drive is fixed: a kick on every beat, the root as an offbeat bass, open hats and a clap, at 132 to 140 BPM,
 * under supersaw pads on the shared [Harmony]'s chords. The arpeggio is the mesh: each node that speaks lights one 16th
 * of a one-bar arp in its own voice (role picks the family, hardware the voice, as in ambient), the step's place sets
 * the chord tone, and quiet nodes' steps fade out. A packet strikes its node's voice an octave above the arp on the
 * next 16th, with dotted-8th echoes. When fewer than [TrancePatterns.DRIVE_MIN_STEPS] steps are lit at a phrase, the
 * drive drops out for a breakdown of pads and arp; once the mesh fills the arp again, a snare roll leads back in.
 */
class TranceComposer(seed: Long, private val sampleRate: Int, private val pinFormFull: Boolean = false) :
    MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val harmony = Harmony(seed)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val cast = TranceNodes()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val emitter = TranceEmitter(nodes)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    /** The grid being played; published for [estimateDueFrame] on the main thread. */
    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var bpm = TrancePatterns.NEUTRAL_BPM
    private val tempo = TempoSender()
    private var keySemitones = 0.0
    private var keyHz = 0.0
    private var chord: Chord = harmony.current
    private var drive = pinFormFull
    private var nextDrive = pinFormFull

    override var origin: GeoPoint?
        get() = nodes.origin
        set(value) {
            nodes.origin = value
        }

    /** Current tempo in beats per minute. */
    val currentBpm: Double get() = bpm

    /** True while the drive plays, false in a breakdown. */
    val driving: Boolean get() = drive

    /** The arpeggio heard nodes have lit so far. */
    internal val arp: TranceArp get() = cast.arp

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
        if (!TrancePatterns.isBreath(e.kind)) cast.claim(e.from, HEARD_ENERGY)
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            bpm = TrancePatterns.targetBpm(snapshot)
            grid = StepGrid(nowFrame.toDouble(), stepFramesAt(sampleRate, bpm), TrancePatterns.SWING)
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
            if (stepIndex == 0 || (s.roll && stepIndex % TrancePatterns.STEPS_PER_BEAT == 0)) {
                controls += ControlEvent.SetTexture(s.at, emitter.buildTexture(s, snapshot))
            }
            if (newChord) emitter.emitChord(s, TrancePatterns.BARS_PER_CHORD, notes)
            emitter.emitDrive(s, notes)
            emitter.emitArp(s, cast.arp, notes)
            stepsOnGrid++
            stepIndex++
            if (stepIndex >= TrancePatterns.STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        notes.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    private val barInPhrase: Int get() = barIndex % TrancePatterns.BARS_PER_PHRASE

    /** True when the bar playing is the last of a breakdown that the drive follows. */
    private val rolling: Boolean get() = !drive && nextDrive && barInPhrase == TrancePatterns.BARS_PER_PHRASE - 1

    /**
     * Starts a bar. The arp fades a little; on the last bar of a phrase the next phrase's section is chosen, and at a
     * phrase the tempo may move and the section changes. The chord changes every two bars. True on a new chord.
     */
    private fun beginBar(day: DayState): Boolean {
        // Demo mode holds the arp twice as long, so a short demo script keeps a full one.
        val barsPerFade = if (pinFormFull) 2 else 1
        if (barIndex > 0 && barIndex % barsPerFade == 0) cast.arp.decayBar(fadeEvery(1))
        if (barInPhrase == TrancePatterns.BARS_PER_PHRASE - 1) nextDrive = wantsDrive
        if (barInPhrase == 0) {
            bpm = TrancePatterns.targetBpm(snapshot)
            if (barIndex > 0) drive = nextDrive
        }
        val changes = barIndex > 0 && barIndex % TrancePatterns.BARS_PER_CHORD == 0
        if (changes) {
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            chord = harmony.next(day.mode)
        }
        return barIndex == 0 || changes
    }

    /** The drive holds while any of the arp is lit and comes back once enough of it is; demo mode always drives. */
    private val wantsDrive: Boolean
        get() = pinFormFull || cast.arp.size >= if (drive) 1 else TrancePatterns.DRIVE_MIN_STEPS

    /**
     * The arp's decay for a fade every [bars] bars at the current tempo, slower on a quiet mesh.
     * Demo mode applies it half as often, so it holds parts twice as long on any mesh.
     */
    private fun fadeEvery(bars: Int): Float = NodeFade.decay(
        TranceArp.BAR_DECAY,
        TranceArp.ENERGY_FLOOR,
        bars * TrancePatterns.STEPS_PER_BAR * checkNotNull(grid).stepFrames / sampleRate,
        mood.packetsPerMinute,
    )

    private fun stepAt(at: Long, g: StepGrid, day: DayState) =
        TranceStep(at, stepIndex, barIndex, g.stepFrames, keyHz, chord, day.brightness, g, drive, rolling)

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
        val section = if (drive) "drive" else "breakdown"
        return MusicStatus(
            key = key,
            mode = mode,
            section = "$bpmInt BPM · $section · ${cast.arp.size} of ${TrancePatterns.ARP_STEPS} steps",
            headline = "$bpmInt BPM · $key ${mode.lowercase()}",
        )
    }
}
