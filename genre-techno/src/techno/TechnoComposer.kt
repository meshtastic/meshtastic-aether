package org.meshtastic.aether.techno

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.music.keyNameFor
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.roundToInt

private const val RNG_STREAM = 7
private const val SECONDS_PER_MINUTE = 60.0
private const val MAX_PENDING_PACKETS = 64
private const val MUTATE_EVERY_BARS = 8
private const val FILL_BAR_INTERVAL = 8
private const val SWING_AMOUNT = 0.05
private const val TEXT_FILTER_BOOST = 0.28f
private const val FILTER_BOOST_DECAY = 0.88f
private const val WELCOME_ENERGY = 0.75f

/** Frames per 16th-note step at [bpm]. */
private fun stepFramesAt(sampleRate: Int, bpm: Double): Double =
    sampleRate.toDouble() * SECONDS_PER_MINUTE / (bpm * TechnoPatterns.STEPS_PER_BEAT)

/**
 * Pure, deterministic mesh-driven 16-step techno beat sequencer implementing [MusicComposer].
 *
 * With zero packets it plays an evolving autonomous techno groove (4/4 kick, 909 hats/claps, evolving 303 acid line,
 * sub bass, dub chord stabs, and breakdown pads) in the weekday's key and time-of-day mode. Live mesh traffic lands
 * quantized on the 16-step grid, claims live slots on a 16-step node ring, boosts filter intensity on text messages,
 * and steers tempo and mode lean through [MeshMood].
 */
class TechnoComposer(
    seed: Long,
    private val sampleRate: Int,
    private val pinFormFull: Boolean = false,
) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val meshRing = MeshRing()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val acidPattern = TechnoPatterns.initialAcidPattern(rng)
    private val emitter = TechnoStepEmitter(nodes, meshRing, acidPattern)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    /** The grid being played; published for [estimateDueFrame] on the main thread. */
    @Volatile private var grid: StepGrid? = null
    private var stepsOnGrid = 0L
    private var stepIndex = 0
    private var barIndex = 0
    private var bpm = TechnoPatterns.NEUTRAL_BPM
    private var keySemitones = 0.0
    private var keyHz = Theory.C3_HZ
    private var mode = Mode.Aeolian
    private var filterBoost = 0f
    private var fillPending = false

    override var origin: GeoPoint?
        get() = nodes.origin
        set(value) {
            nodes.origin = value
        }

    /** Current locked tempo in beats per minute. */
    val currentBpm: Double get() = bpm

    /** Current 0-based bar counter. */
    val currentBar: Int get() = barIndex

    override fun moodSnapshot(): MoodSnapshot = snapshot

    override fun params(): ParamValues = snapshot.params

    override fun onEvent(e: MeshEvent) {
        mood.onEvent(e)
        when (e) {
            is MeshEvent.Self -> {
                nodes.selfNode = e.node
                e.position?.let { nodes.origin = it }
            }
            is MeshEvent.NodeSeen -> {
                nodes.place(e.node, e.position)
                if (e.firstThisSession && !mood.warmingUp) meshRing.claim(e.node, Voice.Stab, WELCOME_ENERGY)
            }
            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                meshRing.forget(e.node)
            }
            is MeshEvent.PacketHeard -> onPacket(e)
            is MeshEvent.Neighbors ->
                onTopology(e.node, e.neighbors.isNotEmpty(), Voice.Clap, triggerFill = false)
            is MeshEvent.Route ->
                onTopology(e.nodes.firstOrNull(), e.nodes.isNotEmpty(), Voice.Perc, triggerFill = true)
            is MeshEvent.Connection, is MeshEvent.Environment, is MeshEvent.Health,
            is MeshEvent.Stats, is MeshEvent.Vitals,
            -> Unit
        }
    }

    private fun onTopology(node: Long?, active: Boolean, voice: Voice, triggerFill: Boolean) {
        if (mood.warmingUp || !active || node == null) return
        if (triggerFill) fillPending = true
        meshRing.claim(node, voice, if (triggerFill) 1f else WELCOME_ENERGY)
    }

    private fun onPacket(e: MeshEvent.PacketHeard) {
        if (mood.warmingUp) return
        nodes.heard(e.from, e.atMillis)
        val limit = if (e.kind == PacketKind.Encrypted) Ornaments.BREATH_THIN_RATE else Ornaments.THIN_RATE
        val keep = mood.fastRate <= limit || rng.nextDouble() < limit / mood.fastRate
        if (!keep && e.kind != PacketKind.Text) return
        if (e.kind == PacketKind.Text) {
            filterBoost = (filterBoost + TEXT_FILTER_BOOST).coerceAtMost(1f)
            fillPending = true
        }
        if (e.kind != PacketKind.Encrypted) meshRing.claim(e.from, MeshRing.voiceFor(e.from), energy = 1f)
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            mode = TechnoPatterns.modeFor(day.brightness, snapshot.params.modeLean)
            bpm = TechnoPatterns.targetBpm(snapshot)
            grid = StepGrid(nowFrame.toDouble(), stepFramesAt(sampleRate, bpm), SWING_AMOUNT)
        }

        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        placePackets(nowFrame, moment, day, notes)
        while (true) {
            var g = checkNotNull(grid)
            if (g.straightAt(stepsOnGrid) >= windowEnd.toDouble()) break
            if (stepIndex == 0) {
                val before = bpm
                beginBar(day)
                if (bpm != before) {
                    g = g.retimed(g.straightAt(stepsOnGrid), stepFramesAt(sampleRate, bpm))
                    grid = g
                    stepsOnGrid = 0L
                }
            }
            val stepFrames = g.stepFrames
            val at = max(g.frameOf(stepsOnGrid), nowFrame)
            val section = TechnoPatterns.sectionAt(barIndex, pinFormFull)
            val turnaround = (barIndex + 1) % FILL_BAR_INTERVAL == 0 || fillPending
            val state = StepState(
                at, stepIndex, barIndex, stepFrames, section, turnaround, keyHz, mode, day.brightness, filterBoost,
            )
            if (stepIndex == 0) {
                val padLevel = emitter.padLevelFor(section)
                emitter.emitBarPad(state, padLevel, notes)
                controls += ControlEvent.SetTexture(at, emitter.buildTexture(state, snapshot, padLevel))
            }
            emitter.emitStep(state, notes)
            if (stepIndex == TechnoPatterns.STEPS_PER_BAR - 1) fillPending = false
            stepsOnGrid++
            stepIndex++
            if (stepIndex >= TechnoPatterns.STEPS_PER_BAR) {
                stepIndex = 0
                barIndex++
            }
        }
        notes.sortBy { it.atFrame }
        controls.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    /**
     * Packets wait for the first step at or after [nowFrame], not the next unscheduled one, so they sound as soon as
     * the grid allows and on the frame [estimateDueFrame] predicted for their ripple.
     */
    private fun placePackets(nowFrame: Long, moment: LocalMoment, day: DayState, notes: MutableList<NoteEvent>) {
        if (pending.isEmpty()) return
        val g = checkNotNull(grid)
        val at = g.firstAtOrAfter(nowFrame)
        val state = StepState(
            at, stepIndex, barIndex, g.stepFrames, TechnoPatterns.sectionAt(barIndex, pinFormFull), false, keyHz, mode,
            day.brightness, filterBoost,
        )
        emitter.emitPackets(state, g, moment, pending, notes)
    }

    override fun estimateDueFrame(renderedFrames: Long, tickFrames: Long, sampleRate: Int): Long =
        grid?.firstAtOrAfter(renderedFrames + tickFrames)
            ?: super.estimateDueFrame(renderedFrames, tickFrames, sampleRate)

    private fun beginBar(day: DayState) {
        keySemitones = day.rootSemitones
        keyHz = day.rootHz
        mode = TechnoPatterns.modeFor(day.brightness, snapshot.params.modeLean)
        if (barIndex % TechnoPatterns.BARS_PER_PHRASE == 0) bpm = TechnoPatterns.targetBpm(snapshot)
        if (barIndex > 0 && barIndex % MUTATE_EVERY_BARS == 0) TechnoPatterns.mutateAcidPattern(acidPattern, rng)
        if (barIndex > 0) meshRing.decayBar()
        filterBoost *= FILTER_BOOST_DECAY
    }

    override fun statusAt(nowFrame: Long, moment: LocalMoment): MusicStatus {
        val day = Day.at(moment)
        val currentKey = keyNameFor(if (started) keySemitones else day.rootSemitones)
        val currentMode = (if (started) mode else TechnoPatterns.modeFor(day.brightness, snapshot.params.modeLean)).name
        val section = TechnoPatterns.sectionAt(barIndex, pinFormFull)
        val bpmInt = bpm.roundToInt()
        return MusicStatus(
            key = currentKey,
            mode = currentMode,
            section = "$bpmInt BPM · bar ${barIndex + 1} · ${section.label}",
            headline = "$bpmInt BPM · $currentKey ${currentMode.lowercase()}",
        )
    }
}
