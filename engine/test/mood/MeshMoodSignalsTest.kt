package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeshMoodSignalsTest {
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
