package org.meshtastic.aether.light

private const val MAX_PORT = 65535

/** A light controller's address: a host name or IP literal and a UDP port. */
data class LightTarget(val host: String, val port: Int = DDP_PORT) {
    override fun toString(): String = when {
        port == DDP_PORT -> host
        ':' in host -> "[$host]:$port"
        else -> "$host:$port"
    }

    companion object {
        /** The DDP port WLED listens on. */
        const val DDP_PORT = 4048

        /**
         * Reads `host`, `host:port`, `[v6]`, `[v6]:port` or a bare IPv6 literal; null when there is no host or the port
         * is not 1..65535. A pasted URL such as `http://wled.local:80/?x#y` gives its host on the DDP port, since its
         * port is the web page's.
         */
        fun parse(text: String): LightTarget? {
            val trimmed = text.trim()
            val authority = trimmed.substringAfter("://")
            val end = authority.indexOfAny(charArrayOf('/', '?', '#'))
            val bare = if (end < 0) authority else authority.substring(0, end)
            return when {
                bare.isEmpty() || bare.any { it.isWhitespace() } || bare.startsWith("-") -> null
                "://" in trimmed -> parse(bare)?.let { LightTarget(it.host) }
                bare.startsWith('[') -> parseBracketed(bare)
                bare.count { it == ':' } == 1 -> parseHostPort(bare)
                else -> LightTarget(bare)
            }
        }

        /** `[v6]` or `[v6]:port`. */
        private fun parseBracketed(bare: String): LightTarget? {
            val close = bare.indexOf(']')
            val rest = if (close < 2) null else bare.substring(close + 1)
            val port = when {
                rest == null -> null
                rest.isEmpty() -> DDP_PORT
                rest.startsWith(':') -> rest.substring(1).toPortOrNull()
                else -> null
            }
            return port?.let { LightTarget(bare.substring(1, close), it) }
        }

        /** `host:port`. */
        private fun parseHostPort(bare: String): LightTarget? {
            val host = bare.substringBefore(':')
            val port = bare.substringAfter(':').toPortOrNull()
            return if (host.isEmpty() || port == null) null else LightTarget(host, port)
        }

        private fun String.toPortOrNull(): Int? = toIntOrNull()?.takeIf { it in 1..MAX_PORT }
    }
}
