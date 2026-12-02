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

    @Test
    fun `a fade adds the leaving list after this one and blends the backdrop toward this one`() {
        val now = DisplayList()
        now.top = 0xFF0000FF.toInt()
        now.sprite(at, 1f, 0, 1f, crisp = true)
        now.ring(at, 1f, 1f, 0, 1f, dashes = 0)
        now.endGroup(ScenePasses.CORES)
        val leaving = DisplayList()
        leaving.top = 0xFFFF0000.toInt()
        leaving.line(at, at, 0, 1f, width = 3f)
        leaving.sprite(at, 2f, 0, 1f, crisp = false)
        leaving.endGroup(ScenePasses.EDGES, softPass = ScenePasses.HALOS, lowResSoft = true)
        now.fadeFrom(leaving, 0.75f)
        assertEquals(DisplayList.mix(0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0.75f), now.top)
        assertEquals(2, now.spriteCount)
        assertEquals(2, now.lineVertexCount)
        assertEquals(3f, now.lineWidths[0])
        assertEquals(1, now.ringCount)
        val g = Group().also { now.group(1, it) }
        assertEquals(1, g.spriteStart)
        assertEquals(2, g.spriteEnd)
        assertEquals(0, g.segmentStart)
        assertEquals(1, g.segmentEnd)
        assertEquals(1, g.ringStart)
        assertEquals(1, g.ringEnd)
        assertEquals(ScenePasses.EDGES, g.pass)
        assertTrue(g.lowResSoft)
    }

    @Test
    fun `a fade keeps the haze where one side has none and blends it where both do`() {
        val now = DisplayList()
        val leaving = DisplayList().apply {
            hazeX = 10f
            hazeY = 20f
            hazeRadius = 30f
        }
        now.fadeFrom(leaving, 0.5f)
        assertEquals(30f, now.hazeRadius)
        assertEquals(10f, now.hazeX)
        val both = DisplayList().apply {
            hazeX = 30f
            hazeY = 40f
            hazeRadius = 50f
        }
        both.fadeFrom(leaving, 0.25f)
        assertEquals(15f, both.hazeX)
        assertEquals(25f, both.hazeY)
        assertEquals(35f, both.hazeRadius)
    }

    @Test
    fun `clear resets backdrop colors sway and keepBlack`() {
        val list = DisplayList().apply {
            top = 0xFF112233.toInt()
            bottom = 0xFF445566.toInt()
            sway = 0.12f
            keepBlack = true
        }
        list.clear()
        assertEquals(DisplayList.BLACK, list.top)
        assertEquals(DisplayList.BLACK, list.bottom)
        assertEquals(0f, list.sway)
        assertTrue(!list.keepBlack)
    }
}
