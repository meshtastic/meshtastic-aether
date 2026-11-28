package org.meshtastic.aether.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewLightTest {
    // A blackout must show black but keep the level, and never save the black as the level for the next view.
    @Test
    fun `a blackout shows no light and keeps the saved level`() {
        var shown = -1f
        var saved = -1f
        val light = ViewLight(0.55f, apply = { shown = it }, save = { saved = it })
        light.toggleOff()
        assertTrue(light.off)
        assertEquals(0f, shown)
        assertEquals(0.55f, light.level)
        assertEquals(-1f, saved)
        assertEquals("55 percent, blacked out", viewLightStateText(light))
        light.toggleOff()
        assertEquals(0.55f, shown)
    }

    @Test
    fun `setting a level lifts a blackout and saves it`() {
        var shown = -1f
        var saved = -1f
        val light = ViewLight(0.55f, apply = { shown = it }, save = { saved = it })
        light.toggleOff()
        light.set(0.8f)
        assertFalse(light.off)
        assertEquals(0.8f, shown)
        assertEquals(0.8f, saved)
        light.set(3f)
        assertEquals(1f, light.level)
        assertEquals("100 percent", viewLightStateText(light))
    }
}
