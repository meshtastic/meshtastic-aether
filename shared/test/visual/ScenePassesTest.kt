package org.meshtastic.aether.visual

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScenePassesTest {
    @AfterTest
    fun allOn() {
        ScenePasses.setOff("")
    }

    @Test
    fun `every pass runs by default`() {
        assertTrue(ScenePasses.NAMES.indices.all { ScenePasses.on(it) })
        assertEquals("none", ScenePasses.describeOff())
    }

    @Test
    fun `named passes turn off and the rest stay on`() {
        assertTrue(ScenePasses.setOff("halos, background"))
        assertFalse(ScenePasses.on(ScenePasses.HALOS))
        assertFalse(ScenePasses.on(ScenePasses.BACKGROUND))
        assertTrue(ScenePasses.on(ScenePasses.CORES))
        assertEquals("background,halos", ScenePasses.describeOff())
    }

    @Test
    fun `an unknown name changes nothing`() {
        ScenePasses.setOff("edges")
        assertFalse(ScenePasses.setOff("edges,glow"))
        assertFalse(ScenePasses.on(ScenePasses.EDGES))
    }

    @Test
    fun `the indices follow the names`() {
        assertEquals(ScenePasses.HALOS, ScenePasses.NAMES.indexOf("halos"))
        assertEquals(ScenePasses.RIPPLES, ScenePasses.NAMES.indexOf("ripples"))
        assertEquals(ScenePasses.BACKGROUND, ScenePasses.NAMES.indexOf("background"))
    }
}
