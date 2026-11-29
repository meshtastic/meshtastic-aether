package org.meshtastic.aether.ui

import org.meshtastic.aether.Genres
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.log.Level
import org.meshtastic.aether.log.parseLevel
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.PaletteChoice

/**
 * What the command line asked for: a link to open, an argument that could not be read, fullscreen, a look, whether to
 * ask, a MIDI output, and a music genre.
 */
data class LaunchArgs(
    val link: LinkChoice?,
    val error: String?,
    val fullscreen: Boolean,
    val look: PaletteChoice? = null,
    val ask: Boolean = false,
    val midi: String? = null,
    val genre: MusicGenre? = null,
    /** The `--channels` flag's speaker layout; null plays stereo. */
    val channels: ChannelLayout? = null,
)

/** The `--log-level` asked for, or null for the build's default or a bad value, which [parseLaunchArgs] reports. */
fun launchLogLevel(args: Array<String>): Level? = valueAfter(args, "--log-level")?.let(::parseLevel)

/** A deep link's connection among [args], which the connect screen asks about before connecting; null for none. */
fun launchPrompt(args: Array<String>): LinkChoice? =
    (args.firstNotNullOfOrNull(::parseDeepLink) as? DeepLink.Connect)?.link

/** `standard`, `projector` or `oled` (also `oled-night`), any case; null for anything else. */
fun parseLook(text: String): PaletteChoice? = when (text.lowercase().filter { it.isLetterOrDigit() }) {
    "standard" -> PaletteChoice.Standard
    "projector" -> PaletteChoice.Projector
    "oled", "olednight" -> PaletteChoice.OledNight
    else -> null
}

/**
 * The brightness to start at: the launch flag's look, else the saved level, else Projector for a fullscreen launch,
 * else Standard. A look starts at its place on the slider.
 */
fun resolveBrightness(flag: PaletteChoice?, saved: Float?, fullscreenLaunch: Boolean): Float =
    flag?.let(Brightness::preset) ?: saved
        ?: Brightness.preset(if (fullscreenLaunch) PaletteChoice.Projector else PaletteChoice.Standard)

/**
 * `--demo` starts the demo, `--serial PORT` opens a USB serial radio, `--tcp host[:port]` connects at launch (port
 * defaults to the phone API's 4403), `--mqtt [BROKER]` listens to an MQTT broker (the public one when no broker
 * follows) under `--mqtt-topic ROOT` (`msh/US` by default), `--replay` loops the bundled capture, `--fullscreen` opens
 * fullscreen, `--look standard|projector|oled` picks the look, `--ask` ignores the saved link and any `--demo`,
 * `--replay`, `--tcp` or `--mqtt` and shows the connect screen, `--midi NAME` also plays to the MIDI output whose name
 * is or contains NAME, `--log-level debug|info|warn|error` overrides the build's log level, `--channels 2.0|5.1|7.1`
 * asks for surround output (stereo when the device has fewer channels). A bad `--tcp`, `--mqtt`, `--look`,
 * `--log-level`, `--genre` or `--channels` value is an error to show, not a choice. A deep link ([parseDeepLink])
 * among the arguments shows the connect screen, as `--ask` does; [launchPrompt] reads the connection it asks about.
 */
fun parseLaunchArgs(args: Array<String>): LaunchArgs {
    val fullscreen = "--fullscreen" in args
    val ask = "--ask" in args || args.any { parseDeepLink(it) != null }
    val lookValue = valueAfter(args, "--look")
    val look = lookValue?.let(::parseLook)
    val levelValue = valueAfter(args, "--log-level")
    val logLevel = launchLogLevel(args)
    val genreValue = valueAfter(args, "--genre")
    val genre = genreValue?.let(Genres::byId)
    val channelsValue = valueAfter(args, "--channels")
    val channels = channelsValue?.let(ChannelLayout::parse)
    val launch = when {
        lookValue != null && look == null ->
            LaunchLink(null, "Cannot use --look \"$lookValue\": expected standard, projector or oled.")
        levelValue != null && logLevel == null ->
            LaunchLink(null, "Cannot use --log-level \"$levelValue\": expected debug, info, warn or error.")
        genreValue != null && genre == null ->
            LaunchLink(null, "Cannot use --genre \"$genreValue\": expected ${Genres.idList()}.")
        channelsValue != null && channels == null ->
            LaunchLink(null, "Cannot use --channels \"$channelsValue\": expected 2.0, 5.1 or 7.1.")
        else -> launchLink(args)
    }
    val midi = valueAfter(args, "--midi")?.trim()?.takeIf { it.isNotEmpty() }
    return LaunchArgs(launch.link, launch.error, fullscreen, look, ask, midi, genre, channels)
}

/** The link a launch flag asks for, or the error its bad value is; both null when no flag names a link. */
private class LaunchLink(val link: LinkChoice?, val error: String?)

/** The argument after [flag], empty when the flag ends the line; null when [flag] is absent. */
private fun valueAfter(args: Array<String>, flag: String): String? {
    val at = args.indexOf(flag)
    return if (at >= 0) args.getOrNull(at + 1).orEmpty() else null
}

/** `--serial` wins over `--tcp`, then `--mqtt`, `--demo` and `--replay`. */
private fun launchLink(args: Array<String>): LaunchLink {
    val serial = valueAfter(args, "--serial")
    val tcp = valueAfter(args, "--tcp")
    return when {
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
 * first.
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
    return if (reconnects && !launchDecides) saved else null
}
