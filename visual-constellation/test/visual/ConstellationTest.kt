package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private const val SPRITE_ALPHA = 7

class ConstellationTest {
    private val sr = 1000
    private val light = SceneLight(0xFF000000.toInt(), 0xFF000010.toInt(), 0, -1, -1, -1, dimFloor = 1.0)

    private fun scene(vararg places: Pair<Long, GeoPoint?>): SceneModel {
        val s = SceneModel(sr, ConstellationVisual)
        s.origin = GeoPoint(0.0, 0.0)
        for ((n, p) in places) s.onEvent(MeshEvent.NodeSeen(n, null, p, true, 0), 0)
        s.update(0)
        return s
    }

    private fun star(s: SceneModel, node: Long) = s.orb(node)!!.visualState(ConstellationVisual) as Star

    @Test
    fun `a star stands at its node's true bearing and nearer nodes stand nearer the centre`() {
        val s = scene(
            1L to GeoPoint(0.01, 0.0),
            2L to GeoPoint(0.0, 0.05),
            3L to GeoPoint(-0.5, 0.0),
            4L to null,
        )
        assertTrue(star(s, 1).y < 0 && kotlin.math.abs(star(s, 1).x) < 1e-9, "north is up")
        assertTrue(star(s, 2).x > 0 && kotlin.math.abs(star(s, 2).y) < 1e-9, "east is right")
        assertTrue(star(s, 3).y > 0, "south is down")
        val near = hypot(star(s, 1).x, star(s, 1).y)
        val far = hypot(star(s, 3).x, star(s, 3).y)
        assertTrue(near < far, "$near < $far")
        assertTrue(far <= 0.9, "the farthest placed star stays inside the rim: $far")
        assertTrue(hypot(star(s, 4).x, star(s, 4).y) > 0.9, "a node with no place stands on the rim")
    }

    @Test
    fun `each star draws a halo and a core in both views and a packet sends a ring`() {
        val s = scene(*Array(30) { (it + 1L) to GeoPoint(it * 0.001, it * 0.002) })
        s.onEvent(MeshEvent.PacketHeard(5, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(sr / 2L)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.5, 800f, 480f, 2f, flat)
        assertEquals(60, flat.spriteCount)
        assertTrue(flat.ringCount >= 2, "the anchor and at least one packet ring: ${flat.ringCount}")
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.5, spatial)
        assertEquals(60, spatial.spriteCount)
        for (i in 0 until spatial.spriteCount) {
            val y = spatial.sprites[i * DisplayList.SPRITE_STRIDE + 1]
            assertTrue(y > SpatialLayout.EYE_METERS - 0.5, "a star hangs at or above eye height: $y")
        }
    }

    @Test
    fun `the sky follows the brightness level and draws nothing at zero gain`() {
        val lit = light.copy(backgroundTop = 0xFF0F1017.toInt(), backgroundBottom = 0xFF141824.toInt())
        val s = scene(1L to GeoPoint(0.01, 0.0))
        val out = DisplayList()
        FlatScene().emit(s, lit, 0.0, 100f, 100f, 1f, out)
        assertEquals(lit.backgroundTop, out.top)
        assertEquals(lit.backgroundBottom, out.bottom)
        FlatScene().emit(s, lit.copy(gain = 0.0), 0.0, 100f, 100f, 1f, out)
        assertEquals(DisplayList.BLACK, out.top)
        assertEquals(DisplayList.BLACK, out.bottom)
        for (i in 0 until out.spriteCount) assertEquals(0f, out.sprites[i * DisplayList.SPRITE_STRIDE + SPRITE_ALPHA])
        for (i in 0 until out.ringCount) assertEquals(0f, out.rings[i * DisplayList.RING_STRIDE + 8])
    }

    @Test
    fun `under reduced motion star twinkle runs at half pace`() {
        val calm = scene(1L to GeoPoint(0.01, 0.0)).apply { reducedMotion = true }
        val usual = scene(1L to GeoPoint(0.01, 0.0))
        calm.update(10L * sr)
        usual.update(10L * sr)
        val calmSeconds = (calm.visual as ConstellationInstance).seconds
        val usualSeconds = (usual.visual as ConstellationInstance).seconds
        assertEquals(ReducedMotion.TURN_SCALE * 10.0, calmSeconds, 1e-9)
        assertEquals(10.0, usualSeconds, 1e-9)
    }

    /** Milliseconds a frame for [count] stars on a 1920 x 1080 view, after a few frames to warm up. */
    private fun msPerFrame(count: Int): Double {
        val s = scene(*Array(count) { (it + 1L) to GeoPoint((it % 50) * 0.003, (it / 50) * 0.003) })
        val view = FlatScene()
        val out = DisplayList()
        repeat(5) { view.emit(s, light, it.toDouble(), 1920f, 1080f, 2f, out) }
        val start = TimeSource.Monotonic.markNow()
        repeat(20) { view.emit(s, light, it.toDouble(), 1920f, 1080f, 2f, out) }
        assertEquals(count * 2, out.spriteCount)
        return start.elapsedNow().inWholeMicroseconds / 20.0 / 1000
    }

    @Test
    fun `two thousand stars fill a frame without walking every pair`() {
        val perFrame = msPerFrame(2000)
        // Under 1 ms on a desktop JVM and about 10 ms under CI's coverage agent. Wasm and iOS simulator test builds are
        // unoptimized and run on shared runners, so an absolute bound there only measures the runner. Where the frame
        // misses the bound, the test compares it with a quarter of the stars instead. Walking every pair makes four
        // times the stars cost sixteen times as much; a frame that grows with the stars costs about four times as much.
        if (perFrame >= 50.0) {
            val quarter = msPerFrame(500)
            assertTrue(perFrame < quarter * 8, "$perFrame ms a frame for 2000 stars, $quarter ms for 500")
        }
        println("Constellation 2000 stars: $perFrame ms a frame")
    }

    @Test
    fun `constellation is a finished visual the picker offers`() {
        assertFalse(ConstellationVisual.experimental)
        assertEquals("constellation", ConstellationVisual.id)
    }

    @Test
    fun `stars pulses rings and the anchor wear their nodes own colors`() {
        val bg = 0xFF0F1017.toInt()
        val testLight = light.copy(backgroundTop = bg, anchor = 0xFF67EA94.toInt())
        val flat = DisplayList()
        assertAnchorlessAnchorRing(testLight, flat)

        val selfNode = 0x0A40C8F0L
        val brightNode = 0x0AE06040L
        val darkNode = 0x000010L
        val s = SceneModel(sr, ConstellationVisual)
        s.onEvent(MeshEvent.Self(selfNode, null, GeoPoint(0.0, 0.0), 0), 0)
        s.onEvent(MeshEvent.NodeSeen(brightNode, null, GeoPoint(0.01, 0.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(darkNode, null, GeoPoint(0.0, 0.02), true, 0), 0)
        s.update(0)
        s.onEvent(MeshEvent.Route(listOf(brightNode, selfNode), 0), 0)
        s.onEvent(MeshEvent.PacketHeard(brightNode, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(sr / 5L)
        FlatScene().emit(s, testLight, 0.2, 800f, 480f, 2f, flat)

        val bgRgb = rgbOf(bg)
        val colors = NodeColors(nodeRgb(selfNode, bgRgb), nodeRgb(brightNode, bgRgb), nodeRgb(darkNode, bgRgb))
        assertTrue(contrastRatio(colors.dark, bgRgb) >= MIN_NODE_CONTRAST)

        val g = Group()
        for (gi in 0 until flat.groupCount) {
            flat.group(gi, g)
            when (g.pass) {
                ScenePasses.ANCHOR -> {
                    assertEquals(1, g.ringEnd - g.ringStart)
                    assertRingRgb(flat, g.ringStart, colors.self)
                }

                ScenePasses.CORES -> assertCoreColors(flat, g, colors)

                ScenePasses.PULSES -> assertPulseColor(flat, g, colors.bright)

                ScenePasses.RIPPLES -> {
                    assertTrue(g.ringEnd > g.ringStart)
                    for (ri in g.ringStart until g.ringEnd) assertRingRgb(flat, ri, colors.bright)
                }
            }
        }
    }

    private class NodeColors(val self: Rgb, val bright: Rgb, val dark: Rgb)

    private fun assertAnchorlessAnchorRing(testLight: SceneLight, flat: DisplayList) {
        val anchorless = scene(1L to GeoPoint(0.01, 0.0))
        FlatScene().emit(anchorless, testLight, 0.0, 800f, 480f, 2f, flat)
        val g = Group()
        for (gi in 0 until flat.groupCount) {
            flat.group(gi, g)
            if (g.pass == ScenePasses.ANCHOR) {
                assertRingRgb(flat, g.ringStart, testLight.anchor)
            }
        }
    }

    private fun assertCoreColors(flat: DisplayList, g: Group, colors: NodeColors) {
        assertTrue(g.lowResSoft, "star halos draw on the low-res soft layer")
        assertEquals(4, g.spriteEnd - g.spriteStart)
        var brightCount = 0
        var darkCount = 0
        for (si in g.spriteStart until g.spriteEnd) {
            val at = si * DisplayList.SPRITE_STRIDE
            val rgb =
                Rgb(
                    (flat.sprites[at + 4] * 255).toInt(),
                    (flat.sprites[at + 5] * 255).toInt(),
                    (flat.sprites[at + 6] * 255).toInt(),
                )
            if (rgb == colors.bright) brightCount++
            if (rgb == colors.dark) darkCount++
        }
        assertEquals(2, brightCount, "halo and core for bright star")
        assertEquals(2, darkCount, "halo and core for dark star")
    }

    private fun assertPulseColor(flat: DisplayList, g: Group, bright: Rgb) {
        assertEquals(1, g.spriteEnd - g.spriteStart)
        val at = g.spriteStart * DisplayList.SPRITE_STRIDE
        assertEquals(bright.r / 255f, flat.sprites[at + 4], 1e-5f)
        assertEquals(bright.g / 255f, flat.sprites[at + 5], 1e-5f)
        assertEquals(bright.b / 255f, flat.sprites[at + 6], 1e-5f)
    }

    private fun assertRingRgb(list: DisplayList, index: Int, expected: Rgb) {
        val at = index * DisplayList.RING_STRIDE
        assertEquals(expected.r / 255f, list.rings[at + 5], 1e-5f)
        assertEquals(expected.g / 255f, list.rings[at + 6], 1e-5f)
        assertEquals(expected.b / 255f, list.rings[at + 7], 1e-5f)
    }

    private fun assertRingRgb(list: DisplayList, index: Int, expectedArgb: Int) {
        assertRingRgb(list, index, rgbOf(expectedArgb))
    }

    @Test
    fun `stars glide on relayout flare on packets follow params texture haze and ripple traits`() {
        val lit = light.copy(
            backgroundTop = 0xFF0F1017.toInt(),
            backgroundBottom = 0xFF141824.toInt(),
            haze = 0xFF556688.toInt(),
        )
        val s = scene(
            1L to GeoPoint(0.01, 0.0),
            2L to GeoPoint(0.05, 0.0),
        )
        val star = star(s, 1)
        val beforeY = star.shownY

        // Adding a closer node shifts node 1's target, then steps glide shownY smoothly toward target y.
        s.onEvent(MeshEvent.NodeSeen(3L, null, GeoPoint(0.001, 0.0), true, 0), 0)
        s.update(0)
        assertTrue(abs(star.y - beforeY) > 0.1)
        assertEquals(beforeY, star.shownY, 1e-9)
        s.update(sr.toLong())
        assertTrue(abs(star.y - star.shownY) < abs(star.y - beforeY))

        // Role, battery flicker, texture, mood params, packet flare, encrypted haze and routing MQTT ripple traits.
        s.onEvent(
            MeshEvent.NodeSeen(1L, null, GeoPoint(0.01, 0.0), true, 0, role = "ROUTER", hardware = "HELTEC_V3"),
            sr.toLong(),
        )
        s.onEvent(
            MeshEvent.Health(1L, batteryPct = 8, voltage = 3.4f, uptimeSeconds = 864000L, atMillis = 0),
            sr.toLong(),
        )
        s.onTexture(Texture(440.0, 0.8f, 0.5f, 0.5f, 0.2f, 0.1f, 0.1f, mapOf(Voice.Pad to 0.7f)))
        s.onParams(ParamValues(breathPeriodScale = 0.5, gravity = 0.9, anchorPeriodScale = 0.5))
        s.onEvent(
            MeshEvent.PacketHeard(
                1L,
                PacketKind.Routing,
                5f,
                -70,
                0,
                viaMqtt = true,
                atMillis = 0,
                payloadBytes = 120,
                channel = 2,
            ),
            sr.toLong() + 100,
        )
        s.onEvent(MeshEvent.PacketHeard(2L, PacketKind.Encrypted, 5f, -80, 0, false, 0), sr.toLong() + 100)
        s.update(2L * sr)
        assertTrue(star.flare > 0.1)

        val flat = DisplayList()
        FlatScene().emit(s, lit, 2.0, 800f, 480f, 2f, flat)
        assertTrue(flat.top != lit.backgroundTop, "texture hue and breath shift sky")
        assertTrue(flat.haze != 0, "encrypted traffic draws sky haze")
        var sawDashed = false
        for (ri in 0 until flat.ringCount) {
            if (flat.rings[ri * DisplayList.RING_STRIDE + 9] > 0f) sawDashed = true
        }
        assertTrue(sawDashed, "routing ripple draws a dashed ring")

        val flareNow = star.flare
        repeat(20) { s.update((3L + it) * sr) }
        assertTrue(star.flare < flareNow * 0.1, "star flare decays smoothly over time")
    }
}
