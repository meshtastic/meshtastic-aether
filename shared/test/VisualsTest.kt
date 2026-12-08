package org.meshtastic.aether

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.visual.ConstellationVisual
import org.meshtastic.aether.visual.ContourVisual
import org.meshtastic.aether.visual.DisplayList
import org.meshtastic.aether.visual.FireplaceVisual
import org.meshtastic.aether.visual.FlatScene
import org.meshtastic.aether.visual.Group
import org.meshtastic.aether.visual.HolidayVisual
import org.meshtastic.aether.visual.SceneModel
import org.meshtastic.aether.visual.ScenePasses
import org.meshtastic.aether.visual.SpatialFrame
import org.meshtastic.aether.visual.SpatialScene
import org.meshtastic.aether.visual.StrandsVisual
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VisualsTest {
    @Test
    fun `every visual has a distinct lowercase id and the default is registered`() {
        val ids = Visuals.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        for (id in ids) assertEquals(id.lowercase(), id)
        assertSame(Visuals.default, Visuals.all.first { it.id == Visuals.default.id })
    }

    @Test
    fun `a session starts on the flag then the pinned id then the one matching the genre`() {
        val ambient = Visuals.byId("ambient")
        assertSame(ambient, Visuals.starting(ambient, "nothing", Genres.default))
        assertSame(ambient, Visuals.starting(null, "ambient", Genres.default))
        assertSame(Visuals.default, Visuals.starting(null, "a visual this build has not got", Genres.default))
        assertSame(Visuals.matching(Genres.default), Visuals.starting(null, null, Genres.default))
    }

    @Test
    fun `match genre follows the genre's suggestion and falls back to the default`() {
        for (g in Genres.all) assertSame(Visuals.byId(g.suggestedVisual ?: "") ?: Visuals.default, Visuals.matching(g))
        assertSame(Visuals.default, Visuals.matching(Suggesting("a visual this build has not got")))
        assertSame(Visuals.default, Visuals.matching(Suggesting(null)))
        assertSame(Visuals.default, Visuals.matching(Suggesting(Visuals.default.id.uppercase())))
    }

    @Test
    fun `every genre's suggestion names a registered visual`() {
        for (g in Genres.all) g.suggestedVisual?.let { assertNotNull(Visuals.byId(it), "${g.id} suggests $it") }
    }

    private class Suggesting(override val suggestedVisual: String?) : MusicGenre by Genres.default

    @Test
    fun `ids are looked up without regard to case or spaces`() {
        assertSame(Visuals.default, Visuals.byId("  AMBIENT "))
        assertNull(Visuals.byId("lava"))
    }

    @Test
    fun `the picker offers every finished visual and keeps each as a pin`() {
        assertEquals(
            listOf(
                "ambient",
                "constellation",
                "contour",
                "strands",
                "holiday",
                "fireplace"
            ),
            Visuals.listed.map {
                it.id
            }
        )
        assertSame(ConstellationVisual, Visuals.pinned("constellation"))
        assertSame(ContourVisual, Visuals.pinned("contour"))
        assertSame(StrandsVisual, Visuals.pinned("strands"))
        assertSame(HolidayVisual, Visuals.pinned("holiday"))
        assertSame(FireplaceVisual, Visuals.pinned("fireplace"))
    }

    @Test
    fun `a draft visual is reached by its id but never listed or kept as a pin`() {
        val drafts = Visuals.all.filter { it.experimental }
        for (d in drafts) {
            assertSame(d, Visuals.byId(d.id))
            assertTrue(d !in Visuals.listed)
            assertNull(Visuals.pinned(d.id))
        }
        assertTrue(Visuals.default in Visuals.listed)
    }

    @Test
    fun `every registered visual draws on both sides of a handover with the default`() {
        val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
        for (other in Visuals.all - Visuals.default) {
            for ((from, to) in listOf(Visuals.default to other, other to Visuals.default)) {
                val s = SceneModel(1000, from)
                for (n in 1L..40) {
                    s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, n * 0.0005), true, 0), 0)
                }
                s.update(0)
                s.switchTo(to, seconds = 4.0)
                s.update(2000)
                val flat = DisplayList()
                FlatScene().emit(s, light, 2.0, 400f, 300f, 1f, flat)
                val spatial = DisplayList()
                SpatialScene().emit(s, light, 2.0, spatial)
                assertTrue(flat.spriteCount > 0 && spatial.spriteCount > 0, "${from.id} to ${to.id}")
            }
        }
    }

    @Test
    fun `every registered visual draws the anchor and distinct nodes in their own colors`() {
        val testLight = SceneLight(
            0xFF0F1017.toInt(),
            0xFF0F1017.toInt(),
            0,
            -1,
            0xFFFFFFFF.toInt(),
            -1,
            dimFloor = 1.0
        )
        val selfNode = 0x0AE050B0L
        val redNode = 0x0AF05060L
        val greenNode = 0x0A40F060L
        val g = Group()
        for (v in Visuals.all) {
            val s = SceneModel(1000, v)
            s.onEvent(MeshEvent.Self(selfNode, null, GeoPoint(45.0, -93.0, 300), 0), 0)
            s.onEvent(MeshEvent.NodeSeen(redNode, null, GeoPoint(45.02, -93.0, 500), true, 0), 0)
            s.onEvent(MeshEvent.NodeSeen(greenNode, null, GeoPoint(45.0, -92.98, 100), true, 0), 0)
            s.update(0)
            s.update(500)
            val flat = DisplayList()
            FlatScene().emit(s, testLight, 0.5, 800f, 600f, 2f, flat)

            var anchorChecked = false
            var sawRed = false
            var sawGreen = false
            for (gi in 0 until flat.groupCount) {
                flat.group(gi, g)
                when (g.pass) {
                    ScenePasses.ANCHOR -> {
                        for (ri in g.ringStart until g.ringEnd) {
                            val at = ri * DisplayList.RING_STRIDE
                            assertEquals(224 / 255f, flat.rings[at + 5], 1e-5f, "${v.id} anchor r")
                            assertEquals(80 / 255f, flat.rings[at + 6], 1e-5f, "${v.id} anchor g")
                            assertEquals(176 / 255f, flat.rings[at + 7], 1e-5f, "${v.id} anchor b")
                            anchorChecked = true
                        }
                        for (si in g.segmentStart until g.segmentEnd) {
                            val at = 2 * si * DisplayList.LINE_STRIDE
                            assertEquals(224 / 255f, flat.lines[at + 3], 1e-5f, "${v.id} anchor line r")
                            assertEquals(80 / 255f, flat.lines[at + 4], 1e-5f, "${v.id} anchor line g")
                            assertEquals(176 / 255f, flat.lines[at + 5], 1e-5f, "${v.id} anchor line b")
                            anchorChecked = true
                        }
                    }
                    ScenePasses.CORES -> {
                        for (si in g.spriteStart until g.spriteEnd) {
                            val at = si * DisplayList.SPRITE_STRIDE
                            val r = flat.sprites[at + 4]
                            val gr = flat.sprites[at + 5]
                            val b = flat.sprites[at + 6]
                            if (r > gr + 0.3f && r > b + 0.2f) sawRed = true
                            if (gr > r + 0.3f && gr > b + 0.2f) sawGreen = true
                        }
                        for (ri in g.ringStart until g.ringEnd) {
                            val at = ri * DisplayList.RING_STRIDE
                            val r = flat.rings[at + 5]
                            val gr = flat.rings[at + 6]
                            val b = flat.rings[at + 7]
                            if (r > gr + 0.3f && r > b + 0.2f) sawRed = true
                            if (gr > r + 0.3f && gr > b + 0.2f) sawGreen = true
                        }
                    }
                }
            }
            assertTrue(anchorChecked, "${v.id} anchor checked")
            assertTrue(sawRed && sawGreen, "${v.id} distinct node colors (red=$sawRed green=$sawGreen)")
        }
    }

    @Test
    fun `every registered visual honors blackout anchorless mqtt scenes unlinked desaturation and zero sway`() {
        val bright = Brightness.light(Brightness.FULLSCREEN)
        val blackout = Brightness.light(Brightness.DEFAULT, blackout = true)
        val flat = DisplayList()
        val spatial = DisplayList()
        val g = Group()

        // Prime a reused DisplayList with Ambient's non-zero sway before checking other visuals clear it.
        val ambientScene = SceneModel(1000, Visuals.default)
        ambientScene.onEvent(MeshEvent.NodeSeen(1L, null, GeoPoint(45.01, -93.0, 400), true, 0), 0)
        ambientScene.update(10_000)

        for (v in Visuals.all) {
            // 1. Anchorless MQTT scene without Self renders primitives in both views.
            val mqtt = SceneModel(1000, v)
            val redNode = 0x0AF05060L
            val greenNode = 0x0A40F060L
            mqtt.onEvent(MeshEvent.NodeSeen(redNode, null, GeoPoint(45.02, -93.0, 500), true, 0), 0)
            mqtt.onEvent(MeshEvent.NodeSeen(greenNode, null, GeoPoint(45.0, -92.98, 100), true, 0), 0)
            mqtt.onEvent(MeshEvent.PacketHeard(redNode, PacketKind.Text, 5f, -80, 0, true, 0), 0)
            mqtt.update(500)

            FlatScene().emit(ambientScene, bright, 10.0, 800f, 600f, 2f, flat)
            FlatScene().emit(mqtt, bright, 0.5, 800f, 600f, 2f, flat)
            SpatialScene().emit(mqtt, bright, 0.5, spatial)
            assertTrue(flat.spriteCount + flat.ringCount > 0, "${v.id} flat draws without Self")
            assertTrue(
                spatial.spriteCount + spatial.ringCount + spatial.lineVertexCount > 0,
                "${v.id} spatial draws without Self"
            )
            if (v !== Visuals.default) assertEquals(0f, flat.sway, "${v.id} clears previous sway")

            // 2. Blackout turns backdrop pure black and zeroes all primitive alphas in both views.
            FlatScene().emit(mqtt, blackout, 0.5, 800f, 600f, 2f, flat)
            SpatialScene().emit(mqtt, blackout, 0.5, spatial)
            for (list in listOf(flat, spatial)) {
                assertEquals(DisplayList.BLACK, list.top, "${v.id} blackout top")
                assertEquals(DisplayList.BLACK, list.bottom, "${v.id} blackout bottom")
                for (i in 0 until list.spriteCount) {
                    assertEquals(
                        0f,
                        list.sprites[i * DisplayList.SPRITE_STRIDE + SpatialFrame.SPRITE_ALPHA],
                        "${v.id} sprite alpha"
                    )
                }
                for (i in 0 until list.lineVertexCount) {
                    assertEquals(
                        0f,
                        list.lines[i * DisplayList.LINE_STRIDE + SpatialFrame.LINE_ALPHA],
                        "${v.id} line alpha"
                    )
                }
                for (i in 0 until list.ringCount) {
                    assertEquals(
                        0f,
                        list.rings[i * DisplayList.RING_STRIDE + SpatialFrame.RING_ALPHA],
                        "${v.id} ring alpha"
                    )
                }
            }

            // 3. Disconnected scene desaturates node colors once eased.
            fun maxCoreChroma(scene: SceneModel): Float {
                val out = DisplayList()
                FlatScene().emit(scene, bright, scene.lastFrame / 1000.0, 800f, 600f, 2f, out)
                var maxChroma = 0f
                for (gi in 0 until out.groupCount) {
                    out.group(gi, g)
                    if (g.pass != ScenePasses.CORES) continue
                    for (si in g.spriteStart until g.spriteEnd) {
                        val at = si * DisplayList.SPRITE_STRIDE + SpatialFrame.SPRITE_RED
                        val r = out.sprites[at]
                        val gr = out.sprites[at + 1]
                        val b = out.sprites[at + 2]
                        maxChroma = maxOf(maxChroma, maxOf(r, gr, b) - minOf(r, gr, b))
                    }
                    for (ri in g.ringStart until g.ringEnd) {
                        val at = ri * DisplayList.RING_STRIDE + SpatialFrame.RING_RED
                        val r = out.rings[at]
                        val gr = out.rings[at + 1]
                        val b = out.rings[at + 2]
                        maxChroma = maxOf(maxChroma, maxOf(r, gr, b) - minOf(r, gr, b))
                    }
                }
                return maxChroma
            }

            val linkedChroma = maxCoreChroma(mqtt)
            mqtt.linked = false
            mqtt.update(60_500)
            val unlinkedChroma = maxCoreChroma(mqtt)
            assertTrue(unlinkedChroma < linkedChroma * 0.5f, "${v.id} unlinked chroma $unlinkedChroma vs $linkedChroma")
        }
    }
}
