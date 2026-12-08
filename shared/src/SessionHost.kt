package org.meshtastic.aether

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.aether.audio.createAudioSink
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.light.LightTarget
import org.meshtastic.aether.light.openLightOutput
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.midi.openLiveOutput
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.EngineOptions
import org.meshtastic.aether.ui.EngineTiming
import org.meshtastic.aether.ui.LightStrip
import org.meshtastic.aether.ui.Picks
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.fadeIn
import org.meshtastic.aether.ui.nowMillis

private const val FADE_STEP_MS = 33L

/**
 * Runs the session outside any composition, in [scope]: its engine, its link, the master volume and its fade-in, and a
 * pause the system media controls or audio focus hold. A window that goes away and comes back shows the same session.
 * Android keeps one for the life of the process; the other platforms tie it to their window.
 */
@Stable
class SessionHost internal constructor(private val scope: CoroutineScope, private val now: () -> Long) {
    constructor(scope: CoroutineScope) : this(scope, ::nowMillis)

    internal var running: RunningSession? by mutableStateOf(null)
        private set

    /** True while a session runs. */
    val isRunning: Boolean get() = running != null

    /** True while the session is held silent; never saved, and cleared when the session ends. */
    var paused by mutableStateOf(false)
        private set

    private var volume = 0f

    /** What the system media controls show for the running session; null while none runs. */
    val nowPlaying: NowPlaying?
        get() = running?.let { nowPlaying(it.picks, it.session.transport, it.engine.status.nodes) }

    /**
     * Plays [session] on [engine], fading in from silence, in place of any running session. It never passes through not
     * running, which would stop Android's foreground service under the new session. The session's picks start from what
     * the engine plays and the visual pinned in [settings], and are saved there as they change.
     */
    internal fun start(session: Session, engine: AmbientEngine, settings: Settings? = null) {
        val previous = running
        paused = false
        var active: RunningSession? = null
        val playing = engine.genre
        // A visual the engine starts on other than the genre's own was pinned, by the viewer or the --visual flag.
        val pinned = engine.visual.takeIf { it !== Visuals.matching(playing) } ?: Visuals.pinned(settings?.visual)
        val baseline = Picks(playing, pinned)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.job?.cancelAndJoin()
            val started = now()
            val current = checkNotNull(active)
            follow(current.picks, baseline, engine, settings)
            launch {
                while (current.fade < 1f) {
                    delay(FADE_STEP_MS)
                    current.fade = fadeIn(now() - started)
                    if (running === current) apply()
                }
            }
            try {
                engine.run(session.open)
            } finally {
                withContext(NonCancellable) { session.close() }
            }
        }
        val next = RunningSession(session, engine, job, this, Picks(playing, pinned))
        active = next
        running = next
        apply()
        job.start()
    }

    /** Ends the session: the link closes and the audio stops. */
    fun stop() {
        val current = running ?: return
        running = null
        paused = false
        current.job.cancel()
    }

    /** Moves the running session to the next genre, as the system media controls' skip asks. */
    fun nextGenre() {
        running?.picks?.nextGenre()
    }

    /** Moves the running session to the next visual the picker lists, as the system media controls ask. */
    fun nextVisual() {
        running?.picks?.nextVisual()
    }

    /** Silences the session or restores it, without touching the saved mute. */
    fun pause(value: Boolean) {
        if (running == null) return
        paused = value
        apply()
    }

    /** The viewer's volume, muted included; it sounds once the fade-in allows and no pause holds it. */
    internal fun setVolume(value: Float) {
        volume = value
        apply()
    }

    private fun apply() {
        val current = running ?: return
        current.engine.volume = if (paused) 0f else volume * current.fade
    }
}

/**
 * Hands the genre and visual picked to [engine] as they change from the [start] the engine was built with, and saves
 * the genre and the pinned visual to [settings], each only once it changed, so a launch flag's pick is never saved
 * unasked. A pick made before this runs, while the previous session closes, still counts.
 */
private fun CoroutineScope.follow(picks: Picks, start: Picks, engine: AmbientEngine, settings: Settings?) {
    launch {
        snapshotFlow { picks.genre }.dropWhile { it === start.genre }.collect {
            engine.genre = it
            settings?.genre = it.id
        }
    }
    launch { snapshotFlow { picks.visual }.dropWhile { it === start.visual }.collect { engine.visual = it } }
    launch {
        snapshotFlow { picks.pinnedVisual }.dropWhile { it === start.pinnedVisual }
            .collect { settings?.visual = it?.id }
    }
}

/** A session [sessions] is running, with the engine that plays it and the genre and visual picked for it. */
internal class RunningSession(
    val session: Session,
    val engine: AmbientEngine,
    val job: Job,
    val sessions: SessionHost,
    val picks: Picks,
) {
    internal var fade = 0f
}

/**
 * The strip [choice] names, null when it names none or an address that can't be read. Any session asks for the local
 * network permission, Demo Mode and MQTT included. A denial is logged and the output still opens: it keeps sending, and
 * looks the controller up again after a failed send.
 */
internal fun lightStrip(choice: LightChoice): LightStrip? {
    val target = choice.target?.let(LightTarget::parse) ?: return null
    val permit: suspend () -> Unit = {
        if (!ensureLocalNetworkPermission(ask = true)) Log.w("lights", "local network permission denied for $target")
    }
    return LightStrip(choice.leds, permit) { openLightOutput(target) }
}

/**
 * The engine for [session] as [env] asks: its MIDI output when one is chosen, the lights when they are, the genre it
 * starts on as its music generator, the output asked for its speakers (stereo where the device has fewer), and the
 * visual it draws.
 */
internal fun createEngine(session: Session, env: AppEnvironment): AmbientEngine {
    val midi = env.midiChoice()
    val platform = env.platform
    return AmbientEngine(
        session.source,
        createAudioSink(env.speakers()),
        session.seed,
        EngineTiming(platform.lookaheadMillis),
        EngineOptions(
            pinFormFull = session.demo,
            failureText = session.failureText,
            midi = midi.output?.let { name -> { rate -> openLiveOutput(name, rate, midi) } },
            midiMutesBuiltIn = !midi.playAlongside,
            genre = env.startingGenre(),
            visual = env.startingVisual(),
            onSinkStall = env.onAudioStall,
            pins = env.tune,
            lights = lightStrip(env.lightChoice()),
        ),
    ).also { platform.resumeAudio() }
}
