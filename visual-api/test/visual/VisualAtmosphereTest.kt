package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisualAtmosphereTest {
    private val light = SceneLight(0xFF0F1017.toInt(), 0xFF141824.toInt(), 0, -1, -1, -1, dimFloor = 1.0)

    private class TrackPoint : DiscPoint()

    private object TestVisual : SceneVisual {
        override val id = "test"
        override val name = "Test"
        override val description = ""
        override fun create(): VisualInstance = object : VisualInstance {
            override fun onTexture(texture: Texture) = Unit
            override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit
            override fun onLayout(scene: SceneModel) = Unit
            override fun step(scene: SceneModel, dtSeconds: Double) = Unit
            override fun flatView() = FlatView { _, _, _, _, _, _, _ -> }
            override fun spatialView() = SpatialView { _, _, _, _ -> }
        }
    }

    @Test
    fun `identity shiftColor returns the input color unchanged and differs from none only at non-identity`() {
        val c = 0xFF44AA88.toInt()
        assertEquals(c, shiftColor(c, 0.0, 1.0, 1.0))
        val shifted = shiftColor(c, 15.0, 0.8, 0.9)
        assertTrue(shifted != c)
    }

    @Test
    fun `disc layout settles new nodes immediately and glides existing nodes on relayout`() {
        val s = SceneModel(1000, TestVisual)
        s.onEvent(MeshEvent.Self(0L, null, GeoPoint(0.0, 0.0), 0), 0)
        s.onEvent(MeshEvent.NodeSeen(1L, null, GeoPoint(0.01, 0.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(2L, null, GeoPoint(0.1, 0.0), true, 0), 0)
        DiscLayout.place(s, TestVisual) { TrackPoint() }
        val p1 = s.orb(1L)!!.visualState(TestVisual) as DiscPoint
        assertEquals(p1.x, p1.shownX, 1e-9)
        assertEquals(p1.y, p1.shownY, 1e-9)
        val beforeY = p1.shownY

        // Adding a closer node pushes node 1 outward in target x/y without snapping shownY.
        s.onEvent(MeshEvent.NodeSeen(3L, null, GeoPoint(0.001, 0.0), true, 0), 0)
        DiscLayout.place(s, TestVisual) { TrackPoint() }
        assertTrue(abs(p1.y - beforeY) > 0.1, "target moved outward: $beforeY -> ${p1.y}")
        assertEquals(beforeY, p1.shownY, 1e-9, "shown position waits to glide instead of snapping")

        val glide = DiscLayout.glideFactor(0.5)
        p1.ease(glide)
        assertTrue(hypot(p1.x - p1.shownX, p1.y - p1.shownY) < abs(p1.y - beforeY))
    }

    @Test
    fun `phase clock changes rate without jumping accumulated seconds`() {
        val clock = PhaseClock()
        clock.advance(5.0)
        val before = clock.seconds
        clock.scale = 0.25
        assertEquals(before, clock.seconds, 1e-9)
        clock.advance(1.0)
        assertEquals(before + 4.0, clock.seconds, 1e-9)
        clock.scale = Double.NaN
        assertEquals(1.0, clock.scale, 1e-9)
    }

    @Test
    fun `atmosphere holds neutral constants without texture or mood inputs and eases smoothly with them`() {
        val s = SceneModel(1000, TestVisual)
        val atmo = VisualAtmosphere()
        val out = DisplayList()
        atmo.emitBackdrop(light, 1f, 1.0, out)
        assertEquals(light.backgroundTop, out.top)
        assertEquals(light.backgroundBottom, out.bottom)
        assertEquals(0.5, atmo.anchorBreath, 1e-9)

        atmo.onTexture(
            Texture(
                rootHz = 329.63,
                brightness = 0.9f,
                reverbSize = 0.5f,
                reverbWet = 0.5f,
                detune = 0.2f,
                shimmer = 0.2f,
                noise = 0.1f,
                layerLevels = mapOf(Voice.Pad to 0.8f),
            ),
        )
        s.onParams(
            ParamValues(
                breathPeriodScale = 0.5,
                driftPeriodScale = 2.0,
                anchorPeriodScale = 0.5,
                gravity = 0.9,
                rotationDirection = -1,
            ),
        )
        repeat(60) { atmo.step(s, 0.5) }
        atmo.emitBackdrop(light, 1f, 1.0, out)
        assertTrue(atmo.breath.scale < 0.7)
        assertTrue(atmo.drift.scale > 1.5)
        assertTrue(atmo.anchorScale < 0.7)
        assertTrue(atmo.gravity > 0.75)
        assertTrue(atmo.direction < -0.5)
        assertTrue(atmo.padLevel > 0.6)
        assertTrue(out.top != light.backgroundTop)
        assertEquals(0f, out.sway)
    }

    @Test
    fun `node style caches facts and advances low battery flicker smoothly`() {
        val style = NodeStyle()
        val router = Orb(1L, null, null)
        router.see(MeshEvent.NodeSeen(1L, null, null, true, 0, role = "ROUTER", hardware = "TBEAM"))
        router.report(MeshEvent.Health(1L, batteryPct = 10, voltage = 3.4f, uptimeSeconds = 7200L, atMillis = 0))
        style.step(router, 0.1)
        assertTrue(style.coreSize > 1.0)
        assertTrue(style.coreAlpha < 1.0)
        assertTrue(style.brightness < 1.0)
        assertTrue(style.flicker < 1.0)
    }
}
