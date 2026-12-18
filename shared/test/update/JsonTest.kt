package org.meshtastic.aether.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class JsonTest {
    // Values from RFC 8259: section 7 escapes, including a \u escape, and the literal names.
    @Test
    fun `objects arrays strings numbers and literals read as their Kotlin values`() {
        val value = parseJson(""" { "a" : [1, -2.5e1, true, false, null], "s": "q\"\\\/\b\f\n\r\tæ", "o": {} } """)
        assertEquals(
            mapOf(
                "a" to listOf(1.0, -25.0, true, false, null),
                "s" to """q"\/""" + listOf('\b', '\u000C', '\n', '\r', '\t').joinToString("") + "æ",
                "o" to emptyMap<String, Any?>(),
            ),
            value,
        )
        assertNull(parseJson("null"))
        assertEquals(emptyList<Any?>(), parseJson("[ ]"))
    }

    // Regression: a cut-off response read as a shorter valid one would name the wrong files.
    @Test
    fun `truncated or trailing text is refused`() {
        listOf("""{"a":1""", """{"a":1}x""", """["a",]""", """{"a" 1}""", """"\u00e""", "tru", "").forEach { text ->
            assertFailsWith<IllegalArgumentException>(text) { parseJson(text) }
        }
    }

    // Regression: deep nesting from a hostile proxy would overflow the stack and crash the app.
    @Test
    fun `nesting past the limit is refused rather than overflowing`() {
        assertFailsWith<IllegalArgumentException> { parseJson("[".repeat(10_000) + "]".repeat(10_000)) }
        assertEquals(1, (parseJson("[".repeat(20) + "]".repeat(20)) as List<*>).size)
    }

    @Test
    fun `a raw control character in a string is refused`() {
        assertFailsWith<IllegalArgumentException> { parseJson(""""a""" + '\n' + """b"""") }
    }
}
