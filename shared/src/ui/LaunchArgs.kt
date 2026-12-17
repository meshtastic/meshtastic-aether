package org.meshtastic.aether.ui

import org.meshtastic.aether.Genres
import org.meshtastic.aether.Visuals
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.light.LightTarget
import org.meshtastic.aether.log.Level
import org.meshtastic.aether.log.parseLevel
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.visual.SceneVisual

/**
 * What the command line asked for: a link to open, an argument that could not be read, fullscreen, a brightness level
 * (0 to 1, the slider's own scale), whether to ask, a MIDI output, a music genre, speakers, a visual and kiosk mode.
 */
data class LaunchArgs(
    val link: LinkChoice?,
    val error: String?,
    val fullscreen: Boolean,
    val brightness: Float? = null,
    val ask: Boolean = false,
    val midi: String? = null,
    val genre: MusicGenre? = null,
    /** The `--channels` flag's speaker layout; null plays stereo. */
    val channels: ChannelLayout? = null,
    /** The `--visual` flag's visual; null draws the saved one. */
    val visual: SceneVisual? = null,
    /** The `--kiosk` flag: Settings and Disconnect are hidden, for a public install. */
    val kiosk: Boolean = false,
    /** The `--tune` flags' pins, held for every session this launch starts; none by default. */
    val tune: ParamPins = ParamPins.NONE,
    /** The `--wled` flag's light controller, in place of the saved one; null keeps the saved one. */
    val wled: LightTarget? = null,
    /** The `--wled-leds` flag's LED count, in place of the saved one; null keeps the saved one. */
    val wledLeds: Int? = null,
)

/** The `--log-level` asked for, or null for the build's default or a bad value, which [parseLaunchArgs] reports. */
fun launchLogLevel(args: Array<String>): Level? = valueAfter(args, "--log-level")?.let(::parseLevel)

/** A deep link's connection among [args], which the connect screen asks about before connecting; null for none. */
fun launchPrompt(args: Array<String>): LinkChoice? =
    (args.firstNotNullOfOrNull(::parseDeepLink) as? DeepLink.Connect)?.link

/** Highest level `--brightness` takes as a number. */
private const val BRIGHTNESS_PERCENT = 100

/** A `--brightness` value, 0 to 100 (a trailing `%` is fine), as a slider level 0 to 1; null for anything else. */
fun parseBrightness(text: String): Float? = text.trim().removeSuffix("%").trim().toIntOrNull()
    ?.takeIf { it in 0..BRIGHTNESS_PERCENT }
    ?.let { it.toFloat() / BRIGHTNESS_PERCENT }

/**
 * The brightness to start at: the launch flag's level, else the saved level, else the top for a fullscreen launch,
 * else [Brightness.DEFAULT].
 */
fun resolveBrightness(flag: Float?, saved: Float?, fullscreenLaunch: Boolean): Float = flag ?: saved
    ?: if (fullscreenLaunch) Brightness.FULLSCREEN else Brightness.DEFAULT

/**
 * `--demo` starts the demo, `--serial PORT` opens a USB serial radio, `--tcp host[:port]` connects at launch (port
 * defaults to the phone API's 4403), `--mqtt [BROKER]` listens to an MQTT broker (the public one when no broker
 * follows) under `--mqtt-topic ROOT` (`msh/US` by default), `--replay` loops the bundled capture, `--fullscreen` opens
 * fullscreen, `--brightness 0-100` sets the starting brightness, `--ask` ignores the saved link and any `--demo`,
 * `--replay`, `--tcp` or `--mqtt` and shows the connect screen, `--midi NAME` also plays to the MIDI output whose name
 * is or contains NAME, `--log-level debug|info|warn|error` overrides the build's log level, `--channels 2.0|5.1|7.1`
 * asks for surround output (stereo when the device has fewer channels), `--visual ID` draws the scene with that
 * visual, `--tune KEY=VALUE[,KEY=VALUE]` (repeatable) holds Debug Panel parameters at a value for each session, and
 * `--kiosk` hides Settings and Disconnect, and `--wled host[:port]` paints the scene on the WLED strip there, of
 * `--wled-leds N` LEDs. A bad `--tcp`, `--mqtt`, `--brightness`, `--log-level`, `--genre`, `--channels`, `--visual`,
 * `--tune`, `--wled` or `--wled-leds` value is an error to show, not a choice. A deep link ([parseDeepLink]) among the
 * arguments shows the connect screen, as `--ask` does; [launchPrompt] reads the connection it asks about.
 */
fun parseLaunchArgs(args: Array<String>): LaunchArgs {
    val fullscreen = "--fullscreen" in args
    val ask = "--ask" in args || args.any { parseDeepLink(it) != null }
    val brightnessValue = valueAfter(args, "--brightness")
    val brightness = brightnessValue?.let(::parseBrightness)
    val levelValue = valueAfter(args, "--log-level")
    val logLevel = launchLogLevel(args)
    val genreValue = valueAfter(args, "--genre")
    val genre = genreValue?.let(Genres::byId)
    val channelsValue = valueAfter(args, "--channels")
    val channels = channelsValue?.let(ChannelLayout::parse)
    val visualValue = valueAfter(args, "--visual")
    val visual = visualValue?.let(Visuals::byId)
    val tuneValues = args.indices.filter { args[it] == "--tune" }.map { args.getOrNull(it + 1).orEmpty() }
    val tune = ParamPins.parse(tuneValues)
    val lights = lightFlags(valueAfter(args, "--wled"), valueAfter(args, "--wled-leds"))
    val launch = when {
        brightnessValue != null && brightness == null ->
            LaunchLink(null, "Cannot use --brightness \"$brightnessValue\": expected a level from 0 to 100.")

        levelValue != null && logLevel == null ->
            LaunchLink(null, "Cannot use --log-level \"$levelValue\": expected debug, info, warn or error.")

        genreValue != null && genre == null ->
            LaunchLink(null, "Cannot use --genre \"$genreValue\": expected ${Genres.idList()}.")

        channelsValue != null && channels == null ->
            LaunchLink(null, "Cannot use --channels \"$channelsValue\": expected 2.0, 5.1 or 7.1.")

        visualValue != null && visual == null ->
            LaunchLink(null, "Cannot use --visual \"$visualValue\": expected ${Visuals.idList()}.")

        tune.isFailure -> LaunchLink(
            null,
            "Cannot use --tune \"${tuneValues.joinToString(",")}\": ${tune.exceptionOrNull()?.message}; " +
                "${ParamPins.usage()}.",
        )

        else -> launchLink(args, lights.error)
    }
    val midi = valueAfter(args, "--midi")?.trim()?.takeIf { it.isNotEmpty() }
    return LaunchArgs(
        launch.link,
        launch.error,
        fullscreen,
        brightness,
        ask,
        midi,
        genre,
        channels,
        visual,
        tune = tune.getOrDefault(ParamPins.NONE),
        kiosk = "--kiosk" in args,
        wled = lights.target,
        wledLeds = lights.leds,
    )
}

/** The link a launch flag asks for, or the error its bad value is; both null when no flag names a link. */
private class LaunchLink(val link: LinkChoice?, val error: String?)

/** The argument after [flag], empty when the flag ends the line; null when [flag] is absent. */
private fun valueAfter(args: Array<String>, flag: String): String? {
    val at = args.indexOf(flag)
    return if (at >= 0) args.getOrNull(at + 1).orEmpty() else null
}

/** [flagError] first, then `--serial` wins over `--tcp`, then `--mqtt`, `--demo` and `--replay`. */
private fun launchLink(args: Array<String>, flagError: String?): LaunchLink {
    val serial = valueAfter(args, "--serial")
    val tcp = valueAfter(args, "--tcp")
    return when {
        flagError != null -> LaunchLink(null, flagError)

        serial != null -> serialLink(serial.trim())

        tcp != null -> tcpLink(tcp)

        "--mqtt" in args -> {
            val broker = valueAfter(args, "--mqtt")?.trim()?.takeUnless { it.isEmpty() || it.startsWith("--") }
            mqttLaunchLink(broker, valueAfter(args, "--mqtt-topic")).let { (link, error) -> LaunchLink(link, error) }
        }

        "--demo" in args -> LaunchLink(LinkChoice.Demo, null)

        "--replay" in args -> LaunchLink(LinkChoice.Replay, null)

        else -> LaunchLink(null, null)
    }
}

private fun serialLink(port: String): LaunchLink = if (port.isEmpty() || port.startsWith("--")) {
    LaunchLink(null, "Cannot use --serial: expected the port, for example /dev/ttyACM0 or COM3.")
} else {
    LaunchLink(LinkChoice.Serial(port, port), null)
}

private fun tcpLink(value: String): LaunchLink {
    val tcp = LinkChoice.parseTcp(value)
    val error = "Cannot use --tcp \"$value\": expected host or host:port with a port from 1 to 65535."
    return if (tcp == null) LaunchLink(null, error) else LaunchLink(tcp, null)
}

/**
 * The saved link to reconnect to at launch: none with `--ask`, a launch link, a launch error or where a tap comes
 * first, and never Demo Mode, which waits on the connect screen for its Start rather than playing by itself.
 */
internal fun autoConnectLink(
    saved: LinkChoice?,
    ask: Boolean,
    autoConnects: Boolean,
    hasLaunchLink: Boolean,
    hasLaunchError: Boolean,
): LinkChoice? {
    val launchDecides = hasLaunchLink || hasLaunchError
    val reconnects = autoConnects && !ask
    return saved.takeIf { reconnects && !launchDecides && it != LinkChoice.Demo }
}
