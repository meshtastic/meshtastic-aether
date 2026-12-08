package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import kotlin.math.abs
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeshMoodTest {
    @Test
    fun `a mood that heard nothing holds every neutral at zero confidence`() {
        val s = MeshMood().advance(5 * HOUR)
        assertTrue(s.allFinite())
        assertEquals(0.0, s.activityConfidence)
        assertEquals(0.0, s.reachConfidence)
        assertEquals(0.0, s.linkQualityConfidence)
        assertEquals(0.0, s.sendersConfidence)
        assertEquals(0.0, s.pressureTrendConfidence)
        assertEquals(ParamValues.NEUTRAL, s.params)
        assertEquals(RotationTarget.NEUTRAL.copy(directionStrength = 0.0), s.rotation.copy(directionStrength = 0.0))
        assertEquals(600.0, s.rotation.targetPeriodSeconds)
        assertEquals(0.0, s.density)
        assertEquals(0.5, s.brightness)
        assertEquals(0.15, s.tension, 1e-12)
        assertTrue(s.quiet)
        assertEquals(0, s.batteryMovedNodes)
    }

    @Test
    fun `activity at the top of its own range asks for the busy speed`() {
        val sim = Sim()
        sim.run(12 * 60, 1.0)
        val s = sim.run(30, 20.0)
        assertEquals(1.0, s.activity, 1e-9)
        assertEquals(1.0, s.activityConfidence, 1e-9)
        assertEquals(150.0, s.rotation.targetPeriodSeconds, 1e-6)
    }

    @Test
    fun `activity at the bottom of its own range asks for the quiet speed`() {
        val sim = Sim()
        sim.run(12 * 60, 1.0)
        sim.run(30, 20.0)
        val s = sim.run(3 * 60, 0.0)
        assertEquals(0.0, s.activity, 1e-9)
        assertEquals(1200.0, s.rotation.targetPeriodSeconds, 1e-6)
    }

    @Test
    fun `a quiet hour after a busy day reads low`() {
        val sim = Sim()
        sim.run(23 * 60, 12.0)
        val s = sim.run(60, 0.3)
        assertTrue(s.activity < 0.2, "activity ${s.activity}")
    }

    @Test
    fun `a modest hour after a quiet day reads high instead of staying at the absolute mapping`() {
        val sim = Sim()
        sim.run(23 * 60, 0.3)
        val s = sim.run(60, 3.0)
        assertTrue(s.activity > 0.9, "activity ${s.activity}")
    }

    @Test
    fun `confidence ramps with the number of packets`() {
        val one = MeshMood()
        one.onEvent(packet(1, 1000))
        assertEquals(0.1, one.advance(1000).activityConfidence, 1e-9)
        val ten = MeshMood()
        repeat(10) { ten.onEvent(packet(1L + it, 1000L + it)) }
        assertEquals(1.0, ten.advance(2000).activityConfidence, 1e-9)
    }

    @Test
    fun `sources that need fresh samples lose confidence when the mesh goes quiet`() {
        val sim = Sim()
        val busy = sim.run(30, 5.0)
        assertEquals(1.0, busy.reachConfidence, 1e-9)
        assertEquals(1.0, busy.linkQualityConfidence, 1e-9)
        val quiet = sim.run(3 * 60, 0.0)
        assertTrue(quiet.reachConfidence < 0.01)
        assertTrue(quiet.linkQualityConfidence < 0.01)
        assertEquals(0.0, quiet.sendersConfidence)
    }

    @Test
    fun `senders counts distinct nodes heard in the last 45 minutes`() {
        val m = MeshMood()
        m.onEvent(packet(1, 0))
        m.onEvent(packet(2, 0))
        m.onEvent(packet(1, 4 * MINUTE))
        m.onEvent(packet(3, 30 * MINUTE))
        assertEquals(1.0, m.advance(44 * MINUTE).sendersConfidence, 1e-9)
        assertEquals(1.0 / 3.0, m.advance(50 * MINUTE).sendersConfidence, 1e-9)
        assertEquals(0.0, m.advance(80 * MINUTE).sendersConfidence, 1e-9)
    }

    @Test
    fun `reach rises when the mean hop count rises against its own history`() {
        val sim = Sim()
        sim.run(12 * 60, 2.0, hops = 1)
        val s = sim.run(90, 2.0, hops = 5)
        assertEquals(1.0, s.reach, 1e-9)
        val flat = Sim()
        val f = flat.run(24 * 60, 2.0, hops = 3)
        assertEquals(0.5, f.reach, 1e-6)
    }

    @Test
    fun `link quality falls when the mean snr drops against its own history`() {
        val sim = Sim()
        sim.run(12 * 60, 2.0, snr = 8f)
        val s = sim.run(90, 2.0, snr = -12f)
        assertEquals(0.0, s.linkQuality, 1e-9)
    }

    // The scene's clocks follow the mood: a busy hour quickens the breathing, a strong link slows the anchor ring.
    @Test
    fun `the visual clocks follow activity and link quality and hold neutral without data`() {
        val none = MeshMood().advance(0).params
        assertEquals(1.0, none.breathPeriodScale)
        assertEquals(1.0, none.driftPeriodScale)
        assertEquals(1.0, none.anchorPeriodScale)
        val busy = Sim()
        busy.run(12 * 60, 1.0, snr = -10f)
        val b = busy.run(90, 20.0, snr = 10f).params
        assertTrue(b.breathPeriodScale < 1.0, "busy breath ${b.breathPeriodScale}")
        assertTrue(b.anchorPeriodScale > 1.0, "strong link anchor ${b.anchorPeriodScale}")
        assertEquals("activity", b.drivers.breath)
        assertEquals("activity and link quality", b.drivers.drift)
        val quiet = Sim()
        quiet.run(12 * 60, 8.0, snr = 8f)
        val q = quiet.run(90, 0.5, snr = -12f).params
        assertTrue(q.breathPeriodScale > 1.0, "quiet breath ${q.breathPeriodScale}")
        assertTrue(q.anchorPeriodScale < 1.0, "weak link anchor ${q.anchorPeriodScale}")
    }

    @Test
    fun `gravity tightens with good links and loosens with poor ones and holds neutral without link data`() {
        assertEquals(0.5, MeshMood().advance(0).params.gravity, 1e-12)
        val good = Sim()
        good.run(12 * 60, 2.0, snr = -10f)
        assertTrue(good.run(90, 2.0, snr = 10f).params.gravity > 0.5)
        val poor = Sim()
        poor.run(12 * 60, 2.0, snr = 8f)
        val low = poor.run(90, 2.0, snr = -12f).params
        assertTrue(low.gravity < 0.5)
        assertEquals("link quality", low.drivers.gravity)
    }

    @Test
    fun `packets without hops or snr and single samples never give NaN`() {
        val m = MeshMood()
        m.onEvent(packet(1, 0, snr = null, hops = null))
        assertTrue(m.advance(0).allFinite())
        assertEquals(0.0, m.advance(0).reachConfidence)
        m.onEvent(packet(2, 1000, snr = 3f, hops = 0))
        assertTrue(m.advance(1000).allFinite())
        assertTrue(m.advance(1000 + 400 * HOUR).allFinite())
    }

    @Test
    fun `a clock that runs backwards never moves a signal`() {
        val m = MeshMood()
        repeat(5) { m.onEvent(packet(1L + it, 10 * MINUTE)) }
        val a = m.advance(20 * MINUTE)
        val b = m.advance(5 * MINUTE)
        assertEquals(a, b)
    }

    private fun fallingPressure(m: MeshMood, nodes: List<Long>, perHour: Double, base: Float = 1010f, hours: Double = 3.5) {
        var t = 0L
        while (t <= (hours * HOUR).toLong()) {
            for (n in nodes) m.onEvent(environment(n, t, pressure = (base + perHour * t / HOUR).toFloat()))
            t += 30 * MINUTE
        }
    }

    @Test
    fun `the pressure trend is the median of per node changes over 3 hours`() {
        val m = MeshMood()
        fallingPressure(m, listOf(1, 2, 3), -1.0)
        val s = m.advance((3.5 * HOUR).toLong())
        assertEquals(-0.5, s.pressureTrend, 1e-6)
        assertEquals(1.0, s.pressureTrendConfidence, 1e-9)
        assertEquals(-1, s.rotation.direction)
        assertEquals(0.5, s.rotation.directionStrength, 1e-6)
        assertEquals(0.5, s.params.directionStrength, 1e-6)
        assertEquals(9.0, s.rotation.tiltDegrees, 1e-6)
    }

    @Test
    fun `a node reporting a different absolute pressure does not shift the trend`() {
        val m = MeshMood()
        fallingPressure(m, listOf(1, 2, 3), -1.0)
        fallingPressure(m, listOf(4), 0.0, base = 1040f)
        assertEquals(-0.5, m.advance((3.5 * HOUR).toLong()).pressureTrend, 1e-6)
    }

    @Test
    fun `nodes with less than 3 hours of data are left out of the trend`() {
        val m = MeshMood()
        fallingPressure(m, listOf(1, 2), -1.0)
        for (t in 2L..3L) m.onEvent(environment(9, (t * 60 + 30) * MINUTE, pressure = 1030f - t))
        val s = m.advance((3.5 * HOUR).toLong())
        assertEquals(-0.5, s.pressureTrend, 1e-6)
        assertEquals(2.0 / 3.0, s.pressureTrendConfidence, 1e-9)
    }

    @Test
    fun `under 3 hours of pressure data the trend is neutral and tilt stays at the constant`() {
        val m = MeshMood()
        fallingPressure(m, listOf(1, 2, 3), -1.0, hours = 2.5)
        val s = m.advance((2.5 * HOUR).toLong())
        assertEquals(0.0, s.pressureTrendConfidence)
        assertEquals(0.0, s.pressureTrend)
        assertEquals(0.0, s.rotation.tiltDegrees)
        assertNull(s.params.drivers.tilt)
    }

    @Test
    fun `wind sets the wobble between 1 and 6 degrees`() {
        val m = MeshMood()
        m.onEvent(environment(1, 0, wind = 7.5f))
        m.onEvent(environment(2, 0, wind = 7.5f))
        val s = m.advance(MINUTE)
        assertEquals(0.5, s.wind, 1e-9)
        assertEquals(3.5, s.rotation.wobbleDegrees, 1e-9)
        val calm = MeshMood()
        calm.onEvent(environment(1, 0, wind = 0f))
        calm.onEvent(environment(2, 0, wind = 0f))
        assertEquals(1.0, calm.advance(MINUTE).rotation.wobbleDegrees, 1e-9)
    }

    @Test
    fun `without weather a falling activity turns the cloud counter clockwise`() {
        val sim = Sim()
        sim.run(6 * 60, 5.0)
        val s = sim.run(30, 0.5)
        assertTrue(s.activityTrendConfidence > 0.0)
        assertTrue(s.activityTrend < -0.25, "trend ${s.activityTrend}")
        assertEquals(-1, s.rotation.direction)
        assertTrue(s.rotation.directionStrength >= 0.25)
        assertEquals(s.rotation.directionStrength, s.params.directionStrength, 1e-12)
        assertEquals("activity trend", s.params.drivers.rotationDirection)
    }

    @Test
    fun `without weather a rising activity turns the cloud clockwise`() {
        val sim = Sim()
        sim.run(6 * 60, 0.5)
        val s = sim.run(30, 5.0)
        assertTrue(s.activityTrend > 0.25, "trend ${s.activityTrend}")
        assertEquals(1, s.rotation.direction)
    }

    @Test
    fun `without weather tilt follows relative reach and is neutral without hops`() {
        val sim = Sim()
        sim.run(12 * 60, 2.0, hops = 1)
        val far = sim.run(90, 2.0, hops = 5)
        assertEquals(14.0, far.rotation.tiltDegrees, 1e-6)
        assertEquals("reach", far.params.drivers.tilt)
        val none = Sim()
        assertEquals(0.0, none.run(60, 2.0, hops = null).rotation.tiltDegrees)
    }

    @Test
    fun `phrase speed is 1 without data and spans the four tempo bands with the activity range`() {
        assertEquals(1.0, MeshMood().advance(0).params.phraseSpeed)
        val sim = Sim()
        sim.run(12 * 60, 1.0)
        assertEquals(1.5, sim.run(30, 20.0).params.phraseSpeed)
        assertEquals(0.5, sim.run(3 * 60, 0.0).params.phraseSpeed)
    }

    @Test
    fun `mode lean is bright for a link better than usual and dark for worse and zero with no data`() {
        assertEquals(0.0, MeshMood().advance(0).params.modeLean)
        val good = Sim()
        good.run(12 * 60, 2.0, snr = -10f)
        assertEquals(1.0, good.run(90, 2.0, snr = 10f).params.modeLean, 1e-9)
        val bad = Sim()
        bad.run(12 * 60, 2.0, snr = 10f)
        assertEquals(-1.0, bad.run(90, 2.0, snr = -10f).params.modeLean, 1e-9)
    }

    @Test
    fun `warmth alone sets the mode lean`() {
        val m = MeshMood()
        for (h in 0..23) for (n in 1L..2L) m.onEvent(environment(n, h * HOUR, temperature = (h % 12).toFloat()))
        val s = m.advance(23 * HOUR + MINUTE)
        assertEquals(1.0, s.warmthConfidence, 1e-9)
        assertEquals((s.warmth - 0.5) * 2, s.params.modeLean, 1e-9)
    }

    @Test
    fun `pentatonic bias opens with distinct senders and closes at the top of activity`() {
        assertEquals(0.0, MeshMood().advance(0).params.scalePentatonicBias)
        val sim = Sim()
        sim.run(12 * 60, 1.0)
        val busy = sim.run(30, 20.0)
        assertEquals(0.0, busy.params.scalePentatonicBias, 1e-9)
        val calm = sim.run(20, 0.0)
        assertTrue(calm.params.scalePentatonicBias > 0.05, "bias ${calm.params.scalePentatonicBias}")
        assertTrue(calm.params.scalePentatonicBias <= 1.0)
    }

    @Test
    fun `an ordinary mesh never gives an out of range value`() {
        val sim = Sim()
        val s = sim.run(3 * 60, 4.0)
        for (v in listOf(s.activity, s.reach, s.linkQuality, s.senders, s.warmth, s.wind, s.density, s.brightness, s.tension)) {
            assertTrue(v in 0.0..1.0)
        }
        assertTrue(abs(s.params.modeLean) <= 1.0)
        assertTrue(s.rotation.tiltDegrees + s.rotation.wobbleDegrees <= 20.0)
    }

    private fun trendingSeries(m: MeshMood, nodes: List<Long>, perHour: Double, hours: Int = 3, make: (Long, Long, Double) -> MeshEvent) {
        for (h in 0..hours) for (n in nodes) m.onEvent(make(n, h * HOUR, perHour * h))
    }

    @Test
    fun `with no pressure a warming mesh turns the cloud clockwise and a cooling one counter clockwise`() {
        val warm = MeshMood()
        trendingSeries(
            warm,
            listOf(1, 2, 3),
            2.5 / 3
        ) { n, at, d -> environment(n, at, temperature = (10.0 + d).toFloat()) }
        val w = warm.advance(3 * HOUR + MINUTE)
        assertEquals(0.5, w.temperatureTrend, 1e-6)
        assertEquals(1.0, w.temperatureTrendConfidence, 1e-9)
        assertEquals(1, w.params.rotationDirection)
        assertEquals(0.5, w.params.directionStrength, 1e-6)
        assertEquals("temperature trend", w.params.drivers.rotationDirection)
        val cool = MeshMood()
        trendingSeries(
            cool,
            listOf(1, 2, 3),
            -2.5 / 3
        ) { n, at, d -> environment(n, at, temperature = (10.0 + d).toFloat()) }
        val c = cool.advance(3 * HOUR + MINUTE)
        assertEquals(-1, c.params.rotationDirection)
        assertEquals("temperature trend", c.params.drivers.rotationDirection)
    }

    @Test
    fun `pressure outranks temperature for the direction`() {
        val m = MeshMood()
        fallingPressure(m, listOf(1, 2, 3), -1.0)
        for (h in 0..3) for (n in 1L..3L) m.onEvent(environment(n, h * HOUR, temperature = (10.0 + h).toFloat()))
        val s = m.advance((3.5 * HOUR).toLong())
        assertEquals(-1, s.params.rotationDirection)
        assertEquals("pressure trend", s.params.drivers.rotationDirection)
    }

    @Test
    fun `with no weather a charging battery turns the cloud clockwise and only nodes whose level moved count`() {
        val m = MeshMood()
        trendingSeries(m, listOf(1, 2, 3), 2.0) { n, at, d -> health(n, at, (50 + d).toInt()) }
        for (h in 0..3) for (n in 10L..14L) m.onEvent(health(n, h * HOUR, 80))
        val s = m.advance(3 * HOUR + MINUTE)
        assertEquals(3, s.batteryMovedNodes)
        assertEquals(0.6, s.batteryTrend, 1e-9)
        assertEquals(1.0, s.batteryTrendConfidence, 1e-9)
        assertEquals(1, s.params.rotationDirection)
        assertEquals("battery trend", s.params.drivers.rotationDirection)
    }

    @Test
    fun `a draining battery turns the cloud counter clockwise and an externally powered one counts for nothing`() {
        val m = MeshMood()
        trendingSeries(m, listOf(1, 2, 3), -2.0) { n, at, d -> health(n, at, (60 + d).toInt()) }
        for (h in 0..3) for (n in 10L..14L) m.onEvent(health(n, h * HOUR, 101))
        val s = m.advance(3 * HOUR + MINUTE)
        assertEquals(3, s.batteryMovedNodes)
        assertEquals(-0.6, s.batteryTrend, 1e-9)
        assertEquals(-1, s.params.rotationDirection)
    }

    @Test
    fun `temperature outranks battery for the direction`() {
        val m = MeshMood()
        trendingSeries(m, listOf(1, 2, 3), 2.0) { n, at, d -> health(n, at, (50 + d).toInt()) }
        trendingSeries(
            m,
            listOf(1, 2, 3),
            -2.5 / 3
        ) { n, at, d -> environment(n, at, temperature = (10.0 + d).toFloat()) }
        val s = m.advance(3 * HOUR + MINUTE)
        assertEquals(-1, s.params.rotationDirection)
        assertEquals("temperature trend", s.params.drivers.rotationDirection)
    }

    @Test
    fun `without wind the wobble follows relative senders and reaches the driven maximum for a full mesh`() {
        val m = MeshMood()
        for (n in 1L..30L) m.onEvent(packet(n, n))
        val s = m.advance(MINUTE)
        assertEquals("senders", s.params.drivers.wobble)
        assertEquals(6.0, s.rotation.wobbleDegrees, 1e-9)
        assertEquals(6.0, s.params.wobbleDegrees, 1e-9)
    }

    // Real meshes send channel use on nearly every node and wind almost never, so this is the wobble's usual driver.
    @Test
    fun `without wind the wobble follows the median channel use of the nodes reporting it`() {
        val m = MeshMood()
        for (n in 1L..30L) m.onEvent(packet(n, n))
        for (n in 1L..3L) m.onEvent(MeshEvent.Health(n, 80, null, null, 0L, channelUtilPct = 25f))
        val s = m.advance(MINUTE)
        assertEquals("channel use", s.params.drivers.wobble)
        assertEquals(3.5, s.params.wobbleDegrees, 1e-9)
        m.onEvent(environment(1, MINUTE, wind = 0f))
        m.onEvent(environment(2, MINUTE, wind = 0f))
        assertEquals("wind", m.advance(2 * MINUTE).params.drivers.wobble)
    }

    @Test
    fun `the neutral wobble sits inside the driven range and wind wins over senders`() {
        val none = MeshMood().advance(MINUTE)
        assertEquals(3.0, none.params.wobbleDegrees, 1e-9)
        assertNull(none.params.drivers.wobble)
        val m = MeshMood()
        for (n in 1L..30L) m.onEvent(packet(n, n))
        m.onEvent(environment(1, 0, wind = 0f))
        m.onEvent(environment(2, 0, wind = 0f))
        val s = m.advance(MINUTE)
        assertEquals("wind", s.params.drivers.wobble)
        assertEquals(1.0, s.params.wobbleDegrees, 1e-9)
    }

    @Test
    fun `a connect burst during warm up feeds no signal`() {
        val m = MeshMood()
        m.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, 0))
        for (i in 0 until 60) m.onEvent(packet(1L + i % 20, 100L + i * 10))
        val warming = m.advance(2000)
        assertTrue(m.warmingUp)
        assertTrue(warming.warmingUp)
        assertEquals(0.0, warming.activityConfidence)
        assertEquals(0.0, warming.sendersConfidence)
        assertEquals(0.0, warming.density)
        assertEquals(0.0, m.fastRate)
        assertEquals(0, m.activeNodes(HOUR))
        assertTrue(!warming.quiet, "warming up is never quiet")
        m.onEvent(MeshEvent.Connection(ConnectionState.Connected, 3000))
        m.onEvent(packet(1, 3100))
        assertEquals(0.1, m.advance(3100).activityConfidence, 1e-9)
        assertEquals(1, m.activeNodes(HOUR))
    }

    @Test
    fun `the fast rate is one packet over the 2 second time constant and decays by it`() {
        val m = MeshMood()
        m.onEvent(packet(1, 0))
        assertEquals(0.5, m.fastRate, 1e-9)
        m.advance(2000)
        assertEquals(0.5 * exp(-1.0), m.fastRate, 1e-9)
    }

    @Test
    fun `active nodes counts the nodes heard inside the window parameter`() {
        val m = MeshMood()
        m.onEvent(packet(1, 0))
        m.onEvent(packet(2, 10 * MINUTE))
        m.advance(20 * MINUTE)
        assertEquals(1, m.activeNodes(15 * MINUTE))
        assertEquals(2, m.activeNodes(30 * MINUTE))
        assertEquals(0, m.activeNodes(5 * MINUTE))
    }

    @Test
    fun `channel utilization at 50 percent adds its full weight to density and tension`() {
        val m = MeshMood()
        m.onEvent(MeshEvent.Vitals(50f, null, 0))
        val s = m.advance(MINUTE)
        assertEquals(0.2, s.density, 1e-9)
        assertEquals(0.3 + 0.3 * 0.5, s.tension, 1e-9)
    }

    @Test
    fun `a better link than usual is brighter and a worse one is more tense by the link weight`() {
        val good = Sim()
        good.run(12 * 60, 2.0, snr = -10f)
        val g = good.run(90, 2.0, snr = 10f)
        val bad = Sim()
        bad.run(12 * 60, 2.0, snr = 10f)
        val b = bad.run(90, 2.0, snr = -10f)
        assertEquals(1.0, g.brightness, 1e-9)
        assertEquals(0.0, b.brightness, 1e-9)
        // No node reports channel use here, so the link's 0.3 weight is renormalized over the 0.7 that has data.
        assertEquals(0.3 / 0.7, b.tension - g.tension, 1e-9)
    }

    @Test
    fun `a rate that is high for this mesh is not quiet however small it is in absolute terms`() {
        val sim = Sim()
        sim.run(23 * 60, 0.5)
        val busy = sim.run(60, 4.0)
        assertTrue(!busy.quiet, "activity ${busy.activity}")
        val calm = Sim()
        calm.run(23 * 60, 12.0)
        assertTrue(calm.run(60, 3.0).quiet)
    }

    // Regression: the lean divided by two whatever the confidences, so link quality alone topped out at 0.5 and never
    // crossed the scale picker's 0.6 entry threshold on a mesh without temperature reports.
    @Test
    fun `link quality alone at full confidence leans the mode past the scale picker threshold`() {
        val good = Sim()
        good.run(12 * 60, 2.0, snr = -10f)
        val s = good.run(90, 2.0, snr = 10f)
        assertEquals(1.0, s.linkQualityConfidence, 1e-9)
        assertEquals(0.0, s.warmthConfidence)
        assertTrue(s.params.modeLean > 0.6, "lean ${s.params.modeLean}")
    }

    @Test
    fun `link and warmth at full confidence average their leans`() {
        val m = MeshMood()
        for (h in 0..23) for (n in 1L..2L) m.onEvent(environment(n, h * HOUR, temperature = (h % 12).toFloat()))
        for (i in 0 until 40) m.onEvent(packet(1L + i % 4, 23 * HOUR + i * 1000L, snr = 5f))
        val s = m.advance(23 * HOUR + MINUTE)
        assertEquals(1.0, s.warmthConfidence, 1e-9)
        assertEquals(1.0, s.linkQualityConfidence, 1e-9)
        assertEquals((s.warmth - 0.5) + (s.linkQuality - 0.5), s.params.modeLean, 1e-9)
    }

    // Regression: the range observed the decayed rate from the first packet, while it was still climbing from zero, so
    // its low end sat near zero for a day and a steady mesh read busy against it.
    @Test
    fun `a steady mesh reads the middle of its own range once the start up climb has passed`() {
        val s = Sim().run(3 * 60, 6.0)
        assertTrue(s.activity in 0.3..0.7, "activity ${s.activity}")
        assertEquals(1.0, s.params.phraseSpeed)
    }

    // Regression: senders times one minus activity needed both near an extreme at once, so the pull toward pentatonic
    // almost never reached the scale picker's 0.7 entry threshold.
    @Test
    fun `many more senders than usual at the usual pace open the scale past the pentatonic threshold`() {
        val m = MeshMood()
        var t = 0L
        var next = 0L
        var s = m.advance(t)
        while (t < 12 * HOUR) {
            t += 30_000L
            m.onEvent(packet(1 + next++ % 2, t))
            s = m.advance(t)
        }
        while (t < 12 * HOUR + 40 * MINUTE) {
            t += 30_000L
            m.onEvent(packet(100 + next++ % 30, t))
            s = m.advance(t)
        }
        assertTrue(s.params.scalePentatonicBias > 0.7, "bias ${s.params.scalePentatonicBias}")
    }

    @Test
    fun `a steady mesh holds the scale modal`() {
        assertEquals(0.0, Sim().run(3 * 60, 6.0).params.scalePentatonicBias, 1e-9)
    }

    @Test
    fun `the mean hop count is the mean of packets that carried one and unknown before any did`() {
        assertNull(MeshMood().advance(0).params.meanHops)
        assertNull(Sim().run(30, 4.0, hops = null).params.meanHops)
        assertEquals(2.0, Sim().run(30, 4.0, hops = 2).params.meanHops!!, 1e-9)
    }

    @Test
    fun `silence is zero right after a packet and full ten minutes on`() {
        val m = MeshMood()
        for (i in 0 until 20) m.onEvent(packet(1L + i % 3, i * 1000L))
        assertEquals(0.0, m.advance(20_000L).silence, 1e-9)
        val later = m.advance(19_000L + 10 * MINUTE)
        assertEquals(1.0, later.silence, 1e-9)
        assertEquals(1.0, later.silenceConfidence, 1e-9)
        assertEquals(0.0, MeshMood().advance(HOUR).silenceConfidence)
    }

    @Test
    fun `the median channel use of the reporting nodes reaches the snapshot`() {
        val m = MeshMood()
        for (n in 1L..3L) m.onEvent(MeshEvent.Health(n, null, null, null, 0L, channelUtilPct = 10f * n))
        val s = m.advance(MINUTE)
        assertEquals(20.0 / 50.0, s.channelUse, 1e-9)
        assertEquals(1.0, s.channelUseConfidence, 1e-9)
    }

    // Regression: density and tension read only our own node's channel use, which MQTT never carries, and counted it
    // as zero, so density topped out at 0.8 and tension at 0.7 over a broker.
    @Test
    fun `without our own channel use the median of the reporting nodes stands in`() {
        val withOwn = Sim()
        withOwn.run(3 * 60, 6.0)
        withOwn.mood.onEvent(MeshEvent.Vitals(25f, null, withOwn.now))
        val own = withOwn.run(1, 6.0)
        val viaMesh = Sim()
        viaMesh.run(3 * 60, 6.0)
        for (n in 1L..3L) viaMesh.mood.onEvent(MeshEvent.Health(n, null, null, null, viaMesh.now, channelUtilPct = 25f))
        val mesh = viaMesh.run(1, 6.0)
        assertEquals(1.0, mesh.channelUseConfidence, 1e-9)
        assertEquals(own.density, mesh.density, 1e-9)
        assertEquals(own.tension, mesh.tension, 1e-9)
    }

    @Test
    fun `with no channel use anywhere its weight goes to the trusted signals`() {
        val s = Sim().run(3 * 60, 6.0)
        val pace = (s.density * 0.8 - 0.3 * s.senders * s.sendersConfidence) / 0.5
        assertTrue(pace in 0.0..1.0, "pace $pace")
        assertEquals(0.0, s.channelUseConfidence)
        assertEquals((0.4 * pace + 0.3 * (1 - s.brightness)) / 0.7, s.tension, 1e-9)
    }

    @Test
    fun `a barely trusted link moves the brightness only as far as its confidence`() {
        val m = MeshMood()
        m.onEvent(packet(1, 0L, snr = 10f))
        val s = m.advance(1000L)
        assertTrue(s.linkQualityConfidence < 0.5)
        assertEquals(0.5 + (s.linkQuality - 0.5) * s.linkQualityConfidence, s.brightness, 1e-9)
    }

    // MQTT never delivers LocalStats: everything built on them must sit at neutral there.
    @Test
    fun `a mesh heard without LocalStats keeps the local signals neutral`() {
        assertEquals(LocalSignals.NEUTRAL, Sim().run(60, 6.0).local)
    }

    @Test
    fun `LocalStats reach the snapshot`() {
        val sim = Sim()
        sim.run(10, 6.0)
        sim.mood.onEvent(MeshEvent.Stats(10, 40, 0, 0, 0, -105, 100, sim.now))
        val s = sim.run(1, 6.0)
        assertEquals(0.25, s.local.online, 1e-9)
        assertEquals(0.5, s.local.interference, 1e-9)
    }

    @Test
    fun `failed deliveries add a little friction to the tension and fade`() {
        fun after(failed: Boolean): Pair<Sim, MoodSnapshot> {
            val sim = Sim()
            sim.run(3 * 60, 6.0)
            repeat(3) { sim.mood.onEvent(packet(1, sim.now).copy(kind = PacketKind.Routing, routingFailure = failed)) }
            return sim to sim.mood.advance(sim.now)
        }
        val calm = after(false).second
        val (sim, rough) = after(true)
        assertEquals(1.0 - exp(-1.0), rough.friction, 1e-6)
        assertEquals(calm.tension + 0.15 * rough.friction, rough.tension, 1e-9)
        assertTrue(sim.run(60, 6.0).friction < 0.01)
        assertEquals(0.0, calm.friction)
    }

    @Test
    fun `the packet rate reads close to the mesh's pace from its first minute`() {
        val busy = Sim()
        busy.run(minutes = 1, perMinute = 20.0)
        assertTrue(busy.mood.packetsPerMinute in 15.0..25.0, "busy after a minute: ${busy.mood.packetsPerMinute}")
        busy.run(minutes = 30, perMinute = 20.0)
        assertTrue(busy.mood.packetsPerMinute in 18.0..22.0, "busy settled: ${busy.mood.packetsPerMinute}")
        val lone = MeshMood()
        lone.onEvent(packet(1L, 0L))
        lone.advance(10_000L)
        assertTrue(lone.packetsPerMinute < 2.0, "one packet reads quiet: ${lone.packetsPerMinute}")
        assertEquals(0.0, MeshMood().packetsPerMinute)
    }
}
