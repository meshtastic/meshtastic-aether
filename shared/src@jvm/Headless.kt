package org.meshtastic.aether

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.AudioStreamServer
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.audio.ClockSink
import org.meshtastic.aether.audio.createAudioSink
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.midi.MidiChoice
import org.meshtastic.aether.midi.MidiLiveOutput
import org.meshtastic.aether.midi.midiOutputNames
import org.meshtastic.aether.midi.openLiveOutput
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.EngineOptions
import org.meshtastic.aether.ui.EngineTiming
import org.meshtastic.aether.ui.LaunchArgs
import org.meshtastic.aether.ui.LinkChoice
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.parseLaunchArgs
import org.meshtastic.aether.ui.resolveBrightness
import org.meshtastic.aether.video.ffmpegAvailable
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

private const val TAG = "headless"
private const val EXIT_USAGE = 2
private const val STOP_WAIT_MILLIS = 3_000L
internal const val STREAM_RATE = 48_000
private const val MAX_PORT = 65_535
private const val BAD_PORT = -1

/** The port `--stream` serves on when no port follows it. */
internal const val DEFAULT_STREAM_PORT = 8000

/**
 * What goes over the network: the built-in synth to the `--stream` port and the `--video` (neither is the speakers),
 * and the scene to the [lights].
 */
internal data class StreamTargets(
    val port: Int? = null,
    val video: VideoPlan? = null,
    val lights: LightChoice = LightChoice(),
)

/**
 * What a headless run plays: the connection, the MIDI choices with the output to play to (null for none), and where
 * the built-in synth is streamed ([targets]; none for the speakers).
 */
internal class HeadlessPlan(
    val link: LinkChoice,
    val midi: MidiChoice,
    val targets: StreamTargets = StreamTargets(),
    val genre: MusicGenre = Genres.default,
    /** The speakers asked for: the `--stream` WAV carries exactly these, the speakers as many as the device takes. */
    val channels: ChannelLayout = ChannelLayout.Stereo,
    /** The `--tune` flags' pins, held for the run. */
    val pins: ParamPins = ParamPins.NONE,
) {
    /** The lights: the `--wled` and `--wled-leds` flags', else the saved ones. */
    val lights: LightChoice get() = targets.lights

    /** The `--stream` port; null without the flag. */
    val streamPort: Int? get() = targets.port

    /** The `--video` picture, look and push target; null for sound only. */
    val video: VideoPlan? get() = targets.video

    /** Where the music goes besides MIDI: a stream port, a video, or both; neither means the speakers. */
    val streamed: Boolean get() = streamPort != null || video != null

    /** No sound card and no stream: MIDI plays on its own, so a clock keeps time and the built-in synth is left out. */
    val midiOnly: Boolean get() = !streamed && midi.output != null && !midi.playAlongside
}

/** A plan, or the line that says why there is none. */
internal sealed interface HeadlessResolution {
    class Ready(val plan: HeadlessPlan) : HeadlessResolution

    class Refused(val message: String) : HeadlessResolution
}

/** Why a headless run stops before it plays; the message is shown as it is. */
internal class Refusal(message: String, cause: Throwable? = null) : Exception(message, cause)

/** `--stream [PORT]`: the port, [DEFAULT_STREAM_PORT] when none follows, null without the flag, [BAD_PORT] if bad. */
private fun streamPort(args: Array<String>): Int? = args.indexOf("--stream").takeIf { it >= 0 }?.let { at ->
    when (val value = args.getOrNull(at + 1)?.takeUnless { it.startsWith("--") }) {
        null -> DEFAULT_STREAM_PORT
        else -> value.toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: BAD_PORT
    }
}

/** What in the flags themselves stops a headless run, before any connection or output is looked at. */
private fun flagRefusal(launch: LaunchArgs, stream: Int?, video: String?): String? = when {
    launch.error != null -> launch.error
    stream == BAD_PORT -> "Cannot use --stream: expected a port from 1 to 65535, or none for $DEFAULT_STREAM_PORT."
    launch.ask -> "Cannot use --ask with --headless: there is no screen to ask on."
    else -> video
}

/** What in the connection and the MIDI output stops a headless run. */
private fun targetRefusal(link: LinkChoice?, output: String?, outputs: List<String>): String? = when {
    link == null -> "No connection to open: add --demo, --replay, --tcp host[:port], --serial PORT or --mqtt [BROKER]."

    link is LinkChoice.Ble -> "Bluetooth needs the connect screen: use --tcp, --serial or --mqtt with --headless."

    output != null && outputs.none { it == output || it.contains(output, ignoreCase = true) } ->
        "No MIDI output matches \"$output\". Outputs: ${outputs.joinToString().ifEmpty { "none" }}."

    else -> null
}

/**
 * The headless plan for [args]: the launch flag's connection, else [savedLink]; the `--midi` output, else the saved
 * one, which must be among [outputs] (exactly, or the first that contains it ignoring case, as the output opens).
 * Bluetooth needs the connect screen's scan, and `--ask` has no screen to ask on. The genre is the `--genre` flag's,
 * else the [saved] genre id when this build lists it; the video's visual and brightness come the same way.
 */
internal fun headlessPlan(
    args: Array<String>,
    savedLink: LinkChoice?,
    savedMidi: MidiChoice,
    outputs: List<String>,
    saved: SavedLook = SavedLook(),
): HeadlessResolution {
    val launch = parseLaunchArgs(args)
    val midi = launch.midi?.let { savedMidi.copy(output = it) } ?: savedMidi
    val link = launch.link ?: savedLink
    val stream = streamPort(args)
    val (asked, videoRefusal) = videoPlan(args, stream)
    val refusal = flagRefusal(launch, stream, videoRefusal) ?: targetRefusal(link, midi.output, outputs)
    val genre = Genres.starting(launch.genre, saved.genre)
    val video = asked?.copy(
        visual = Visuals.starting(launch.visual, saved.visual, genre),
        brightness = resolveBrightness(launch.brightness, saved.brightness, fullscreenLaunch = false),
    )
    return when {
        refusal != null -> HeadlessResolution.Refused(refusal)

        link == null -> HeadlessResolution.Refused("No connection to open.")

        else -> HeadlessResolution.Ready(
            HeadlessPlan(
                link = link,
                midi = midi,
                targets = StreamTargets(
                    stream,
                    video,
                    saved.lights.copy(
                        target = launch.wled?.toString() ?: saved.lights.target,
                        leds = launch.wledLeds ?: saved.lights.leds,
                    ),
                ),
                genre = genre,
                channels = launch.channels ?: ChannelLayout.Stereo,
                pins = launch.tune,
            ),
        )
    }
}

/**
 * Plays with no window: the connection the flags or the saved settings name, to the MIDI output they name, and the
 * built-in synth to the `--stream` port or the speakers. MIDI alone needs no sound card and skips the built-in synth,
 * unless the saved settings play it alongside. It runs until the process is stopped; Ctrl-C or SIGTERM ends the
 * session, which closes the connection and ends every MIDI note. An output that stops taking audio for
 * [org.meshtastic.aether.audio.SinkWatchdog.STALL_MILLIS] exits with [EXIT_AUDIO_STALLED] so a service manager restarts
 * the run. Returns the exit status for a refused plan.
 */
fun runHeadless(args: Array<String>): Int {
    val settings = Settings(createKeyValueStore())
    return try {
        val r = headlessPlan(
            args,
            settings.link,
            settings.midi,
            midiOutputNames(),
            SavedLook(settings.genre, settings.visual, settings.brightness, settings.lights),
        )
        when (r) {
            is HeadlessResolution.Refused -> throw Refusal(r.message)

            is HeadlessResolution.Ready -> {
                if (r.plan.video != null && !ffmpegAvailable()) {
                    throw Refusal(
                        "--video needs ffmpeg: install it (apt install ffmpeg, brew install ffmpeg) and try again.",
                    )
                }
                play(r.plan)
            }
        }
        0
    } catch (e: Refusal) {
        System.err.println(e.message)
        EXIT_USAGE
    }
}

private fun play(plan: HeadlessPlan) {
    val stream = plan.streamPort?.let { openStream(it, plan.channels) }
    var output: org.meshtastic.aether.midi.MidiLiveOutput? = null
    var video: VideoOut? = null
    try {
        video = plan.video?.let { openVideo(it, plan.channels, stream) }
        val sink = sinkFor(plan, tapFor(stream, video?.encoder))
        val midi = plan.midi
        // Opened here rather than by the engine, so an output that won't open stops the run instead of playing nothing.
        output = midi.output?.let { name ->
            openLiveOutput(name, sink.sampleRate, midi) ?: throw Refusal("Couldn't open the MIDI output \"$name\".")
        }
        val session = sessionFor(plan.link)
        val engine = AmbientEngine(
            session.source,
            sink,
            session.seed,
            EngineTiming(getPlatform().lookaheadMillis),
            EngineOptions(
                pinFormFull = session.demo,
                failureText = session.failureText,
                midi = output?.let { o -> { _ -> o } },
                midiMutesBuiltIn = !plan.streamed && !midi.playAlongside,
                builtInSynth = !plan.midiOnly,
                genre = plan.genre,
                onSinkStall = ::exitOnAudioStall,
                pins = plan.pins,
                visual = plan.video?.visual ?: Visuals.default,
                lights = lightStrip(plan.lights),
            ),
        )
        logTargets(output, stream, speakers = !plan.midiOnly && !plan.streamed, plan.genre)
        video?.let { logVideo(it, stream) }
        if (!plan.midiOnly) Log.i(TAG, "channels=${sink.layout.label}")
        // One thread runs the engine, as the window's main thread does: one coroutine touches the scene at a time.
        runBlocking {
            val host = SessionHost(this)
            host.start(session, engine)
            host.setVolume(1f)
            val job = host.running?.job
            val videoJob = video?.let { v -> launchVideo(v, engine) }
            Runtime.getRuntime().addShutdownHook(
                Thread({
                    videoJob?.cancel()
                    job?.cancel()
                    runBlocking { withTimeoutOrNull(STOP_WAIT_MILLIS) { job?.join() } }
                    video?.close()
                    stream?.close()
                }, "aether-headless-exit"),
            )
        }
    } catch (e: Refusal) {
        output?.close()
        video?.close()
        stream?.close()
        throw e
    }
}

/** A wall clock that hands its blocks to [tap] when anything streams, a clock alone for MIDI, else the speakers. */
private fun sinkFor(plan: HeadlessPlan, tap: ((FloatArray, Int) -> Unit)?): AudioSink = when {
    tap != null -> ClockSink(STREAM_RATE, tap = tap, layout = plan.channels)
    plan.midiOnly -> ClockSink()
    else -> createAudioSink(plan.channels)
}

private fun openStream(port: Int, layout: ChannelLayout): AudioStreamServer = try {
    AudioStreamServer(port, STREAM_RATE, layout)
} catch (e: IOException) {
    Log.e(TAG, "could not serve on port $port", e)
    throw Refusal("Couldn't serve the stream on port $port: ${e.message}. Pick another port with --stream PORT.", e)
}

private fun logTargets(output: MidiLiveOutput?, stream: AudioStreamServer?, speakers: Boolean, genre: MusicGenre) {
    Log.i(TAG, "genre=${genre.id}")
    output?.let { Log.i(TAG, "playing to MIDI ${it.name}") }
    when {
        stream != null -> Log.i(TAG, "streaming at http://${hostName()}:${stream.port}/")
        speakers -> Log.i(TAG, "playing to the speakers")
    }
}

/** This machine's name for the stream's address, or `localhost` where it has none to give. */
internal fun hostName(): String = try {
    InetAddress.getLocalHost().hostName
} catch (e: UnknownHostException) {
    Log.d(TAG, "no host name: ${e.message}")
    "localhost"
}
