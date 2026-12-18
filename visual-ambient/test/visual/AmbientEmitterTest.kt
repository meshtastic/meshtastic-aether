package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.mood.RhythmView
import org.meshtastic.aether.theme.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The flat scene and the spatial views draw one display list, filled once by the same emitter. */
class AmbientEmitterTest {
    private fun DisplayList.g(index: Int): Group = Group().also { group(index, it) }

    private val sr = 48_000
    private val origin = GeoPoint(45.0, -93.0)
    private val self = 1L

    // The app's default brightness level (Brightness.MID in shared), which sits on a key level, so no blend.
    private val light = SceneLight(
        backgroundTop = 0xFF1A1B26.toInt(),
        backgroundBottom = 0xFF0F1017.toInt(),
        haze = 0xFFECEDF3.toInt(),
        edge = 0xFFB8BAC8.toInt(),
        anchor = 0xFF67EA94.toInt(),
        text = 0xFFECEDF3.toInt(),
        dimFloor = 0.65,
    )

    /** Our node, three others around it, a route through them, a ripple and some encrypted haze. */
    private fun busy(): SceneModel {
        val s = SceneModel(sr)
        s.onEvent(MeshEvent.Self(self, null, origin, 0), 0)
        for ((n, d) in listOf(2L to 0.01, 3L to 0.02, 4L to 0.03)) {
            s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(origin.lat + d, origin.lon + d), true, 0), 0)
        }
        s.update(0)
        s.onEvent(MeshEvent.Route(listOf(2L, 3L, self), 0), 0)
        s.onEvent(MeshEvent.PacketHeard(4, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.onEvent(MeshEvent.PacketHeard(9, PacketKind.Encrypted, 5f, -80, 0, false, 0), 0)
        s.update((0.2 * sr).toLong())
        return s
    }

    private fun flat(scene: SceneModel): DisplayList {
        val space = ScreenSpace(scene.look).also { it.begin(scene, 1600f, 1000f, dp = 2f) }
        return DisplayList().also { AmbientEmitter(scene.look, scene.visual).emit(scene, light, 0.2, space, it) }
    }

    private fun spatial(scene: SceneModel): DisplayList = DisplayList().also {
        scene.visual.spatialView().emit(scene, light, 0.2, it)
    }

    private fun crisp(list: DisplayList, group: Int): Int = (list.g(group).spriteStart until list.g(group).spriteEnd)
        .count { list.sprites[it * DisplayList.SPRITE_STRIDE + SPRITE_CRISP] != 0f }

    private class StubRhythm(private val share: Double = 0.0, private val fade: Double = 1.0) :
        RhythmView by RhythmView.NONE {
        override fun relayShare(node: Long) = if (node == 2L) share else 0.0
        override fun fade(node: Long) = fade
    }

    private fun widths(list: DisplayList): List<Float> =
        (list.g(1).segmentStart until list.g(1).segmentEnd).map { list.lineWidths[it] }

    @Test
    fun `an edge on a node with 70 percent of the relays is 2 point 05 times as wide and others keep their width`() {
        val plain = widths(flat(busy()))
        val scene = busy()
        scene.onParams(ParamValues(rhythm = StubRhythm(share = 0.7)))
        val wide = widths(flat(scene))
        assertEquals(plain.size, wide.size)
        val ratios = plain.indices.map { wide[it] / plain[it] }
        assertEquals(1, ratios.count { kotlin.math.abs(it - 2.05f) < 1e-3f }, "ratios $ratios")
        assertEquals(ratios.size - 1, ratios.count { kotlin.math.abs(it - 1f) < 1e-3f }, "ratios $ratios")
    }

    @Test
    fun `an orb of a node long overdue is dimmer than the same orb on time`() {
        fun coreAlpha(list: DisplayList) = (list.g(3).spriteStart until list.g(3).spriteEnd)
            .filter { list.sprites[it * DisplayList.SPRITE_STRIDE + SPRITE_CRISP] != 0f }
            .sumOf { list.sprites[it * DisplayList.SPRITE_STRIDE + SPRITE_ALPHA].toDouble() }
        val on = coreAlpha(flat(busy()))
        val scene = busy()
        scene.onParams(ParamValues(rhythm = StubRhythm(fade = 0.35)))
        assertTrue(coreAlpha(flat(scene)) < on)
    }

    @Test
    fun `the groups follow the scene passes and only the orbs draw their halos at low resolution`() {
        val list = flat(busy())
        val passes = (0 until list.groupCount).map { list.g(it).pass }
        assertEquals(
            listOf(
                ScenePasses.BACKGROUND,
                ScenePasses.EDGES,
                ScenePasses.ANCHOR,
                ScenePasses.CORES,
                ScenePasses.PULSES,
                ScenePasses.RIPPLES,
            ),
            passes,
        )
        val orbs = passes.indexOf(ScenePasses.CORES)
        assertEquals(ScenePasses.HALOS, list.g(orbs).softPass)
        assertTrue(list.g(orbs).lowResSoft)
        for (g in 0 until list.groupCount) if (g != orbs) assertFalse(list.g(g).lowResSoft, "group $g")
    }

    @Test
    fun `the groups cover every primitive once in order`() {
        val list = flat(busy())
        val last = list.groupCount - 1
        assertEquals(list.spriteCount, list.g(last).spriteEnd)
        assertEquals(list.lineVertexCount / 2, list.g(last).segmentEnd)
        assertEquals(list.ringCount, list.g(last).ringEnd)
        for (g in 0..last) {
            assertTrue(list.g(g).spriteStart <= list.g(g).spriteEnd)
            assertTrue(list.g(g).segmentStart <= list.g(g).segmentEnd)
            assertTrue(list.g(g).ringStart <= list.g(g).ringEnd)
        }
    }

    @Test
    fun `the flat scene and a spatial view hold the same orbs pulses and ripples`() {
        val scene = busy()
        val f = flat(scene)
        val m = spatial(scene)
        val orbs = 3
        val pulses = 4
        val ripples = 5
        assertEquals(scene.orbs.size, crisp(f, orbs))
        assertEquals(crisp(f, orbs), crisp(m, orbs))
        assertEquals(f.g(orbs).spriteEnd - f.g(orbs).spriteStart, m.g(orbs).spriteEnd - m.g(orbs).spriteStart)
        assertTrue(f.g(pulses).segmentEnd > f.g(pulses).segmentStart, "the route draws a pulse")
        assertEquals(
            f.g(pulses).segmentEnd - f.g(pulses).segmentStart,
            m.g(pulses).segmentEnd - m.g(pulses).segmentStart,
        )
        assertEquals(crisp(f, pulses), crisp(m, pulses))
        assertTrue(f.ringCount > 0, "the text packet draws a ripple")
        assertEquals(f.g(ripples).ringEnd - f.g(ripples).ringStart, m.g(ripples).ringEnd - m.g(ripples).ringStart)
    }

    @Test
    fun `the flat haze is in the backdrop and a spatial views haze is a band of sprites`() {
        val scene = busy()
        val f = flat(scene)
        val m = spatial(scene)
        assertTrue(DisplayList.alpha(f.haze) > 0f)
        assertEquals(f.haze, m.haze)
        assertEquals(0, f.g(0).spriteEnd, "the flat scene draws no haze sprites")
        assertEquals(SpatialLayout.HAZE_SPRITES, m.g(0).spriteEnd)
    }

    @Test
    fun `the flat anchor is a soft fill under a ring and a spatial anchor a ring of segments on the floor`() {
        val scene = busy()
        val f = flat(scene)
        val m = spatial(scene)
        val anchor = 2
        assertEquals(1, f.g(anchor).spriteEnd - f.g(anchor).spriteStart)
        assertEquals(0, crisp(f, anchor))
        assertEquals(1, f.g(anchor).ringEnd - f.g(anchor).ringStart)
        assertEquals(SpatialLayout.RING_SEGMENTS, m.g(anchor).segmentEnd - m.g(anchor).segmentStart)
        assertEquals(0, m.g(anchor).spriteEnd - m.g(anchor).spriteStart)
    }

    @Test
    fun `flat strokes are sized in pixels per dp`() {
        val f = flat(busy())
        // The anchor ring's stroke is one dp, 2 pixels here, at its perspective scale.
        val ring = f.g(2).ringStart * DisplayList.RING_STRIDE
        assertTrue(f.rings[ring + RING_WIDTH] in 1f..4f)
    }

    @Test
    fun `a refill reuses the arrays`() {
        val scene = busy()
        val list = flat(scene)
        val space = ScreenSpace(scene.look).also { it.begin(scene, 1600f, 1000f, dp = 2f) }
        val sprites = list.sprites
        val emitter = AmbientEmitter(scene.look, scene.visual)
        repeat(3) { emitter.emit(scene, light, 0.2, space, list) }
        assertTrue(sprites === list.sprites)
    }
}

private const val SPRITE_ALPHA = 7

// Offsets into one sprite and one ring, as SpatialFrame publishes them.
private const val SPRITE_CRISP = 8
private const val RING_WIDTH = 4
