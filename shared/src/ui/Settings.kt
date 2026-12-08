package org.meshtastic.aether.ui

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.midi.MidiChoice
import org.meshtastic.aether.theme.Brightness

/** A small persistent string store; the platform supplies the real one. Implementations must not throw. */
internal interface KeyValueStore {
    fun get(key: String): String?

    fun put(key: String, value: String)

    fun remove(key: String)
}

/** A store that forgets on exit: the fallback where no persistent one is available, and the test fake. */
internal class MemoryStore : KeyValueStore {
    private val map = HashMap<String, String>()

    override fun get(key: String): String? = map[key]

    override fun put(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

/** The least opaque a settings pane's background can be: below it the scene competes with the text. */
internal const val PANE_OPACITY_MIN = 0.6f

/** A settings pane's background opacity until one is chosen: the scene shows through, the text stays easy to read. */
internal const val PANE_OPACITY_DEFAULT = 0.85f

/** What the app remembers between launches: the last link choice, the brightness, the volume and the mute. */
internal class Settings(private val store: KeyValueStore) {
    init {
        migrateOldBrightness()
    }

    /**
     * The link to reconnect to; null when none was saved. A choice that cannot be encoded leaves the saved link as it
     * was.
     */
    var link: LinkChoice?
        get() = store.get(KEY_CONNECTION)?.let(::decodeLink)
        set(value) {
            if (value == null) {
                store.remove(KEY_CONNECTION)
                return
            }
            encodeLink(value)?.let { store.put(KEY_CONNECTION, it) }
        }

    /**
     * Whether the app reconnects to [link] at launch. Disconnect turns it off, so the next launch opens on the connect
     * screen with [link] still filled in; choosing a connection turns it on again. On when never saved.
     */
    var reconnects: Boolean
        get() = store.get(KEY_RECONNECTS) != "0"
        set(value) = store.put(KEY_RECONNECTS, if (value) "1" else "0")

    /**
     * Saves [choice] as the connection to reconnect to at launch. A choice that cannot be saved (Bluetooth, the
     * replay) changes neither the saved connection nor [reconnects], so it never turns reconnecting back on for a
     * different connection than the one chosen.
     */
    fun remember(choice: LinkChoice) {
        if (encodeLink(choice) == null) return
        link = choice
        reconnects = true
    }

    /** The brightness the person set, 0..1, or null when none was ever saved. */
    val savedBrightness: Float?
        get() = store.get(KEY_BRIGHTNESS)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

    /**
     * Builds before the brightness slider saved one of three named settings instead of a level. The first launch of
     * this build turns it into the level that draws the same scene and forgets the name; a saved level is kept as it
     * is, since each level still draws what it did.
     */
    private fun migrateOldBrightness() {
        val old = store.get(KEY_OLD_SCENE) ?: return
        if (store.get(KEY_BRIGHTNESS) == null) OLD_SCENE_LEVELS[old]?.let { store.put(KEY_BRIGHTNESS, it.toString()) }
        store.remove(KEY_OLD_SCENE)
    }

    /** The link type last chosen on the connect screen, by name; the screen opens on it next time. */
    var lastTransport: String?
        get() = store.get(KEY_TRANSPORT)
        set(value) = if (value == null) store.remove(KEY_TRANSPORT) else store.put(KEY_TRANSPORT, value)

    var brightness: Float
        get() = savedBrightness ?: Brightness.DEFAULT
        set(value) = store.put(KEY_BRIGHTNESS, value.coerceIn(0f, 1f).toString())

    /** Master volume 0..1 before muting; full when nothing valid is saved. */
    var volume: Float
        get() = store.get(KEY_VOLUME)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        set(value) = store.put(KEY_VOLUME, value.coerceIn(0f, 1f).toString())

    var muted: Boolean
        get() = store.get(KEY_MUTED) == "1"
        set(value) = store.put(KEY_MUTED, if (value) "1" else "0")

    /** Whether dry voices are placed to the side of the head for headphones instead of panned for speakers. */
    var headphones: Boolean
        get() = store.get(KEY_HEADPHONES) == "1"
        set(value) = store.put(KEY_HEADPHONES, if (value) "1" else "0")

    /** The id of the genre last chosen in the HUD; null when none was. */
    var genre: String?
        get() = store.get(KEY_GENRE)?.takeIf { it.isNotBlank() }
        set(value) = if (value == null) store.remove(KEY_GENRE) else store.put(KEY_GENRE, value)

    /** The id of the visual the viewer pinned; null leaves it on Match genre. */
    var visual: String?
        get() = store.get(KEY_VISUAL)?.takeIf { it.isNotBlank() }
        set(value) = if (value == null) store.remove(KEY_VISUAL) else store.put(KEY_VISUAL, value)

    /**
     * How opaque a settings pane's background is over the scene, from [PANE_OPACITY_MIN] to 1; the text on it stays
     * opaque. [PANE_OPACITY_DEFAULT] when nothing valid is saved.
     */
    var paneOpacity: Float
        get() = store.get(KEY_PANE_OPACITY)?.toFloatOrNull()?.takeIf { it.isFinite() }
            ?.coerceIn(PANE_OPACITY_MIN, 1f) ?: PANE_OPACITY_DEFAULT
        set(value) = store.put(KEY_PANE_OPACITY, value.coerceIn(PANE_OPACITY_MIN, 1f).toString())

    /** The speakers the output is asked for when a session starts; stereo when nothing valid is saved. */
    var speakers: ChannelLayout
        get() = store.get(KEY_SPEAKERS)?.let(ChannelLayout::parse) ?: ChannelLayout.Stereo
        set(value) = store.put(KEY_SPEAKERS, value.label)

    /** The MIDI choices; a saved value out of range reads as the nearest valid one. */
    var midi: MidiChoice
        get() = MidiChoice(
            output = store.get(KEY_MIDI_OUTPUT)?.takeIf { it.isNotBlank() },
            playAlongside = store.get(KEY_MIDI_ALONGSIDE) == "1",
            releaseSeconds = store.get(KEY_MIDI_RELEASE)?.toDoubleOrNull()?.takeIf { it in MidiChoice.RELEASES }
                ?: MidiChoice.DEFAULT_RELEASE,
            latencyMillis = (store.get(KEY_MIDI_LATENCY)?.toIntOrNull() ?: 0)
                .coerceIn(MidiChoice.MIN_LATENCY, MidiChoice.MAX_LATENCY),
        )
        set(value) {
            val output = value.output
            if (output == null) store.remove(KEY_MIDI_OUTPUT) else store.put(KEY_MIDI_OUTPUT, output)
            store.put(KEY_MIDI_ALONGSIDE, if (value.playAlongside) "1" else "0")
            store.put(KEY_MIDI_RELEASE, value.releaseSeconds.toString())
            store.put(KEY_MIDI_LATENCY, value.latencyMillis.toString())
        }

    /** The network lights; a saved LED count out of range reads as the nearest valid one. */
    var lights: LightChoice
        get() = LightChoice(
            target = store.get(KEY_WLED_TARGET)?.takeIf { it.isNotBlank() },
            leds = (store.get(KEY_WLED_LEDS)?.toIntOrNull() ?: LightChoice.DEFAULT_LEDS)
                .coerceIn(LightChoice.MIN_LEDS, LightChoice.MAX_LEDS),
        )
        set(value) {
            val target = value.target
            if (target == null) store.remove(KEY_WLED_TARGET) else store.put(KEY_WLED_TARGET, target)
            store.put(KEY_WLED_LEDS, value.leds.toString())
        }

    private companion object {
        const val KEY_WLED_TARGET = "wled_target"
        const val KEY_WLED_LEDS = "wled_leds"
        const val KEY_MIDI_OUTPUT = "midi_output"
        const val KEY_MIDI_ALONGSIDE = "midi_alongside"
        const val KEY_MIDI_RELEASE = "midi_release"
        const val KEY_MIDI_LATENCY = "midi_latency"
        const val KEY_HEADPHONES = "headphones"
        const val KEY_GENRE = "genre"
        const val KEY_VISUAL = "visual"
        const val KEY_SPEAKERS = "speakers"
        const val KEY_PANE_OPACITY = "pane_opacity"

        // The stored names predate the Connection and Transport names; changing them would forget saved choices.
        const val KEY_CONNECTION = "link"
        const val KEY_TRANSPORT = "link_kind"
        const val KEY_RECONNECTS = "reconnects"

        /** Where builds before the brightness slider saved their named setting; read once to migrate it. */
        const val KEY_OLD_SCENE = "palette"

        /** The level each of those names draws the same scene at. */
        val OLD_SCENE_LEVELS = mapOf(
            "OledNight" to Brightness.BLACK_UNTIL,
            "Standard" to Brightness.DEFAULT,
            "Projector" to 1f,
        )

        const val KEY_BRIGHTNESS = "brightness"
        const val KEY_VOLUME = "volume"
        const val KEY_MUTED = "muted"
    }
}

private const val SEP = '|'

/** The saved form of [choice], or null for a choice that cannot be saved (Bluetooth, the capture replay). */
internal fun encodeLink(choice: LinkChoice): String? = when (choice) {
    LinkChoice.Demo -> "demo"
    is LinkChoice.Tcp -> "tcp$SEP${choice.host}$SEP${choice.port}"
    is LinkChoice.WebSocket -> "ws$SEP${choice.url}"
    is LinkChoice.Mqtt -> encodeMqtt(choice)
    is LinkChoice.Serial -> "serial$SEP${choice.path}$SEP${choice.label}"
    LinkChoice.Replay, is LinkChoice.Ble -> null
}

/** `mqtt|broker|root|username|psk|password`, the fields before the password escaped so any of them may hold `|`. */
private fun encodeMqtt(c: LinkChoice.Mqtt): String =
    (listOf("mqtt") + listOf(c.broker, c.rootTopic, c.username, c.psk).map(::escapeField) + c.password)
        .joinToString(SEP.toString())

private fun escapeField(f: String) = f.replace("%", "%25").replace(SEP.toString(), "%7C")

private fun unescapeField(f: String) = f.replace("%7C", SEP.toString()).replace("%25", "%")

/** Inverse of [encodeLink]; null for anything unreadable, so a corrupt store means no saved link. */
internal fun decodeLink(text: String): LinkChoice? {
    val parts = text.split(SEP, limit = 3)
    return when (parts[0]) {
        "mqtt" -> decodeMqtt(text.split(SEP, limit = MQTT_PARTS))
        "demo" -> LinkChoice.Demo
        "tcp" -> decodeTcp(parts)
        "ws" -> text.substringAfter(SEP, "").takeIf { it.isNotBlank() }?.let { LinkChoice.WebSocket(it) }
        "serial" -> decodeSerial(parts)
        else -> null
    }
}

/** `tcp|host|port` split into its parts; null for a blank host or an unreadable port. */
private fun decodeTcp(parts: List<String>): LinkChoice.Tcp? {
    val port = parts.getOrNull(2)?.toIntOrNull()
    val host = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
    return if (port == null || host == null) null else LinkChoice.Tcp(host, port)
}

/**
 * `mqtt|broker|root|username|psk|password` split into its parts, the password last so it may hold any character; null
 * for a blank broker.
 */
private fun decodeMqtt(parts: List<String>): LinkChoice.Mqtt? {
    val f = (parts.drop(1) + List(MQTT_PARTS) { "" }).iterator()
    val broker = unescapeField(f.next())
    val root = unescapeField(f.next()).ifBlank { LinkChoice.DEFAULT_ROOT_TOPIC }
    val username = unescapeField(f.next())
    val psk = unescapeField(f.next())
    val password = f.next()
    return if (broker.isBlank()) null else LinkChoice.Mqtt(broker, root, username, password, psk)
}

private const val MQTT_PARTS = 6

/** `serial|path|label` split into its parts; null for a blank path, and the path stands in for a blank label. */
private fun decodeSerial(parts: List<String>): LinkChoice.Serial? {
    val path = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
    return LinkChoice.Serial(path, parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: path)
}
