package org.meshtastic.aether.visual

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The display list stores what it is given, packs colors as eight-bit channels and groups what it holds. */
class DisplayListTest {
    private val at = Placed().apply {
        x = 1.0
        y = 2.0
        z = 3.0
    }

    @Test
    fun `a sprite keeps its place size color and opacity`() {
        val list = DisplayList()
        list.sprite(at, 0.5f, 0xFF336699.toInt(), 0.25f, crisp = true)
        val s = list.sprites
        assertEquals(listOf(1f, 2f, 3f, 0.5f), s.take(4))
        assertEquals(0x33 / 255f, s[4])
        assertEquals(0x66 / 255f, s[5])
        assertEquals(0x99 / 255f, s[6])
        assertEquals(0.25f, s[7])
        assertEquals(1f, s[8])
    }

    @Test
    fun `the arrays grow past their first size and a clear keeps them`() {
        val list = DisplayList()
        repeat(1000) { list.sprite(at, 1f, DisplayList.BLACK, 1f, crisp = false) }
        repeat(600) { list.line(at, at, DisplayList.BLACK, 1f, it.toFloat()) }
        assertEquals(1000, list.spriteCount)
        assertEquals(1200, list.lineVertexCount)
        assertEquals(599f, list.lineWidths[599])
        val sprites = list.sprites
        list.clear()
        assertEquals(0, list.spriteCount)
        assertTrue(sprites === list.sprites)
    }

    @Test
    fun `groups split the primitives in the order they were added`() {
        val list = DisplayList()
        list.sprite(at, 1f, DisplayList.BLACK, 1f, crisp = false)
        list.endGroup(ScenePasses.ANCHOR)
        list.sprite(at, 1f, DisplayList.BLACK, 1f, crisp = true)
        list.ring(at, 1f, 1f, DisplayList.BLACK, 1f, dashes = 16)
        list.endGroup(ScenePasses.CORES, softPass = ScenePasses.HALOS, lowResSoft = true)
        val g = Group()
        list.group(1, g)
        assertEquals(1, g.spriteStart)
        assertEquals(2, g.spriteEnd)
        assertEquals(0, g.ringStart)
        assertEquals(1, g.ringEnd)
        assertEquals(ScenePasses.HALOS, g.softPass)
        assertTrue(g.lowResSoft)
    }

    @Test
    fun `packed channels read back exactly`() {
        val argb = 0x80FF4000.toInt()
        assertEquals(128 / 255f, DisplayList.alpha(argb))
        assertEquals(1f, DisplayList.red(argb))
        assertEquals(64 / 255f, DisplayList.green(argb))
        assertEquals(0f, DisplayList.blue(argb))
    }
}
