package org.meshtastic.aether.update

/** The notes file a published build carries beside [MANIFEST_NAME], written by `scripts/update-notes.sh`. */
const val NOTES_NAME = "update-notes.tsv"

/** The changelog sections, in the order the "What's new" list shows them: Added and Changed before Fixed. */
enum class ChangeSection {
    BREAKING,
    ADDED,
    CHANGED,
    DEPRECATED,
    REMOVED,
    FIXED,
    SECURITY,
}

/** One changelog bullet and the build [code] it first shipped in. */
data class Change(val code: Long, val section: ChangeSection, val text: String)

/**
 * Reads an `update-notes.tsv`: one `<code>\t<section>\t<text>` line per changelog bullet. A line without a positive
 * code, a known section and some text is skipped, so a malformed file gives fewer changes or none, never an error.
 */
fun parseNotes(text: String): List<Change> = text.lineSequence()
    .filter { it.isNotBlank() && !it.startsWith("#") }
    .mapNotNull { line ->
        val fields = line.split('\t', limit = NOTE_FIELDS)
        if (fields.size != NOTE_FIELDS) return@mapNotNull null
        val code = fields[0].trim().toLongOrNull()?.takeIf { it > 0 }
        val section = ChangeSection.entries.firstOrNull { it.name.equals(fields[1].trim(), ignoreCase = true) }
        val body = plainText(fields[2])
        if (code == null || section == null || body.isEmpty()) null else Change(code, section, body)
    }
    .toList()

private const val NOTE_FIELDS = 3

private val LINK = Regex("""\[([^\]]+)]\([^)\s]*\)""")
private val SPACES = Regex("""\s+""")

/** A bullet as the list shows it: link text without its URL, and no code ticks or bold marks. */
internal fun plainText(markdown: String): String = markdown
    .replace(LINK, "$1")
    .replace("`", "")
    .replace("**", "")
    .replace(SPACES, " ")
    .trim()

/** What changed after the running build [runningCode]: the [changes] newer than it. */
fun changesSince(changes: List<Change>, runningCode: Long): List<Change> = changes.filter { it.code > runningCode }

/** The lines a "What's new" list shows, and how many [changes] it leaves out. */
data class WhatsNew(val lines: List<String>, val more: Int)

/**
 * [changes] by section in [ChangeSection] order, newest first within a section, cut to the first [limit] and each to
 * its first sentence, so the list stays short enough to keep Install on screen.
 */
fun whatsNew(changes: List<Change>, limit: Int = WHATS_NEW_LINES): WhatsNew = WhatsNew(
    changes.sortedWith(compareBy<Change> { it.section.ordinal }.thenByDescending { it.code })
        .take(limit)
        .map { firstSentence(it.text) },
    (changes.size - limit).coerceAtLeast(0),
)

const val WHATS_NEW_LINES = 6

private val SENTENCE_END = Regex("""[.!?]\s+[A-Z]""")

/** The text through its first sentence break, a full stop followed by a capital; the whole text when it has none. */
internal fun firstSentence(text: String): String =
    SENTENCE_END.find(text)?.let { text.substring(0, it.range.first + 1) } ?: text
