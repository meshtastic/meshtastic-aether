package org.meshtastic.aether.mood

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ParamPinsTest {
    // docs/mesh-driven-parameters.md: one turn is never faster than 150 s, and the quietest mesh turns in 1200 s.
    @Test
    fun `a turn time pin stays between the floor and the quiet period`() {
        assertEquals(150.0, ParamPins.NONE.pin(ParamKey.TurnTime, 30.0)[ParamKey.TurnTime])
        assertEquals(1200.0, ParamPins.NONE.pin(ParamKey.TurnTime, 9_000.0)[ParamKey.TurnTime])
        assertEquals(420.0, ParamPins.NONE.pin(ParamKey.TurnTime, 420.0)[ParamKey.TurnTime])
    }

    // The comfort cap: tilt and wobble together at most 20 degrees off level, the tilt kept first.
    @Test
    fun `pinned tilt and wobble together never pass twenty degrees`() {
        val pins = ParamPins.NONE.pin(ParamKey.Tilt, 18.0).pin(ParamKey.Wobble, 6.0)
        val p = pins.applyTo(ParamValues.NEUTRAL)
        assertEquals(18.0, p.tiltDegrees)
        assertEquals(2.0, p.wobbleDegrees)
        val tiltOnly = ParamPins.NONE.pin(ParamKey.Tilt, 30.0).applyTo(ParamValues(wobbleDegrees = 3.0))
        assertEquals(20.0, tiltOnly.tiltDegrees)
        assertEquals(0.0, tiltOnly.wobbleDegrees, "a driven wobble gives way to a pinned tilt at the cap")
    }

    // The phrase speed takes only its four bands, 0.5 0.75 1.0 and 1.5, driven or pinned.
    @Test
    fun `a phrase speed pin snaps to the nearest band`() {
        assertEquals(1.0, ParamPins.NONE.pin(ParamKey.PhraseSpeed, 1.2)[ParamKey.PhraseSpeed])
        assertEquals(1.5, ParamPins.NONE.pin(ParamKey.PhraseSpeed, 1.3)[ParamKey.PhraseSpeed])
        assertEquals(0.5, ParamPins.NONE.pin(ParamKey.PhraseSpeed, 0.1)[ParamKey.PhraseSpeed])
        assertEquals(1.5, ParamPins.NONE.pin(ParamKey.PhraseSpeed, 4.0)[ParamKey.PhraseSpeed])
    }

    @Test
    fun `a pin outside its range is clamped and a value that is not finite is refused`() {
        assertEquals(1.0, ParamPins.NONE.pin(ParamKey.ModeLean, 3.0)[ParamKey.ModeLean])
        assertEquals(0.0, ParamPins.NONE.pin(ParamKey.Gravity, -1.0)[ParamKey.Gravity])
        assertEquals(-1.0, ParamPins.NONE.pin(ParamKey.RotationDirection, -0.2)[ParamKey.RotationDirection])
        assertSame(ParamPins.NONE, ParamPins.NONE.pin(ParamKey.Tilt, Double.NaN))
        // The breathing moves at most 0.7 octave either way.
        val breath = requireNotNull(ParamPins.NONE.pin(ParamKey.BreathPeriod, 5.0)[ParamKey.BreathPeriod])
        assertEquals(1.6245, breath, 1e-3)
    }

    @Test
    fun `a pinned row shows pinned as its driver and drops the mesh reading`() {
        val driven = ParamValues(
            modeLean = 0.4,
            drivers = ParamDrivers(modeLean = "link quality", tilt = "reach", readings = mapOf("mode lean" to "0.70")),
        )
        val p = ParamPins.NONE.pin(ParamKey.ModeLean, -0.5).applyTo(driven)
        assertEquals(-0.5, p.modeLean)
        val row = p.describe().first { it.key == ParamKey.ModeLean }
        assertEquals("pinned", row.driverText)
        assertEquals("reach", p.drivers.tilt, "an unpinned row keeps its driver")
    }

    @Test
    fun `no pins leave the parameters as the mesh drives them`() {
        val driven = ParamValues(tiltDegrees = 9.0, wobbleDegrees = 5.0, phraseSpeed = 0.75, gravity = 0.8)
        assertSame(driven, ParamPins.NONE.applyTo(driven))
        val other = ParamPins.NONE.pin(ParamKey.Gravity, 0.2).applyTo(driven)
        assertEquals(9.0, other.tiltDegrees)
        assertEquals(5.0, other.wobbleDegrees)
        assertEquals(0.75, other.phraseSpeed)
    }

    @Test
    fun `a pinned direction is full strength so the turning takes it`() {
        val p = ParamPins.NONE.pin(ParamKey.RotationDirection, -1.0).applyTo(ParamValues.NEUTRAL)
        assertEquals(-1, p.rotationDirection)
        assertEquals(1.0, p.directionStrength)
    }

    @Test
    fun `nudges move by a step and stop at the range`() {
        assertEquals(9.0, ParamKey.Tilt.nudge(8.0, 1))
        assertEquals(20.0, ParamKey.Tilt.nudge(19.5, 3))
        assertEquals(0.75, ParamKey.PhraseSpeed.nudge(1.0, -1))
        assertEquals(1.5, ParamKey.PhraseSpeed.nudge(1.5, 1))
        assertEquals(-1.0, ParamKey.RotationDirection.nudge(1.0, 1))
        assertEquals(0.3, ParamKey.ModeLean.nudge(0.2, 1), 1e-9)
        assertEquals(180.0, ParamKey.TurnTime.nudge(150.0, 1))
    }

    @Test
    fun `tune text pins each key and a later key wins`() {
        val pins = ParamPins.parse(listOf("tilt=8,wobble=2", "turn-time=300", "tilt=10")).getOrThrow()
        assertEquals(setOf(ParamKey.Tilt, ParamKey.Wobble, ParamKey.TurnTime), pins.keys)
        assertEquals(10.0, pins[ParamKey.Tilt])
        assertEquals("turn-time=300.00,tilt=10.00,wobble=2.00", pins.format())
        val ccw = ParamPins.parse(listOf("rotation-direction=counter-clockwise")).getOrThrow()
        assertEquals(-1.0, ccw[ParamKey.RotationDirection])
        assertTrue(ParamPins.parse(emptyList()).getOrThrow().isEmpty)
    }

    @Test
    fun `tune text with an unknown key or a bad value is an error`() {
        assertTrue(ParamPins.parse(listOf("signal-gain=2")).isFailure)
        assertTrue(ParamPins.parse(listOf("tilt=steep")).isFailure)
        assertTrue(ParamPins.parse(listOf("tilt")).isFailure)
        assertTrue(ParamPins.parse(listOf("tilt=NaN")).isFailure)
    }

    @Test
    fun `every debug panel row has a pin key with its flag`() {
        val rows = ParamValues.NEUTRAL.describe()
        assertEquals(ParamKey.entries.toList(), rows.map { it.key })
        assertEquals(ParamKey.TurnTime, ParamKey.byFlag("turn-time"))
        assertNull(ParamKey.byFlag("turn time"))
    }

    // Regression guard: pins set on the mood reach the parameters every genre and the scene read.
    @Test
    fun `a mood with pins hands out the pinned parameters`() {
        val mood = MeshMood()
        mood.pins = ParamPins.NONE.pin(ParamKey.Tilt, 8.0).pin(ParamKey.PhraseSpeed, 0.5)
        val p = mood.advance(1_700_000_000_000L).params
        assertEquals(8.0, p.tiltDegrees)
        assertEquals(0.5, p.phraseSpeed)
        assertEquals("pinned", p.drivers.tilt)
        mood.pins = ParamPins.NONE
        assertEquals(ParamValues.NEUTRAL.phraseSpeed, mood.advance(1_700_000_001_000L).params.phraseSpeed)
    }
}
