package org.meshtastic.aether.update

/**
 * A small JSON reader for the one document the update check reads, GitHub's release object: objects become
 * `Map<String, Any?>`, arrays `List<Any?>`, numbers `Double`, and strings, booleans and null themselves. Malformed
 * input, or nesting past [MAX_DEPTH], throws [IllegalArgumentException].
 */
internal fun parseJson(text: String): Any? {
    val reader = JsonReader(text)
    val value = reader.value(0)
    reader.skipSpace()
    require(reader.pos >= text.length) { "trailing text at ${reader.pos}" }
    return value
}

private const val MAX_DEPTH = 32
private const val HEX_DIGITS = 4
private const val HEX_RADIX = 16

private class JsonReader(private val text: String) {
    var pos = 0

    fun skipSpace() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    fun value(depth: Int): Any? {
        require(depth <= MAX_DEPTH) { "nested past $MAX_DEPTH" }
        skipSpace()
        return when (peek()) {
            null -> throw IllegalArgumentException("unexpected end")
            '{' -> obj(depth)
            '[' -> array(depth)
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> number()
        }
    }

    private fun obj(depth: Int): Map<String, Any?> {
        pos++
        val out = LinkedHashMap<String, Any?>()
        skipSpace()
        if (peek() == '}') {
            pos++
            return out
        }
        while (true) {
            skipSpace()
            require(peek() == '"') { "expected a key at $pos" }
            val key = string()
            skipSpace()
            require(next() == ':') { "expected : at ${pos - 1}" }
            out[key] = value(depth + 1)
            skipSpace()
            when (next()) {
                ',' -> continue
                '}' -> return out
                else -> throw IllegalArgumentException("expected , or } at ${pos - 1}")
            }
        }
    }

    private fun array(depth: Int): List<Any?> {
        pos++
        val out = ArrayList<Any?>()
        skipSpace()
        if (peek() == ']') {
            pos++
            return out
        }
        while (true) {
            out += value(depth + 1)
            skipSpace()
            when (next()) {
                ',' -> continue
                ']' -> return out
                else -> throw IllegalArgumentException("expected , or ] at ${pos - 1}")
            }
        }
    }

    private fun string(): String {
        require(next() == '"') { "expected a string at ${pos - 1}" }
        val out = StringBuilder()
        while (true) {
            when (val c = next()) {
                '"' -> return out.toString()

                '\\' -> out.append(escape())

                else -> {
                    require(c >= ' ') { "control character in a string at ${pos - 1}" }
                    out.append(c)
                }
            }
        }
    }

    private fun escape(): Char = when (val c = next()) {
        '"', '\\', '/' -> c

        'b' -> '\b'

        'f' -> '\u000C'

        'n' -> '\n'

        'r' -> '\r'

        't' -> '\t'

        'u' -> {
            require(pos + HEX_DIGITS <= text.length) { "short \\u escape at $pos" }
            val code = text.substring(pos, pos + HEX_DIGITS).toIntOrNull(HEX_RADIX)
                ?: throw IllegalArgumentException("bad \\u escape at $pos")
            pos += HEX_DIGITS
            code.toChar()
        }

        else -> throw IllegalArgumentException("bad escape \\$c at ${pos - 1}")
    }

    private fun number(): Double {
        val start = pos
        while (pos < text.length && text[pos] in "+-0123456789.eE") pos++
        return text.substring(start, pos).toDoubleOrNull() ?: throw IllegalArgumentException("bad value at $start")
    }

    private fun literal(word: String, value: Any?): Any? {
        require(text.startsWith(word, pos)) { "bad value at $pos" }
        pos += word.length
        return value
    }

    private fun peek(): Char? = text.getOrNull(pos)

    private fun next(): Char {
        require(pos < text.length) { "unexpected end" }
        return text[pos++]
    }
}
