package org.meshtastic.aether.ui

import androidx.compose.ui.input.key.Key
import org.meshtastic.aether.Visuals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ControlsTest {
    // The key table from the design: H overlay, F fullscreen, Esc, Up and Down volume, M mute, D disconnect.
    @Test
    fun `each documented key maps to its action and other keys map to none`() {
        val table = mapOf(
            Key.H to KeyAction.ToggleOverlay,
            Key.F to KeyAction.ToggleFullscreen,
            Key.Escape to KeyAction.Escape,
            Key.DirectionUp to KeyAction.VolumeUp,
            Key.DirectionDown to KeyAction.VolumeDown,
            Key.M to KeyAction.ToggleMute,
            Key.D to KeyAction.Disconnect,
            Key.DirectionCenter to KeyAction.ToggleOverlay,
            Key.MediaPlayPause to KeyAction.ToggleMute,
            Key.P to KeyAction.ToggleHeadphones,
            Key.G to KeyAction.ChooseGenre,
            Key.V to KeyAction.ChooseVisual,
        )
        for ((key, action) in table) assertEquals(action, keyActionFor(key), "key $key")
        for (other in listOf(Key.A, Key.Spacebar, Key.Enter, Key.DirectionLeft, Key.Zero)) assertNull(keyActionFor(other), "key $other")
    }

    @Test
    fun `the genre key opens the HUD with the genre list only when there is a choice`() {
        val alone = Controls(genres = listOf(TestGenre("ambient")))
        assertFalse(alone.apply(KeyAction.ChooseGenre, fullscreen = false, canFullscreen = false).consumed)
        assertFalse(alone.overlayOpen)
        val two = Controls(genres = listOf(TestGenre("ambient"), TestGenre("dub", experimental = true)))
        assertTrue(two.apply(KeyAction.ChooseGenre, fullscreen = false, canFullscreen = false).consumed)
        assertTrue(two.overlayOpen)
        assertTrue(two.genreListOpen)
    }

    @Test
    fun `the visual key opens the HUD with the visual list only when there is a choice`() {
        val alone = Controls(visuals = listOf(TestVisual("ambient")))
        assertFalse(alone.apply(KeyAction.ChooseVisual, fullscreen = false, canFullscreen = false).consumed)
        assertFalse(alone.overlayOpen)
        val two = Controls(
            genres = listOf(TestGenre("ambient"), TestGenre("dub")),
            visuals = listOf(TestVisual("ambient"), TestVisual("orbit")),
        )
        two.focusOnOpen = false
        two.genreListOpen = true
        assertTrue(two.apply(KeyAction.ChooseVisual, fullscreen = false, canFullscreen = false).consumed)
        assertTrue(two.overlayOpen)
        assertTrue(two.focusOnOpen)
        assertTrue(two.visualListOpen)
        assertFalse(two.genreListOpen)

        two.focusOnOpen = false
        assertTrue(two.apply(KeyAction.ChooseGenre, fullscreen = false, canFullscreen = false).consumed)
        assertTrue(two.focusOnOpen)
        assertTrue(two.genreListOpen)
        assertFalse(two.visualListOpen)
    }

    @Test
    fun `the visual follows the genre until one is pinned and the pin outlasts a genre change`() {
        val orbit = TestVisual("orbit")
        val c = Controls(genre = TestGenre("ambient"), visuals = listOf(Visuals.default, orbit))
        assertSame(Visuals.default, c.visual)
        c.pinnedVisual = orbit
        c.genre = TestGenre("dub")
        assertSame(orbit, c.visual)
        c.pinnedVisual = null
        assertSame(Visuals.matching(c.genre), c.visual)
    }

    @Test
    fun `the headphones key toggles the placement and is consumed`() {
        val c = Controls()
        assertFalse(c.headphones)
        assertTrue(c.apply(KeyAction.ToggleHeadphones, fullscreen = false, canFullscreen = false).consumed)
        assertTrue(c.headphones)
        c.apply(KeyAction.ToggleHeadphones, fullscreen = false, canFullscreen = false)
        assertFalse(c.headphones)
    }

    // Regression: on a TV the first Back was spent on a HUD button's focus and the HUD stayed open until a second press.
    @Test
    fun `back closes an open overlay in one press and leaves a closed one to the system`() {
        val c = Controls()
        c.overlayOpen = true
        assertTrue(c.back())
        assertFalse(c.overlayOpen)
        assertFalse(c.back())
    }

    // Regression: Esc must close the overlay before it leaves fullscreen, or one press does two things.
    @Test
    fun `escape closes the overlay first then leaves fullscreen then does nothing`() {
        val c = Controls()
        c.overlayOpen = true
        val first = c.apply(KeyAction.Escape, fullscreen = true, canFullscreen = true)
        assertFalse(c.overlayOpen)
        assertEquals(Effect.None, first.effect)
        assertTrue(first.consumed)
        val second = c.apply(KeyAction.Escape, fullscreen = true, canFullscreen = true)
        assertEquals(Effect.ToggleFullscreen, second.effect)
        val third = c.apply(KeyAction.Escape, fullscreen = false, canFullscreen = true)
        assertEquals(Effect.None, third.effect)
        assertFalse(third.consumed)
    }

    @Test
    fun `h toggles the overlay`() {
        val c = Controls()
        c.apply(KeyAction.ToggleOverlay, false, false)
        assertTrue(c.overlayOpen)
        c.apply(KeyAction.ToggleOverlay, false, false)
        assertFalse(c.overlayOpen)
    }

    // Regression: one stray D ended the installation; the design asks for a second press within 3 s.
    @Test
    fun `one d does not disconnect and a second within three seconds does`() {
        val c = Controls()
        val first = c.apply(KeyAction.Disconnect, false, false, now = 10_000)
        assertEquals(Effect.None, first.effect)
        assertTrue(first.consumed)
        assertTrue(c.disconnect.armed)
        assertTrue(c.overlayOpen)
        assertEquals(Effect.Disconnect, c.apply(KeyAction.Disconnect, false, false, now = 12_999).effect)
        assertFalse(c.disconnect.armed)
    }

    // Regression: a confirmation window that never closed would turn a press an hour later into a disconnect.
    @Test
    fun `a second d at three seconds or later only arms again`() {
        val c = Controls()
        c.apply(KeyAction.Disconnect, false, false, now = 0)
        assertEquals(Effect.None, c.apply(KeyAction.Disconnect, false, false, now = 3_000).effect)
        assertEquals(Effect.Disconnect, c.apply(KeyAction.Disconnect, false, false, now = 4_000).effect)
    }

    @Test
    fun `clearing the confirmation makes the next press a first press`() {
        val confirm = DisconnectConfirm()
        assertFalse(confirm.press(0))
        confirm.clear()
        assertFalse(confirm.armed)
        assertFalse(confirm.press(1_000))
        assertTrue(confirm.press(1_500))
    }

    // Regression: on a TV one stray Back with the HUD closed ended the music; the second Back within 3 s leaves.
    @Test
    fun `on a television the first back only arms with the back hint and a second within three seconds leaves`() {
        val c = Controls()
        assertFalse(c.systemBack(confirmLeave = true, now = 10_000))
        assertTrue(c.disconnect.armed)
        assertTrue(c.disconnect.byBack)
        assertTrue(c.overlayOpen)
        assertFalse(c.focusOnOpen)
        assertTrue(c.systemBack(confirmLeave = true, now = 12_999))
    }

    @Test
    fun `on a television a second back at three seconds or later only arms again`() {
        val c = Controls()
        c.systemBack(confirmLeave = true, now = 0)
        assertFalse(c.systemBack(confirmLeave = true, now = 3_000))
        assertTrue(c.disconnect.byBack)
        assertTrue(c.systemBack(confirmLeave = true, now = 4_000))
    }

    @Test
    fun `on a television back closes an open hud before it arms`() {
        val c = Controls()
        c.overlayOpen = true
        assertFalse(c.systemBack(confirmLeave = true, now = 0))
        assertFalse(c.overlayOpen)
        assertFalse(c.disconnect.armed)
    }

    // Regression: a Disconnect armed by its button let the Back that dismissed the HUD and the next one end the session.
    @Test
    fun `a disconnect armed by its button is not confirmed by back`() {
        val c = Controls()
        c.apply(KeyAction.Disconnect, false, false, now = 0)
        assertFalse(c.systemBack(confirmLeave = true, now = 500))
        assertFalse(c.overlayOpen)
        assertFalse(c.systemBack(confirmLeave = true, now = 1_000))
        assertTrue(c.disconnect.byBack)
        assertTrue(c.systemBack(confirmLeave = true, now = 1_500))
    }

    // Regression: on a TV the system's Back opened the HUD on its hint before the release reached the scene, and the
    // release closed it again.
    @Test
    fun `the release of a back the system took leaves the hud it opened`() {
        val c = Controls()
        assertFalse(c.backKey(down = true))
        assertFalse(c.systemBack(confirmLeave = true, now = 0))
        assertFalse(c.backKey(down = false))
        assertTrue(c.overlayOpen)
    }

    // Regression: the scene held back the second Back while the HUD was open, so it closed the HUD and never confirmed.
    @Test
    fun `a back that would confirm goes past the scene to the system`() {
        val c = Controls()
        c.systemBack(confirmLeave = true, now = 0)
        assertFalse(c.backKey(down = true))
        assertTrue(c.systemBack(confirmLeave = true, now = 1_000))
    }

    @Test
    fun `with the hud open the scene takes the back and closes it on release`() {
        val c = Controls()
        c.overlayOpen = true
        assertTrue(c.backKey(down = true))
        assertTrue(c.overlayOpen)
        assertTrue(c.backKey(down = false))
        assertFalse(c.overlayOpen)
    }

    @Test
    fun `without the confirmation back closes the hud then leaves at once`() {
        val c = Controls()
        c.overlayOpen = true
        assertFalse(c.systemBack(confirmLeave = false, now = 0))
        assertFalse(c.overlayOpen)
        assertTrue(c.systemBack(confirmLeave = false, now = 1))
        assertFalse(c.disconnect.armed)
    }

    // Regression: a clock step backwards must not read as a confirmation.
    @Test
    fun `a press earlier than the armed one does not confirm`() {
        val confirm = DisconnectConfirm()
        confirm.press(5_000)
        assertFalse(confirm.press(4_000))
    }

    @Test
    fun `f without a fullscreen switch is not consumed`() {
        val r = Controls().apply(KeyAction.ToggleFullscreen, fullscreen = false, canFullscreen = false)
        assertFalse(r.consumed)
        assertEquals(Effect.None, r.effect)
        assertEquals(Effect.ToggleFullscreen, Controls().apply(KeyAction.ToggleFullscreen, false, true).effect)
    }

    @Test
    fun `volume steps by five percent and stays within zero and one`() {
        val c = Controls(volume = 0.5f)
        c.apply(KeyAction.VolumeUp, false, false)
        assertEquals(0.55f, c.volume, 1e-6f)
        c.apply(KeyAction.VolumeDown, false, false)
        c.apply(KeyAction.VolumeDown, false, false)
        assertEquals(0.45f, c.volume, 1e-6f)
        repeat(30) { c.apply(KeyAction.VolumeUp, false, false) }
        assertEquals(1f, c.volume)
        repeat(30) { c.apply(KeyAction.VolumeDown, false, false) }
        assertEquals(0f, c.volume)
    }

    // Regression: M must silence the output without losing the level, and moving the volume must unmute.
    @Test
    fun `mute silences the output and keeps the level and a volume key unmutes`() {
        val c = Controls(volume = 0.6f)
        c.apply(KeyAction.ToggleMute, false, false)
        assertEquals(0f, c.effectiveVolume)
        assertEquals(0.6f, c.volume)
        c.apply(KeyAction.ToggleMute, false, false)
        assertEquals(0.6f, c.effectiveVolume)
        c.apply(KeyAction.ToggleMute, false, false)
        c.apply(KeyAction.VolumeUp, false, false)
        assertFalse(c.muted)
        assertEquals(0.65f, c.effectiveVolume, 1e-6f)
    }

    @Test
    fun `only the volume keys repeat while held`() {
        assertEquals(setOf(KeyAction.VolumeUp, KeyAction.VolumeDown), KeyAction.entries.filter { it.repeats }.toSet())
    }

    // Regression: the master started at full the instant the engine did; it must rise from silence over about 3 s.
    @Test
    fun `the fade rises in a straight line from silence to full over three seconds`() {
        assertEquals(0f, fadeIn(0))
        assertEquals(0.5f, fadeIn(1_500), 1e-6f)
        assertEquals(1f, fadeIn(3_000))
        assertEquals(1f, fadeIn(60_000))
        assertEquals(0f, fadeIn(-100))
    }

    // 15 s idle closes the overlay; input restarts the idle clock.
    @Test
    fun `the overlay closes after fifteen idle seconds`() {
        assertFalse(overlayExpired(14_999))
        assertTrue(overlayExpired(15_000))
        assertFalse(overlayExpired(0))
    }

    // The HUD must not close under a hand on a control, however long the viewer rests there.
    @Test
    fun `a held control keeps the overlay open at any idle time`() {
        assertFalse(overlayExpired(10 * 60_000L, held = true))
        assertTrue(overlayExpired(15_000, held = false))
    }

    @Test
    fun `held is true while focus is inside or a pointer is down`() {
        val c = Controls()
        assertFalse(c.held)
        c.focusWithin = true
        assertTrue(c.held)
        c.focusWithin = false
        c.pressed = true
        assertTrue(c.held)
        c.pressed = false
        assertFalse(c.held)
        c.popouts = 1
        assertTrue(c.held)
    }

    @Test
    fun `the volume reads as a percent and names a mute`() {
        assertEquals("60 percent", volumeStateText(0.6f, muted = false))
        assertEquals("60 percent, muted", volumeStateText(0.6f, muted = true))
    }

    @Test
    fun `the volume sits on one of twenty one five percent stops`() {
        assertEquals(0, volumeStop(0f))
        assertEquals(12, volumeStop(0.6f))
        assertEquals(12, volumeStop(0.61f))
        assertEquals(20, volumeStop(1f))
        assertEquals(20, volumeStop(2f))
    }

    // The slider's steps must sound even: a linear gain put every audible change into the bottom fifth of the travel.
    @Test
    fun `the audio taper is silent at zero and full at one and quieter than linear between`() {
        assertEquals(0f, audioTaper(0f))
        assertEquals(1f, audioTaper(1f))
        assertEquals(0.125f, audioTaper(0.5f), 1e-6f)
        assertEquals(1f, audioTaper(1.5f))
        assertEquals(0f, audioTaper(-0.5f))
    }
}
