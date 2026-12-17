package org.meshtastic.aether.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateNotesTest {
    // The shape scripts/update-notes.sh prints: newest code first, one bullet per line, tab separated.
    private val notes = listOf(
        "70\tfixed\tThe keyboard stays open on connect.",
        "70\tadded\tA `--midi` flag picks the [MIDI output](https://example.org/midi) by name.",
        "69\tchanged\tThe connect screen opens on the transport you last chose. It also remembers the address.",
        "68\tadded\tUpdates list **what's new** in About.",
        "66\tfixed\tAn old fix the running build already has.",
    ).joinToString("\n")

    @Test
    fun `each line of the notes file is one change at its build code`() {
        val changes = parseNotes(notes)
        assertEquals(5, changes.size)
        assertEquals(Change(70, ChangeSection.FIXED, "The keyboard stays open on connect."), changes[0])
        assertEquals(Change(66, ChangeSection.FIXED, "An old fix the running build already has."), changes[4])
    }

    // Regression: Markdown marks shown raw read as noise on a TV, and a URL is not something a remote can follow.
    @Test
    fun `a bullet loses its link URL and its code and bold marks`() {
        val changes = parseNotes(notes)
        assertEquals("A --midi flag picks the MIDI output by name.", changes[1].text)
        assertEquals("Updates list what's new in About.", changes[3].text)
    }

    // Regression: a list that included the running build's own changes would announce what is already installed.
    @Test
    fun `only changes newer than the running build are listed`() {
        assertEquals(listOf(70L, 70L, 69L, 68L), changesSince(parseNotes(notes), runningCode = 66).map { it.code })
        assertTrue(changesSince(parseNotes(notes), runningCode = 70).isEmpty())
    }

    // The handoff's order: what a listener gains reads before what was mended.
    @Test
    fun `the list shows Added and Changed before Fixed and the newest first within a section`() {
        val list = whatsNew(changesSince(parseNotes(notes), runningCode = 66))
        assertEquals(
            listOf(
                "A --midi flag picks the MIDI output by name.",
                "Updates list what's new in About.",
                "The connect screen opens on the transport you last chose.",
                "The keyboard stays open on connect.",
            ),
            list.lines,
        )
        assertEquals(0, list.more)
    }

    // Regression: a broken notes file must cost the list, never the update check.
    @Test
    fun `malformed lines are skipped and the rest still read`() {
        val text = listOf(
            "# a comment",
            "",
            "0\tadded\tCode zero is no build.",
            "x\tadded\tNot a number.",
            "71\tsurprise\tNot a changelog section.",
            "71\tadded",
            "71\tadded\t   ",
            "71\tAdded\tA section in any case reads.",
            "<html>404</html>",
        ).joinToString("\n")
        assertEquals(listOf(Change(71, ChangeSection.ADDED, "A section in any case reads.")), parseNotes(text))
        assertTrue(parseNotes("").isEmpty())
    }

    // Regression: a long list pushes Install off a TV screen, where no scroll reaches it from the remote's first press.
    @Test
    fun `the list shows six lines and counts the rest`() {
        val changes = (1..9).map { Change(100L - it, ChangeSection.ADDED, "Change number $it.") }.reversed()
        val list = whatsNew(changes)
        assertEquals(6, list.lines.size)
        assertEquals("Change number 1.", list.lines.first())
        assertEquals(3, list.more)
        assertEquals(0, whatsNew(changes.take(6)).more)
    }

    @Test
    fun `a line shows the first sentence of its bullet`() {
        assertEquals(
            "The connect screen opens on the transport you last chose.",
            firstSentence("The connect screen opens on the transport you last chose. It also remembers the address."),
        )
        assertEquals("Version 2.7 is supported.", firstSentence("Version 2.7 is supported."))
        assertEquals("No full stop at all", firstSentence("No full stop at all"))
    }

    // Regression: a release's notes read from releases/latest could belong to a newer release than the one offered.
    @Test
    fun `a build's notes sit beside its own files`() {
        val build = PublishedBuild("0.2.0", 80, "v0.2.0", emptyMap())
        assertEquals(
            "https://github.com/meshtastic/meshtastic-aether/releases/download/v0.2.0/update-notes.tsv",
            build.notesUrl,
        )
    }
}
