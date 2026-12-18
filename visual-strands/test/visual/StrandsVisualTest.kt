package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class StrandsVisualTest {
    private val sr = 1000
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
    private val origin = GeoPoint(45.0, -93.0)

    /** A point [km] from our node at [bearingDeg] clockwise from north. */
    private fun at(km: Double, bearingDeg: Double): GeoPoint {
        val b = bearingDeg * PI / 180
        return GeoPoint(
            origin.lat + km * cos(b) / 111.32,
            origin.lon + km * sin(b) / (111.32 * cos(origin.lat * PI / 180)),
        )
    }

    /** Our node at the origin and [nodes] nodes in a spiral round it, each farther out than the last. */
    private fun scene(nodes: Int): SceneModel {
        val s = SceneModel(sr, StrandsVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        for (n in 1L..nodes) s.onEvent(MeshEvent.NodeSeen(n, null, at(0.2 * n, n * GOLDEN_DEG), true, 0), 0)
        s.update(0)
        return s
    }

    /** Our node and four nodes, due north, east, south and west, each [km] out. */
    private fun compass(km: Double = 5.0): SceneModel {
        val s = SceneModel(sr, StrandsVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        for ((i, bearing) in listOf(0.0, 90.0, 180.0, 270.0).withIndex()) {
            s.onEvent(MeshEvent.NodeSeen(NORTH + i, null, at(km + i * 0.01, bearing), true, 0), 0)
        }
        s.update(0)
        return s
    }

    private fun strand(s: SceneModel, node: Long) = s.orb(node)!!.visualState(StrandsVisual) as Strand

    /** The top of [node]'s strand in a 1000 by 500 flat frame, hung straight down with the arc at rest. */
    private fun flatTop(s: SceneModel, node: Long): Placed {
        val loom = FlatLoom().apply { begin(1000f, 500f, 1f) }
        val top = Placed()
        loom.hang(strand(s, node), 0.0, 0.0, top, Placed())
        return top
    }

    @Test
    fun `each node draws one strand and one bead in both views`() {
        val s = scene(25)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertEquals(25, flat.lineVertexCount / 2)
        assertEquals(25, flat.spriteCount)
        // Our own node's ring.
        assertEquals(1, flat.ringCount)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.0, spatial)
        assertEquals(25, spatial.lineVertexCount / 2)
        assertEquals(25, spatial.spriteCount)
    }

    @Test
    fun `bearing runs across the flat view with north in the middle and south at the edges`() {
        val s = compass()
        // The arc spans 92% of the width: 460 px either side of the middle of a 1000 px frame.
        assertEquals(500.0, flatTop(s, NORTH).x, 1.0)
        assertEquals(500.0 + 460 / 2, flatTop(s, NORTH + 1).x, 1.0)
        assertEquals(500.0 - 460 / 2, flatTop(s, NORTH + 3).x, 1.0)
        assertEquals(460.0, abs(flatTop(s, NORTH + 2).x - 500), 1.0)
    }

    @Test
    fun `the arc dips toward the edges of the flat view`() {
        val s = compass()
        assertTrue(flatTop(s, NORTH + 1).y > flatTop(s, NORTH).y)
        assertTrue(flatTop(s, NORTH + 2).y > flatTop(s, NORTH + 1).y)
    }

    @Test
    fun `a nearer node hangs a longer strand`() {
        val s = SceneModel(sr, StrandsVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(NEAR, null, at(1.0, 30.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(NEAR + 1, null, at(20.0, 30.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(NEAR + 2, null, null, true, 0), 0)
        s.update(0)
        val reach = (0..2).map { strand(s, NEAR + it).reach }
        assertEquals(1.0, reach[0], 1e-9, "the nearest node hangs the longest strand")
        assertTrue(reach[1] < reach[0] && reach[2] < reach[1], "reach $reach")
        val loom = FlatLoom().apply { begin(1000f, 500f, 1f) }
        val top = Placed()
        val bead = Placed()
        val lengths = (0..2).map {
            loom.hang(strand(s, NEAR + it), 0.0, 0.0, top, bead)
            bead.y - top.y
        }
        assertTrue(lengths[0] > lengths[1] && lengths[1] > lengths[2], "lengths $lengths")
    }

    @Test
    fun `every strand keeps swaying so nothing burns in`() {
        val s = scene(40)
        val view = FlatScene()
        val out = DisplayList()
        view.emit(s, light, 0.0, 1000f, 500f, 1f, out)
        val start = out.lines.copyOf(80 * DisplayList.LINE_STRIDE)
        // A quarter of the longest pendulum later every bead and every top has moved.
        s.update(12L * sr)
        view.emit(s, light, 12.0, 1000f, 500f, 1f, out)
        for (seg in 0 until 40) {
            val b = (2 * seg + 1) * DisplayList.LINE_STRIDE
            val t = 2 * seg * DisplayList.LINE_STRIDE
            val beadMoved = hypot(out.lines[b] - start[b], out.lines[b + 1] - start[b + 1])
            val topMoved = abs(out.lines[t + 1] - start[t + 1])
            assertTrue(beadMoved > 1f, "strand $seg's bead moved $beadMoved px")
            assertTrue(topMoved > 0f, "strand $seg's top moved $topMoved px")
        }
    }

    @Test
    fun `a strand sways a few degrees and never swings wide`() {
        val s = scene(40)
        val limit = Strand.SWING + Strand.BREEZE
        assertTrue(limit < 6 * PI / 180, "up to ${limit * 180 / PI} degrees")
        for (n in 1L..40) {
            val strand = strand(s, n)
            for (t in 0 until 600) assertTrue(abs(strand.swing(t.toDouble())) <= limit)
        }
    }

    @Test
    fun `a strand swings slowly with the longest slower than the shortest`() {
        assertTrue(Strand.SHORTEST_PERIOD >= 8.0)
        val s = SceneModel(sr, StrandsVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        for (n in 1L..20) s.onEvent(MeshEvent.NodeSeen(n, null, at(n.toDouble(), 10.0 * n), true, 0), 0)
        s.update(0)
        // A pendulum three times as long swings root three times as slowly, give or take each strand's own jitter.
        assertTrue(strand(s, 1).period > strand(s, 20).period * 1.4)
    }

    @Test
    fun `a strand carries on swinging when a farther node joins and changes its length`() {
        val s = scene(10)
        s.update(37L * sr)
        val strand = strand(s, 10)
        val seconds = (s.visual as StrandsInstance).seconds
        val before = strand.swing(seconds)
        val period = strand.period
        // A node far beyond the rest re-ranks every other node, so node 10 hangs longer and swings more slowly.
        s.onEvent(MeshEvent.NodeSeen(NEAR, null, at(500.0, 45.0), true, 0), 37L * sr)
        s.update(37L * sr)
        assertTrue(strand.period != period, "the period moved from $period to ${strand.period}")
        assertEquals(before, strand.swing(seconds), 1e-9)
    }

    @Test
    fun `under reduced motion the strands sway at half pace`() {
        val calm = scene(10).apply { reducedMotion = true }
        val usual = scene(10)
        calm.update(10L * sr)
        usual.update(10L * sr)
        assertEquals(ReducedMotion.TURN_SCALE * 10.0, (calm.visual as StrandsInstance).seconds, 1e-9)
        assertEquals(10.0, (usual.visual as StrandsInstance).seconds, 1e-9)
    }

    @Test
    fun `the spatial view hangs each strand at its true bearing above the viewer`() {
        val s = compass()
        val loom = RingLoom()
        val top = Placed()
        val bead = Placed()
        for ((i, bearing) in listOf(0.0, 90.0, 180.0, 270.0).withIndex()) {
            loom.hang(strand(s, NORTH + i), 0.0, 0.0, top, bead)
            // x east and north at -z.
            val seen = (atan2(top.x, -top.z) * 180 / PI + 360) % 360
            assertEquals(bearing, seen, 0.5, "node at $bearing")
            assertTrue(top.y > SpatialLayout.EYE_METERS, "hung from above the eyes")
            assertTrue(bead.y < top.y && bead.y > 0, "the bead hangs below its top")
        }
    }

    @Test
    fun `in space a strand swings across the line of sight`() {
        val s = compass()
        val loom = RingLoom()
        val top = Placed()
        val bead = Placed()
        // Due north the line of sight is -z, so a swing moves the bead east or west.
        loom.hang(strand(s, NORTH), 0.1, 0.0, top, bead)
        assertTrue(bead.x - top.x > 0.01, "moved ${bead.x - top.x} m east")
        assertEquals(top.z, bead.z, 1e-9)
    }

    @Test
    fun `strands draw no lines between nodes so a busy mesh costs one line a node`() {
        val s = scene(400)
        s.onEvent(MeshEvent.Neighbors(1L, listOf(2L, 3L, 4L, 0L), 0), 0)
        s.update(1)
        val out = DisplayList()
        SpatialScene().emit(s, light, 0.0, out)
        assertEquals(400, out.lineVertexCount / 2)
        assertEquals(400, out.spriteCount)
    }

    @Test
    fun `a heard node sends a ring out from its bead`() {
        val s = scene(10)
        s.onEvent(MeshEvent.PacketHeard(3L, PacketKind.entries.first(), 5f, -80, 0, false, 0), 0)
        s.update(sr.toLong())
        val out = DisplayList()
        FlatScene().emit(s, light, 1.0, 1000f, 500f, 1f, out)
        assertEquals(2, out.ringCount, "our own node's ring and one from the heard node")
        // The ripples group comes last, so its ring is the last one; it is centred on node 3's bead.
        val ring = DisplayList.RING_STRIDE
        val ringX = out.rings[ring]
        val ringY = out.rings[ring + 1]
        val onBead = (0 until out.spriteCount).any { i ->
            val at = i * DisplayList.SPRITE_STRIDE
            abs(out.sprites[at] - ringX) < 0.01f && abs(out.sprites[at + 1] - ringY) < 0.01f
        }
        assertTrue(onBead, "the ring at $ringX, $ringY sits on a bead")
    }

    @Test
    fun `strands is listed in the picker`() {
        assertFalse(StrandsVisual.experimental)
    }

    @Test
    fun `each strand bead ring and the anchor wear their nodes own colors`() {
        val bg = 0xFF0F1017.toInt()
        val testLight = light.copy(backgroundTop = bg, anchor = 0xFF67EA94.toInt())
        val flat = DisplayList()
        val g = Group()
        assertAnchorlessAnchorColor(testLight, flat, g)

        val selfNode = 0x0A40C8F0L
        val brightNode = 0x0AE06040L
        val darkNode = 0x000010L
        val s = SceneModel(sr, StrandsVisual)
        s.onEvent(MeshEvent.Self(selfNode, null, origin, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(brightNode, null, at(1.0, 30.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(darkNode, null, at(5.0, 120.0), true, 0), 0)
        s.update(0)
        s.onEvent(MeshEvent.PacketHeard(brightNode, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(sr / 5L)
        FlatScene().emit(s, testLight, 0.2, 640f, 360f, 2f, flat)

        val bgRgb = rgbOf(bg)
        val colors = NodeColors(nodeRgb(selfNode, bgRgb), nodeRgb(brightNode, bgRgb), nodeRgb(darkNode, bgRgb))

        for (gi in 0 until flat.groupCount) {
            flat.group(gi, g)
            when (g.pass) {
                ScenePasses.EDGES -> assertStrandColors(flat, g, colors)

                ScenePasses.CORES -> assertBeadColors(flat, g, colors)

                ScenePasses.ANCHOR -> {
                    assertEquals(1, g.ringEnd - g.ringStart)
                    val at = g.ringStart * DisplayList.RING_STRIDE
                    assertEquals(colors.self.r / 255f, flat.rings[at + 5], 1e-5f)
                    assertEquals(colors.self.g / 255f, flat.rings[at + 6], 1e-5f)
                    assertEquals(colors.self.b / 255f, flat.rings[at + 7], 1e-5f)
                }

                ScenePasses.RIPPLES -> assertRippleColor(flat, g, colors.bright)
            }
        }
    }

    private class NodeColors(val self: Rgb, val bright: Rgb, val dark: Rgb)

    private fun assertAnchorlessAnchorColor(testLight: SceneLight, flat: DisplayList, g: Group) {
        val anchorless = SceneModel(sr, StrandsVisual)
        anchorless.onEvent(MeshEvent.NodeSeen(1L, null, at(1.0, 0.0), true, 0), 0)
        anchorless.update(0)
        FlatScene().emit(anchorless, testLight, 0.0, 640f, 360f, 2f, flat)
        var checked = 0
        for (gi in 0 until flat.groupCount) {
            flat.group(gi, g)
            if (g.pass == ScenePasses.ANCHOR && g.ringEnd > g.ringStart) {
                val at = g.ringStart * DisplayList.RING_STRIDE
                assertEquals(DisplayList.red(testLight.anchor), flat.rings[at + 5], 1e-5f)
                assertEquals(DisplayList.green(testLight.anchor), flat.rings[at + 6], 1e-5f)
                assertEquals(DisplayList.blue(testLight.anchor), flat.rings[at + 7], 1e-5f)
                checked++
            }
        }
        assertTrue(checked > 0, "an anchorless node draws an anchor ring")
    }

    private fun assertStrandColors(flat: DisplayList, g: Group, colors: NodeColors) {
        assertEquals(2, g.segmentEnd - g.segmentStart)
        val strandRgbs = (g.segmentStart until g.segmentEnd).map { seg ->
            val at = 2 * seg * DisplayList.LINE_STRIDE
            Rgb(
                (flat.lines[at + 3] * 255).toInt(),
                (flat.lines[at + 4] * 255).toInt(),
                (flat.lines[at + 5] * 255).toInt(),
            )
        }.toSet()
        assertEquals(setOf(colors.bright, colors.dark), strandRgbs)
    }

    private fun assertBeadColors(flat: DisplayList, g: Group, colors: NodeColors) {
        assertEquals(2, g.spriteEnd - g.spriteStart)
        val beadRgbs = (g.spriteStart until g.spriteEnd).map { si ->
            val at = si * DisplayList.SPRITE_STRIDE
            Rgb(
                (flat.sprites[at + 4] * 255).toInt(),
                (flat.sprites[at + 5] * 255).toInt(),
                (flat.sprites[at + 6] * 255).toInt(),
            )
        }.toSet()
        assertEquals(setOf(colors.bright, colors.dark), beadRgbs)
    }

    private fun assertRippleColor(flat: DisplayList, g: Group, bright: Rgb) {
        assertTrue(g.ringEnd > g.ringStart)
        for (ri in g.ringStart until g.ringEnd) {
            val at = ri * DisplayList.RING_STRIDE
            assertEquals(bright.r / 255f, flat.rings[at + 5], 1e-5f)
            assertEquals(bright.g / 255f, flat.rings[at + 6], 1e-5f)
            assertEquals(bright.b / 255f, flat.rings[at + 7], 1e-5f)
        }
    }

    /** Milliseconds a frame for [count] strands on [view] ("flat" or "spatial"), after warming up. */
    private fun msPerFrame(count: Int, view: String): Double {
        val s = scene(count)
        val flat = FlatScene()
        val spatial = SpatialScene()
        val out = DisplayList()
        val frame = {
            if (view == "flat") flat.emit(s, light, 0.0, 1920f, 1080f, 2f, out) else spatial.emit(s, light, 0.0, out)
        }
        repeat(20) { frame() }
        return (1..3).minOf {
            val start = TimeSource.Monotonic.markNow()
            repeat(10) { frame() }
            start.elapsedNow().inWholeMicroseconds / 10.0 / 1000
        }
    }

    @Test
    fun `two thousand nodes fill a frame without walking every pair`() {
        for (view in listOf("flat", "spatial")) {
            val perFrame = msPerFrame(2000, view)
            // Under 1 ms on a desktop JVM and several ms under CI's coverage agent. Wasm, iOS simulator, and busy
            // shared CI runners can exceed 50 ms, so fall back to comparing against a quarter of the nodes instead:
            // walking every pair makes 4x the nodes cost 16x as much, while linear work costs about 4x.
            if (perFrame >= 50.0) {
                val quarter = msPerFrame(500, view)
                assertTrue(perFrame < quarter * 8, "$view: $perFrame ms a frame for 2000 nodes, $quarter ms for 500")
            }
        }
    }

    private companion object {
        const val GOLDEN_DEG = 137.50776
        const val NORTH = 100L
        const val NEAR = 200L
    }

    @Test
    fun `strands glide on relayout take smooth damped packet kicks and reverse breeze via mood without jumps`() {
        val lit = light.copy(
            backgroundTop = 0xFF0F1017.toInt(),
            backgroundBottom = 0xFF141824.toInt(),
            haze = 0xFF556688.toInt(),
        )
        val s = scene(5)
        val inst = s.visual as StrandsInstance
        val strand = strand(s, 5)
        val beforeReach = strand.shownReach

        // Re-ranking shrinks/grows target reach smoothly instead of snapping.
        s.onEvent(MeshEvent.NodeSeen(99L, null, at(500.0, 45.0), true, 0), 0)
        s.update(0)
        assertTrue(strand.reach != beforeReach)
        assertEquals(beforeReach, strand.shownReach, 1e-9)
        s.update(sr.toLong())
        assertTrue(abs(strand.reach - strand.shownReach) < abs(strand.reach - beforeReach))

        // Packet triggers velocity kick with zero instant position jump and stays bounded under 6 degrees.
        val swingBeforeKick = liveSwing(strand, inst)
        s.onEvent(
            MeshEvent.PacketHeard(
                5L,
                PacketKind.Routing,
                5f,
                -75,
                0,
                viaMqtt = true,
                atMillis = 0,
                payloadBytes = 150,
                channel = 2,
            ),
            sr.toLong() + 10,
        )
        s.onEvent(MeshEvent.PacketHeard(1L, PacketKind.Encrypted, 5f, -80, 0, false, 0), sr.toLong() + 10)
        s.update(sr.toLong() + 100)
        val swingAfterKick = liveSwing(strand, inst)
        assertTrue(abs(swingAfterKick - swingBeforeKick) < 0.015)

        val flatNow = DisplayList()
        FlatScene().emit(s, lit, 1.1, 800f, 480f, 2f, flatNow)
        assertTrue(flatNow.haze != 0)
        var sawDashed = false
        for (ri in 0 until flatNow.ringCount) {
            if (flatNow.rings[ri * DisplayList.RING_STRIDE + 9] > 0f) sawDashed = true
        }
        assertTrue(sawDashed, "routing ripple draws a dashed ring")

        // Reverse direction and speed up breeze, plus texture and pad breath.
        s.onTexture(Texture(440.0, 0.85f, 0.5f, 0.5f, 0.2f, 0.1f, 0.1f, mapOf(Voice.Pad to 0.8f)))
        s.onParams(ParamValues(rotationDirection = -1, driftPeriodScale = 0.5, wobbleDegrees = 6.0, gravity = 0.9))
        for (sec in 2L..45L) s.update(sec * sr)
        assertTrue(inst.atmosphere.direction < -0.5)
        val totalSwing = liveSwing(strand, inst)
        assertTrue(abs(totalSwing) < 6 * PI / 180, "bounded swing $totalSwing")

        val flat = DisplayList()
        FlatScene().emit(s, lit, 45.0, 800f, 480f, 2f, flat)
        assertTrue(flat.top != lit.backgroundTop)
    }

    private fun liveSwing(strand: Strand, inst: StrandsInstance) =
        strand.swing(inst.seconds, inst.breezePhase, inst.atmosphere.gravity, inst.atmosphere.wobble)
}
