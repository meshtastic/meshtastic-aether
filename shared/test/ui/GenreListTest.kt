package org.meshtastic.aether.ui

import org.meshtastic.aether.Genres
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GenreListTest {
    private val ambient = TestGenre("ambient")
    private val dub = TestGenre("dub", experimental = true)
    private val drone = TestGenre("drone")

    @Test
    fun `the list puts finished genres first and experimental ones after`() {
        val (finished, experimental) = genreListOrder(listOf(dub, ambient, drone))
        assertEquals(listOf("ambient", "drone"), finished.map { it.id })
        assertEquals(listOf("dub"), experimental.map { it.id })
    }

    @Test
    fun `the launch flag wins then the saved genre when listed then the default`() {
        val listed = listOf(Genres.default, dub)
        assertEquals("dub", Genres.starting(dub, saved = "ambient", listed = listed).id)
        assertEquals("dub", Genres.starting(null, saved = "dub", listed = listed).id)
        assertEquals(Genres.default.id, Genres.starting(null, saved = "dub", listed = listOf(Genres.default)).id)
        assertEquals(Genres.default.id, Genres.starting(null, saved = "nonesuch", listed = listed).id)
        assertEquals(Genres.default.id, Genres.starting(null, saved = null, listed = listed).id)
    }

    @Test
    fun `the genre is saved and forgotten`() {
        val s = Settings(MemoryStore())
        assertNull(s.genre)
        s.genre = "dub"
        assertEquals("dub", Settings(MemoryStore().also { it.put("genre", "dub") }).genre)
        assertEquals("dub", s.genre)
        s.genre = null
        assertNull(s.genre)
    }
}
