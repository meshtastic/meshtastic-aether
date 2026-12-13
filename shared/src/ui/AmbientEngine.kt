@file:OptIn(ExperimentalAtomicApi::class)

package org.meshtastic.aether.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.meshtastic.aether.Genres
import org.meshtastic.aether.Visuals
import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.audio.SinkWatchdog
import org.meshtastic.aether.light.LightOutput
import org.meshtastic.aether.light.SceneDriver
import org.meshtastic.aether.light.StripPainter
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.log.Tally
import org.meshtastic.aether.log.describeEvent
import org.meshtastic.aether.log.nodeId
import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.LimitedSender
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.MeshSource
import org.meshtastic.aether.mesh.NodeAllowance
import org.meshtastic.aether.mesh.SenderLimit
import org.meshtastic.aether.mesh.monotonicMillis
import org.meshtastic.aether.midi.MidiLiveOutput
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.visual.ReducedMotion
import org.meshtastic.aether.visual.SceneModel
import org.meshtastic.aether.visual.SceneVisual
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.plusAssign
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.exp

/** What the hidden overlay shows. */
data class EngineStatus(
    val link: ConnectionState = ConnectionState.Connecting,
    /** Orbs on screen: the nodes heard so far this session. */
    val nodes: Int = 0,
    /** Root of the sounding key, for example `D`. */
    val key: String = "",
    /** Mode name of the sounding key, for example `Dorian`. */
    val mode: String = "",
    /** The form section and how full it is, for example `2 - gathering`. */
    val section: String = "",
    /** The last link or source failure, until it is dismissed or a retry succeeds. */
    val error: String? = null,
    /** The mesh-driven parameters in force; the Debug Panel in Settings lists them. */
    val params: ParamValues = ParamValues.NEUTRAL,
    /**
     * The way the cloud is actually turning: -1, 0 or +1; null before the first frame. The Debug Panel shows it next
     * to the target.
     */
    val turningDirection: Int? = null,
    /** Active music genre identifier (e.g. `ambient`). */
    val genreId: String = Genres.default.id,
    /** Active music genre display name (e.g. `Ambient`). */
    val genreName: String = Genres.default.name,
    /** Short serif headline for the HUD; when blank, the HUD formats `key` and `mode`. */
    val headline: String = "",
    /** Packets held back this session because their sender was over its rate. */
    val limitedTotal: Long = 0,
    /** The senders held back most, most first; the Debug Panel lists them. */
    val limited: List<LimitedSender> = emptyList(),
)

/** Whether the radio link is up: everything but `Connecting` and `Lost` shows the field in full color. */
internal fun isLinked(
    state: ConnectionState
): Boolean = state != ConnectionState.Connecting && state != ConnectionState.Lost

/** What one composer tick hands the main thread: the notes to show and the state to display. */
private class TickResult(
    val notes: List<NoteEvent>,
    val texture: Texture?,
    val minuteOfDay: Int,
    val status: MusicStatus,
    val params: ParamValues,
    val batteryMoved: Int,
)

/**
 * The engine's clock: the composer fills [lookaheadMillis] ahead every [tickMillis], reading wall time from [now], on
 * [composerContext]. [elapsed] is a monotonic clock that paces each sender's rate limit. Tests pass a virtual clock
 * and dispatcher.
 */
class EngineTiming(
    val lookaheadMillis: Int,
    val tickMillis: Long = 100,
    val now: () -> Long = ::nowMillis,
    val composerContext: CoroutineContext = Dispatchers.Default,
    val elapsed: () -> Long = monotonicMillis(),
)

/**
 * What an engine does besides playing: [pinFormFull] holds the long form at its full level (demo mode), [failureText]
 * turns a failed link open into the line the person sees (the raw exception goes to the log only), [midi] opens a MIDI
 * output at the sink's rate that also plays the music: the engine opens it when it starts running and closes it once
 * everything it started has stopped. While that output is open, [midiMutesBuiltIn] silences the built-in synth; an
 * output that fails to open leaves it playing. With [builtInSynth] false the built-in synth is left out entirely:
 * nothing is scheduled on it or rendered, and the sink gets silence, for a sink that only keeps time. [genre] selects
 * the pluggable composer and synthesizer pair the session starts on (defaults to [Genres.default]);
 * setting [AmbientEngine.genre] moves to another while it plays. [pins] holds parameters at a value from the start
 * (`--tune`); [AmbientEngine.pins] changes them while it plays. [onSinkStall], when set, is called once if the sink
 * stops pulling audio ([SinkWatchdog]), so an install can exit and be restarted. [lights] is a strip of LEDs the
 * scene is also painted on, opened and closed with the MIDI output.
 */
@Suppress("LongParameterList") // Each option has a default; callers name the few they set.
class EngineOptions(
    val pinFormFull: Boolean = false,
    val failureText: (Throwable) -> String = { unreachableText(null) },
    val midi: ((sampleRate: Int) -> MidiLiveOutput?)? = null,
    val midiMutesBuiltIn: Boolean = true,
    val builtInSynth: Boolean = true,
    val genre: MusicGenre = Genres.default,
    val visual: SceneVisual = Visuals.default,
    val pins: ParamPins = ParamPins.NONE,
    val onSinkStall: (() -> Unit)? = null,
    val lights: LightStrip? = null,
)

/**
 * A strip of [leds] LEDs the scene is painted on; [open] makes its output when the engine starts, null if none.
 * [permit] runs beside the painting, so a permission prompt it shows never holds up the music.
 */
class LightStrip(val leds: Int, val permit: suspend () -> Unit = {}, val open: () -> LightOutput?)

/**
 * MeshSource -> Composer -> Synth -> AudioSink on one clock: the count of frames the synth has rendered. A dedicated
 * coroutine on [composerContext] owns the composer: events reach it through a channel, and each tick it fills
 * `[rendered, rendered + lookahead)`, hands the notes to the synth and the same notes back to the main thread
 * through a second channel. The scene and the status are touched only by the coroutine that calls [run]. A packet's
 * ripple fires when the sink's playback frame reaches the frame its note was scheduled for. The engine starts silent:
 * the app raises [volume].
 */
class AmbientEngine(
    private val source: MeshSource,
    private val sink: AudioSink,
    seed: Long,
    timing: EngineTiming,
    options: EngineOptions = EngineOptions(),
) {
    private val failureText = options.failureText
    private val openMidi = options.midi
    private val onSinkStall = options.onSinkStall
    private val lightStrip = options.lights
    private val painter = lightStrip?.let { StripPainter(sink.sampleRate) }

    @Volatile private var midi: MidiLiveOutput? = null

    /** The composer whose notes MIDI last took; another means the genre changed and its tempo ends. */
    private var midiComposer: MusicComposer? = null

    @Volatile private var builtInSilent = false
    private val midiMutesBuiltIn = options.midiMutesBuiltIn
    private val builtInSynth = options.builtInSynth
    private val tickMillis = timing.tickMillis
    private val now = timing.now
    private val elapsed = timing.elapsed
    private val senderLimit = SenderLimit()
    private val composerContext = timing.composerContext
    private val sampleRate = sink.sampleRate
    private val lookaheadFrames = timing.lookaheadMillis.toLong() * sampleRate / MILLIS_PER_SECOND
    private val tickFrames = tickMillis * sampleRate / MILLIS_PER_SECOND
    private val channels = sink.layout.channels
    private val deck = GenreDeck(options.genre, seed, sampleRate, ComposerOptions(options.pinFormFull), sink.layout)
    private val rendered = AtomicLong(0L)
    private val gainBits = AtomicInt(0f.toRawBits())
    private var smoothedGain = 0f
    private val inbound = Channel<MeshEvent>(Channel.UNLIMITED)
    private val outbound = Channel<TickResult>(Channel.UNLIMITED)
    private val link = MutableStateFlow(ConnectionState.Connecting)
    private val tally = Tally()

    @Volatile
    private var batteryMoved = 0
    private val coverage = CoverageReporter(write = { Log.i(TAG, it) }, extra = { " batt_moved=$batteryMoved" })
    private var notesThisMinute = 0
    private var limitedThisMinute = 0
    private var nextSummaryMillis = Long.MIN_VALUE
    private var lastLogged = ""

    /** Drawn by [org.meshtastic.aether.visual.AmbientScene]; only the [run] coroutine and the frame loop touch it. */
    val scene = SceneModel(sampleRate, options.visual).also { it.linked = false }

    var status by mutableStateOf(EngineStatus(genreId = options.genre.id, genreName = options.genre.name))
        private set

    /** The lights this session is sending to, null with none; read from the settings pane. */
    @Volatile var lightOutput: LightOutput? = null
        private set

    /** What the composer thread reads each tick; [pins] writes it. */
    @Volatile private var composerPins = options.pins
    private val pinState = mutableStateOf(options.pins)

    /**
     * The parameters held at a value for this session in place of what the mesh drives, within the engine's comfort
     * ranges: `--tune` sets them at the start and the Debug Panel's pins while it plays. The composer takes a change
     * at its next tick, and a genre switched to takes the same pins. They end with the session.
     */
    var pins: ParamPins
        get() = pinState.value
        set(value) {
            if (value == pinState.value) return
            pinState.value = value
            composerPins = value
            Log.i(TAG, "pins ${value.format().ifEmpty { "none" }}")
        }

    /** The last texture the composer set; the scene's background drift follows its detune and noise. */
    var texture: Texture? = null
        private set

    /** Master volume 0..1, applied after the synth's limiter with a short glide; silent until set. */
    var volume: Float
        get() = Float.fromBits(gainBits.load())
        set(v) = gainBits.store(v.coerceIn(0f, 1f).toRawBits())

    /**
     * Headphone mix: dry voices placed to the side of the head, eased in over a fraction of a second; stereo when
     * false.
     */
    var headphones: Boolean by deck::headphones

    private val gainGlide = (1.0 - exp(-1.0 / (sampleRate * GAIN_GLIDE_SECONDS))).toFloat()

    @Volatile
    private var orbCount = 0

    private val renderer = BlockRenderer { out, frames ->
        val target = if (!builtInSynth || builtInSilent) 0f else Float.fromBits(gainBits.load())
        var g = smoothedGain
        if (!builtInSynth || (g == 0f && target == 0f)) {
            out.fill(0f, 0, channels * frames)
            deck.skip(frames)
            rendered += frames.toLong()
            return@BlockRenderer
        }
        deck.render(out, frames)
        for (i in 0 until frames) {
            g += (target - g) * gainGlide
            if (abs(target - g) < GAIN_SNAP) g = target
            for (c in channels * i until channels * (i + 1)) out[c] *= g
        }
        smoothedGain = g
        rendered += frames.toLong()
    }

    /**
     * The genre playing, or fading in. Setting another moves the piece to it at the composer's next tick: the new genre
     * starts from its own opening while the old one fades out over [GENRE_FADE_SECONDS], with no cut. A genre set
     * during a fade waits for it to end, and only the latest counts. MIDI follows the new genre at once.
     */
    var genre: MusicGenre
        get() = deck.genre
        set(next) = deck.request(next)

    /**
     * The visual the scene is drawn with, or fading to. Setting another hands the scene over to it node by node over
     * [SceneModel.FADE_SECONDS]; set it on the thread that runs the frame loop.
     */
    var visual: SceneVisual
        get() = scene.chosen
        set(next) = scene.switchTo(next)

    /** The speakers the output took: the ones asked for when it has them, else stereo. */
    val layout: ChannelLayout get() = sink.layout

    /** The sink's playback frame: the clock the scene is drawn on. */
    fun playbackFrame(): Long = sink.playbackFrame()

    /** [playbackFrame] in seconds. */
    fun playbackSeconds(): Double = playbackFrame().toDouble() / sampleRate

    /**
     * Runs until cancelled; [afterStart] opens a live link once the sink and source collector are up. A failure is
     * shown and retried with backoff, and a lost link is re-opened the same way.
     */
    suspend fun run(afterStart: suspend () -> Unit = {}): Nothing {
        val output = openMidi?.invoke(sampleRate)
        midi = output
        builtInSilent = output != null && midiMutesBuiltIn
        val lights = lightStrip?.open?.invoke()
        lightOutput = lights
        try {
            runPlaying(afterStart, lights)
        } finally {
            lightOutput = null
            lights?.let {
                it.close()
                Log.i(TAG, "lights ${it.name} closed")
            }
            // runPlaying returns only once the composer, the output's one user, has stopped, started or not.
            output?.let {
                it.close()
                Log.i(TAG, "midi ${it.name} closed: ${it.stats.notes} notes, ${it.stats.fallbacks} fallbacks")
            }
        }
    }

    private suspend fun runPlaying(afterStart: suspend () -> Unit, lights: LightOutput?): Nothing = coroutineScope {
        NodeAllowance.nodes = NodeAllowance.FLOOR
        Log.i(TAG, "start sampleRate=$sampleRate lookaheadMs=${lookaheadFrames * MILLIS_PER_SECOND / sampleRate}")
        if (!pins.isEmpty) Log.i(TAG, "pins ${pins.format()}")
        val firstTick = CompletableDeferred<Unit>()
        launch(composerContext) { composerLoop(firstTick) }
        firstTick.await()
        sink.start(renderer)
        try {
            onSinkStall?.let { stall -> launch(composerContext) { watchSink(rendered::load, elapsed, stall) } }
            launch { for (r in outbound) apply(r) }
            val strip = lightStrip
            if (lights != null && strip != null && painter != null) {
                launch { strip.permit() }
                launch { paintLights(scene, sink::playbackFrame, LightJob(lights, strip.leds, painter)) }
            }
            launch {
                // Five sources and the packet mapping feed this; any failure stops input with a banner, not the audio.
                @Suppress("TooGenericExceptionCaught")
                try {
                    source.events.collect { onEvent(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "mesh source failed", e)
                    status = status.copy(error = SOURCE_FAILED)
                }
            }
            launch { keepLinkOpen(afterStart) }
            awaitCancellation()
        } finally {
            sink.stop()
            Log.i(TAG, "stop")
        }
    }

    private suspend fun keepLinkOpen(open: suspend () -> Unit) {
        val backoff = Backoff()
        while (true) {
            // Transports vary per platform; a failure retries with backoff instead of tearing down audio.
            @Suppress("TooGenericExceptionCaught")
            try {
                open()
                status = status.copy(error = null)
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "link open failed", e)
                status = status.copy(error = failureText(e))
                delay(backoff.next())
            }
        }
        // Only Connected and Lost steer the reopen: the Connecting a reopen itself causes must not cancel it.
        link.filter { it == ConnectionState.Connected || it == ConnectionState.Lost }.collectLatest { state ->
            when (state) {
                ConnectionState.Connected -> backoff.reset()
                ConnectionState.Lost -> while (true) {
                    delay(backoff.next())
                    Log.i(TAG, "link lost, reopening")
                    @Suppress("TooGenericExceptionCaught")
                    try {
                        open()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "reopen failed", e)
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * Main thread: the scene sees the event now, the composer on its next tick. Both see a packet over its sender's
     * rate marked limited, so every genre and the scene hold it back alike while the mood still counts it.
     */
    private fun onEvent(received: MeshEvent) {
        val e = senderLimit.pass(received, elapsed())
        if (e is MeshEvent.PacketHeard && e.limited && senderLimit.limitedOf(e.from) == 1) {
            Log.i(TAG, "rate limit: holding back ${nodeId(e.from)}")
        }
        if (e !is MeshEvent.Connection) Log.d(MESH_TAG) { describeEvent(e) }
        val due = if (e is MeshEvent.PacketHeard) {
            deck.composer.estimateDueFrame(rendered.load(), tickFrames, sampleRate)
        } else {
            0L
        }
        scene.onEvent(e, due)
        inbound.trySend(e)
        if (e is MeshEvent.Connection) {
            if (e.state != status.link) Log.i(TAG, "link ${status.link} -> ${e.state}")
            status = status.copy(link = e.state)
            scene.linked = isLinked(e.state)
            link.value = e.state
        }
    }

    /** Main thread: shows what the composer scheduled. */
    private fun apply(r: TickResult) {
        for (n in r.notes) {
            scene.onNote(n, n.atFrame)
            painter?.onNote(n)
        }
        val genre = deck.genre
        if (genre.id != status.genreId) status = status.copy(genreId = genre.id, genreName = genre.name)
        r.texture?.let {
            texture = it
            scene.onTexture(it)
        }
        scene.minuteOfDay = r.minuteOfDay
        scene.reducedMotion = ReducedMotion.enabled
        scene.onParams(r.params)
        batteryMoved = r.batteryMoved
        val nodes = scene.orbs.size
        orbCount = nodes
        // Sorting the senders only when another packet was held back keeps a quiet tick cheap.
        val limited = if (senderLimit.limitedTotal == status.limitedTotal) {
            status.limited
        } else {
            senderLimit.mostLimited(LIMITED_SHOWN)
        }
        status = status.copy(
            nodes = nodes,
            key = r.status.key,
            mode = r.status.mode,
            section = r.status.section,
            headline = r.status.headline,
            params = r.params,
            turningDirection = scene.visual.turningDirection,
            limitedTotal = senderLimit.limitedTotal,
            limited = limited,
        )
    }

    private suspend fun composerLoop(firstTick: CompletableDeferred<Unit>) {
        tick()
        firstTick.complete(Unit)
        while (true) {
            delay(tickMillis)
            tick()
        }
    }

    /** Composer coroutine only. */
    private fun tick() {
        while (true) {
            val e = inbound.tryReceive().getOrNull() ?: break
            deck.onEvent(e)
            coverage.onEvent(e, now())
            if (e is MeshEvent.PacketHeard) {
                tally.add(e.kind)
                if (e.limited) limitedThisMinute++
            }
        }
        val ms = now()
        coverage.tick(ms)
        deck.step(ms)
        val composer = deck.composer
        composer.pins = composerPins
        val moment = localMoment(ms)
        val renderedNow = rendered.load()
        val out = composer.advance(renderedNow, lookaheadFrames, moment)
        val leaving = deck.advanceLeaving(renderedNow, lookaheadFrames, moment)
        if (builtInSynth) deck.schedule(out, leaving)
        midi?.let {
            it.gain = Float.fromBits(gainBits.load())
            if (composer !== midiComposer) {
                if (midiComposer != null) it.endTempo()
                midiComposer = composer
            }
            it.schedule(out)
            it.pump(renderedNow, sink.playbackTimestamp())
        }
        notesThisMinute += out.notes.size
        var texture: Texture? = null
        for (c in out.controls) if (c is ControlEvent.SetTexture) texture = c.texture
        val labels = composer.statusAt(renderedNow, moment)
        val params = composer.params()
        val batteryMoved = composer.moodSnapshot().batteryMovedNodes
        val notes = if (leaving == null) out.notes else out.notes + leaving.notes
        outbound.trySend(TickResult(notes, texture, moment.minuteOfDay, labels, params, batteryMoved))
        logSummary(ms, labels)
    }

    /** One line a minute: what was heard, how much was scheduled, and the key, mode and section in force. */
    private fun logSummary(ms: Long, labels: MusicStatus) {
        if (nextSummaryMillis == Long.MIN_VALUE) nextSummaryMillis = ms + SUMMARY_MILLIS
        if (ms < nextSummaryMillis) return
        nextSummaryMillis = ms + SUMMARY_MILLIS
        // Taken here rather than on the main thread's own minute, so the frames are the same minute as the rest of the
        // line; FrameStats allows a report from another thread, at worst a frame off.
        val frames = scene.frameStats.takeReport()?.let { " " + it.format() }.orEmpty()
        Log.i(
            TAG,
            "minute genre=${deck.genre.id} heard=${tally.total} (${tally.describe()}) notes=$notesThisMinute " +
                "nodes=$orbCount link=${link.value} ${labels.key} ${labels.mode} " +
                "section=${labels.section} volume=$volume limited=$limitedThisMinute$frames",
        )
        tally.reset()
        notesThisMinute = 0
        limitedThisMinute = 0
        val shape = "${labels.key} ${labels.mode}"
        if (shape != lastLogged) {
            if (lastLogged.isNotEmpty()) Log.i(TAG, "key/mode $lastLogged -> $shape")
            lastLogged = shape
        }
    }

    private companion object {
        const val GAIN_GLIDE_SECONDS = 0.0104
        const val GAIN_SNAP = 1e-6f
        const val MILLIS_PER_SECOND = 1000
        const val SUMMARY_MILLIS = 60_000L
        const val LIMITED_SHOWN = 5
        const val TAG = "engine"
        const val MESH_TAG = "mesh"
        const val SOURCE_FAILED = "The connection stopped. Disconnect and connect again."
    }
}

private const val WATCHDOG_TAG = "engine"
private const val LIGHTS_TAG = "lights"
private const val LIGHT_FRAME_MILLIS = 33L
private const val LIGHT_STALE_SECONDS = 0.25
private const val RGB_CHANNELS = 3

/** A strip to paint: its [output], its [leds] and the [painter] that fills it. */
private class LightJob(val output: LightOutput, val leds: Int, val painter: StripPainter)

/**
 * Paints [scene] onto the strip about 30 times a second at the sink's [playbackFrame], on the thread that runs the
 * engine. With no view drawing the scene (headless, or an Android session whose window is closed), it advances the
 * scene itself.
 */
private suspend fun paintLights(scene: SceneModel, playbackFrame: () -> Long, job: LightJob): Nothing {
    val rgb = ByteArray(job.leds * RGB_CHANNELS)
    val driver = SceneDriver((scene.sampleRate * LIGHT_STALE_SECONDS).toLong())
    Log.i(LIGHTS_TAG, "lights ${job.output.name}: ${job.leds} LEDs")
    while (true) {
        val frame = playbackFrame()
        driver.advance(scene, frame)
        job.painter.paint(scene, frame, job.leds, rgb)
        job.output.show(rgb, job.leds)
        delay(LIGHT_FRAME_MILLIS)
    }
}

/** Calls [onStall] once the sink has pulled no more [frames] for [SinkWatchdog.STALL_MILLIS] on the [elapsed] clock. */
private suspend fun watchSink(frames: () -> Long, elapsed: () -> Long, onStall: () -> Unit) {
    val watchdog = SinkWatchdog()
    while (!watchdog.stalled(frames(), elapsed())) delay(SinkWatchdog.CHECK_MILLIS)
    Log.e(WATCHDOG_TAG, "audio output stalled: no frames taken for ${SinkWatchdog.STALL_MILLIS} ms at ${frames()}")
    onStall()
}
