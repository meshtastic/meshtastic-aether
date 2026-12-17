package org.meshtastic.aether.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Where a link sends the app, following meshtastic-android's connection links. [Connections] shows the connect screen,
 * [Connect] shows it asking to connect to [Connect.link], and [Disconnect] stops the running session.
 */
sealed interface DeepLink {
    data object Connections : DeepLink

    data class Connect(val link: LinkChoice) : DeepLink

    data object Disconnect : DeepLink
}

/** The custom scheme and host: `meshtastic://aether/{path}`, beside the Android app's `meshtastic://meshtastic/`. */
const val DEEP_LINK_SCHEME = "meshtastic"
const val DEEP_LINK_HOST = "aether"

/** The web app's hosts, whose paths mean the same as the custom scheme's. */
val WEB_HOSTS = setOf("aether.meshtastic.org", "aether-snapshot.meshtastic.org")

/**
 * Reads `meshtastic://aether/{path}` or `https://aether.meshtastic.org/{path}` (also the snapshot host and http);
 * null for any other link, or a path the app has no screen for.
 *
 * `/connections` opens the connect screen. `?address=` keeps meshtastic-android's transport prefix: `t` TCP
 * (`thost[:port]`), `s` USB serial (`s/dev/ttyUSB0`), `n` disconnect; a `ws://` or `wss://` URL is a WebSocket. A
 * Bluetooth address (`x`) needs a scan here, and an address that cannot be read falls back to the connect screen. A
 * `pin` is ignored.
 */
fun parseDeepLink(uri: String): DeepLink? = linkTarget(uri)?.let { target ->
    val path = target.substringBefore('?').trim('/')
    val query = target.substringAfter('?', "")
    if (path.equals(CONNECTIONS, ignoreCase = true)) connectionsLink(queryValue(query, "address")) else null
}

/** The path and query of a link to this app, without its fragment; null for a link to anywhere else. */
private fun linkTarget(uri: String): String? {
    val text = uri.trim()
    val schemeEnd = text.indexOf(SCHEME_SEPARATOR)
    if (schemeEnd <= 0) return null
    val scheme = text.substring(0, schemeEnd).lowercase()
    val rest = text.substring(schemeEnd + SCHEME_SEPARATOR.length)
    val authorityEnd = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
    val host = rest.substring(0, authorityEnd).lowercase()
    val known = when (scheme) {
        DEEP_LINK_SCHEME -> host == DEEP_LINK_HOST
        "https", "http" -> host in WEB_HOSTS
        else -> false
    }
    return if (known) rest.substring(authorityEnd).substringBefore('#') else null
}

private const val SCHEME_SEPARATOR = "://"
private const val CONNECTIONS = "connections"

private fun connectionsLink(address: String?): DeepLink {
    val value = address?.trim().orEmpty()
    val lower = value.lowercase()
    return when {
        value.isEmpty() -> DeepLink.Connections

        lower.startsWith("ws://") || lower.startsWith("wss://") -> DeepLink.Connect(LinkChoice.WebSocket(value))

        value == "n" -> DeepLink.Disconnect

        value.length < 2 -> DeepLink.Connections

        else -> when (value[0]) {
            't' -> LinkChoice.parseTcp(value.substring(1))?.let(DeepLink::Connect)
            's' -> value.substring(1).trim().takeIf { it.isNotEmpty() }?.let { serialLink(it) }
            else -> null
        } ?: DeepLink.Connections
    }
}

private fun serialLink(path: String) = DeepLink.Connect(LinkChoice.Serial(path, path))

/** The first [name] parameter in [query], percent-decoded with `+` as a space; null when absent. */
internal fun queryValue(query: String, name: String): String? = query.split('&').firstNotNullOfOrNull { pair ->
    val key = pair.substringBefore('=')
    if (percentDecode(key) == name) percentDecode(pair.substringAfter('=', "")) else null
}

private const val HEX_RADIX = 16
private const val ESCAPE_LENGTH = 3

/** `%XX` escapes as UTF-8 bytes and `+` as a space; a malformed escape is kept as typed. */
internal fun percentDecode(text: String): String {
    if ('%' !in text && '+' !in text) return text
    val bytes = ArrayList<Byte>(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val escaped = if (c == '%' && i + 2 < text.length) hexByte(text[i + 1], text[i + 2]) else null
        when {
            escaped != null -> {
                bytes += escaped.toByte()
                i += ESCAPE_LENGTH
            }

            c == '+' -> {
                bytes += ' '.code.toByte()
                i++
            }

            else -> {
                bytes += c.toString().encodeToByteArray().toList()
                i++
            }
        }
    }
    return bytes.toByteArray().decodeToString()
}

private fun hexByte(high: Char, low: Char): Int? {
    val h = high.digitToIntOrNull(HEX_RADIX)
    val l = low.digitToIntOrNull(HEX_RADIX)
    return if (h == null || l == null) null else h * HEX_RADIX + l
}

/**
 * Links that arrive while the app runs (an Android intent to the open activity); the app takes each one and acts on
 * it. A link at launch comes in with the launch arguments instead.
 */
object IncomingLinks {
    var next by mutableStateOf<DeepLink?>(null)
        private set

    fun post(link: DeepLink) {
        next = link
    }

    /** The waiting link, cleared so it is acted on once. */
    fun take(): DeepLink? = next.also { next = null }
}
