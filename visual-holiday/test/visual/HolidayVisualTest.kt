package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.TAU
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HolidayVisualTest {
    private val sr = 1000
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
    private val blackout =
        SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 0.0, keepBlack = true, gain = 0.0)
    private val origin = GeoPoint(45.0, -93.0)

    private fun at(km: Double, bearingDeg: Double): GeoPoint {
        val b = bearingDeg * PI / 180.0
        return GeoPoint(
            origin.lat + km * cos(b) / 111.32,
            origin.lon + km * sin(b) / (111.32 * cos(origin.lat * PI / 180.0)),
        )
    }

    private fun scene(nodes: Int): SceneModel {
        val s = SceneModel(sr, HolidayVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        for (n in 1L..nodes) {
            s.onEvent(MeshEvent.NodeSeen(n, null, at(0.3 * n, n * GOLDEN_DEG), true, 0), 0)
        }
        s.update(0)
        return s
    }

    private fun ornament(s: SceneModel, node: Long) = s.orb(node)!!.visualState(HolidayVisual) as Ornament

    @Test
    fun `holiday visual is finished and draws tree snow anchor light and ornaments in both views`() {
        assertFalse(HolidayVisual.experimental)
        assertEquals("holiday", HolidayVisual.id)

        val s = scene(24)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 800f, 600f, 2f, flat)
        assertTrue(flat.lineVertexCount > 0, "expected tree boughs in flat view")
        assertTrue(flat.spriteCount >= 24 + SnowField.FLAKE_COUNT, "expected snow and ornaments in flat view")

        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.0, spatial)
        assertTrue(spatial.lineVertexCount > 0, "expected 3D tree boughs in spatial view")
        assertTrue(spatial.spriteCount >= 24, "expected 3D ornaments and snow in spatial view")
    }

    @Test
    fun `nearer nodes sit higher toward the anchor light than farther nodes`() {
        val s = SceneModel(sr, HolidayVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(1L, null, at(0.5, 25.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(2L, null, at(15.0, 25.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(3L, null, null, true, 0), 0)
        s.update(0)

        val nearTier = ornament(s, 1L).tier
        val farTier = ornament(s, 2L).tier
        assertTrue(nearTier < farTier, "expected near tier $nearTier < far tier $farTier")
    }

    // Regression: on MQTT most nodes report no position and all landed as one band along the lowest boughs. Whorl k
    // holds a share proportional to k + 1 (the 10 whorls share 1 + 2 + ... + 10 = 55 parts).
    @Test
    fun `nodes with no position fill whorls in proportion to their capacity`() {
        val s = SceneModel(sr, HolidayVisual)
        for (n in 1L..600L) s.onEvent(MeshEvent.NodeSeen(n, null, null, true, 0), 0)
        s.update(0)
        val perWhorl = IntArray(BoughTable.WHORLS)
        for (n in 1L..600L) perWhorl[BoughTable.whorlOf(ornament(s, n).tier)]++
        val topThree = perWhorl[0] + perWhorl[1] + perWhorl[2]
        assertTrue(topThree in 40..95, "top three whorls hold $topThree of 600, expected about 65 (6/55)")
        val bottom = perWhorl[BoughTable.WHORLS - 1]
        assertTrue(bottom in 80..140, "bottom whorl holds $bottom of 600, expected about 109 (10/55)")
    }

    // Regression: a node joining must not re-swirl the tree: a node's angle is its true bearing, never its rank.
    @Test
    fun `a node joining moves no existing ornament angle`() {
        val s = scene(40)
        val before = (1L..40L).map { ornament(s, it).bearing }
        s.onEvent(MeshEvent.NodeSeen(41L, null, at(0.1, 200.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(42L, null, null, true, 0), 0)
        s.update(0)
        val after = (1L..40L).map { ornament(s, it).bearing }
        for (i in before.indices) assertEquals(before[i], after[i], 1e-9, "node ${i + 1}")
        val expected = 25.0 * PI / 180.0
        s.onEvent(MeshEvent.NodeSeen(43L, null, at(2.0, 25.0), true, 0), 0)
        s.update(0)
        assertEquals(expected, ornament(s, 43L).bearing, 1e-3, "a placed node hangs at its true compass bearing")
    }

    // Regression: ornaments floated outside the tree or inside the trunk instead of on boughs.
    @Test
    fun `ornaments hang inside the silhouette at their height`() {
        val s = scene(400)
        for (n in 401L..700L) s.onEvent(MeshEvent.NodeSeen(n, null, null, true, 0), 0)
        s.update(0)
        val tree = FlatTree()
        tree.begin(1600f, 1000f, 2f)
        val at = Placed()
        for (sway in listOf(0.0, 3.7, 11.0)) {
            tree.turn(0.0, sway)
            for (n in 1L..700L) {
                tree.placeOrnament(ornament(s, n), at)
                val t = (at.y - tree.tipY) / tree.treeH
                val limit = tree.halfW * TreeProfile.widthAt(t) * BoughTable.MAX_TIP_SHARE + 0.5
                assertTrue(
                    abs(at.x - tree.cx) <= limit,
                    "node $n at t=$t is ${abs(at.x - tree.cx)} from the spine, limit $limit",
                )
                assertTrue(t in 0.0..1.05, "node $n at t=$t is off the tree")
            }
        }
    }

    // Regression: 2000 ornaments of full size packed the tree solid; their cores must stay a minority of its area.
    @Test
    fun `two thousand ornament cores cover at most a quarter of the tree`() {
        val s = scene(2000)
        val out = DisplayList()
        FlatScene().emit(s, light, 0.0, 1920f, 1080f, 1f, out)
        val tree = FlatTree()
        tree.begin(1920f, 1080f, 1f)
        val g = Group()
        var covered = 0.0
        for (i in 0 until out.groupCount) {
            out.group(i, g)
            if (g.pass != ScenePasses.CORES) continue
            for (k in g.spriteStart until g.spriteEnd) {
                val r = out.sprites[k * DisplayList.SPRITE_STRIDE + 3].toDouble()
                covered += PI * r * r
            }
        }
        assertTrue(covered <= 0.25 * tree.area, "cores cover ${covered / tree.area} of the tree")
        assertTrue(covered > 0.02 * tree.area, "cores vanished: ${covered / tree.area}")
    }

    // Regression: snow depth must stay a share 0..1 however long it falls,
    // and gather at a rate scaled by the turn scale.
    @Test
    fun `snow gathers within bounds and at half rate under reduced motion`() {
        val normal = scene(12)
        val reduced = scene(12)
        reduced.reducedMotion = true
        for (step in 1..200) normal.update(step * 100L)
        for (step in 1..200) reduced.update(step * 200L)
        val a = (normal.visual as HolidayInstance).snow
        val b = (reduced.visual as HolidayInstance).snow
        for (i in a.bough.indices) assertEquals(a.bough[i], b.bough[i], 1e-5f, "bough $i")
        for (i in a.ground.indices) assertEquals(a.ground[i], b.ground[i], 1e-5f, "ground $i")
        assertTrue(a.bough.average() in 0.2..1.0, "20 s of snow left boughs at ${a.bough.average()}")
        assertTrue(a.bough.all { it in 0f..1f } && a.ground.all { it in 0f..1f })
        for (step in 1..40) normal.update(20_000L + step * 10_000L)
        val late = (normal.visual as HolidayInstance).snow
        assertTrue(late.bough.all { it in 0f..1f } && late.ground.all { it in 0f..1f }, "depth left 0..1 after 400 s")
        assertTrue(late.bough.average() < 0.95, "snow never melts: ${late.bough.average()}")
    }

    // Regression: every packet on a busy mesh stripped the snow; only a loaded bough sheds, scaled by strength.
    @Test
    fun `a packet sheds a loaded bough in proportion to strength and leaves a bare one`() {
        val s = scene(20)
        val instance = s.visual as HolidayInstance
        val own = ornament(s, 5L).bough
        val other = (own + 1) % BoughTable.COUNT
        instance.snow.bough.fill(0.3f)
        instance.snow.bough[own] = 0.9f
        instance.snow.bough[other] = 0.9f
        instance.onPacket(s, 5L, 1f)
        val kept = 0.9f * TreeSnow.SHED_KEEP
        assertEquals(kept, instance.snow.bough[own], 1e-6f, "full strength keeps the keep share")
        assertEquals(0.9f, instance.snow.bough[other], 1e-6f, "another bough is untouched")
        assertTrue(instance.snow.clumpAge.count { it >= 0f } >= 3, "expected clumps to fall")
        instance.snow.bough[own] = 0.3f
        instance.onPacket(s, 5L, 1f)
        assertEquals(0.3f, instance.snow.bough[own], 1e-6f, "a bare bough keeps its snow")
        instance.snow.bough[own] = 0.9f
        instance.onPacket(s, 5L, 0.5f)
        assertEquals(0.9f - 0.9f * 0.7f * 0.5f, instance.snow.bough[own], 1e-6f, "half strength sheds half as much")
    }

    // Regression: snow reached steady state in 30 s and then never changed again.
    @Test
    fun `snow covers the boughs within thirty seconds and keeps building for minutes`() {
        val s = scene(12)
        val snow = (s.visual as HolidayInstance).snow
        for (step in 1..300) s.update(step * 100L)
        val early = snow.bough.average()
        for (step in 1..30) s.update(30_000L + step * 10_000L)
        val late = snow.bough.average()
        assertTrue(early > 0.4, "30 s of snow left boughs at $early")
        assertTrue(late > early + 0.1, "snow stopped building: $early at 30 s, $late at 330 s")
    }

    // Regression: with no melt and no shed the snow only ever grew, so the tree looked frozen and ended up uniform.
    @Test
    fun `a loaded bough lets go of some snow on its own within ten minutes`() {
        val s = scene(5)
        val snow = (s.visual as HolidayInstance).snow
        var previous = snow.bough.copyOf()
        var dropped = false
        for (step in 1..600) {
            s.update(step * 1000L)
            for (i in previous.indices) if (snow.bough[i] < previous[i] - 0.05f) dropped = true
            snow.bough.copyInto(previous)
        }
        assertTrue(dropped, "no bough let go of snow in 600 s")
        assertTrue(snow.bough.all { it in 0f..1f })
    }

    // Regression: two thousand nodes stacked on a few hundred exact spots and hid each other.
    @Test
    fun `two thousand ornaments hang at well over fifteen hundred distinct places`() {
        val s = scene(2000)
        val tree = FlatTree()
        tree.begin(1600f, 1000f, 2f)
        tree.turn(0.0, 0.0)
        val at = Placed()
        val seen = HashSet<Long>()
        for (n in 1L..2000L) {
            tree.placeOrnament(ornament(s, n), at)
            seen += round(at.x).toLong() * 100_000L + round(at.y).toLong()
        }
        assertTrue(seen.size >= 1500, "only ${seen.size} distinct places for 2000 ornaments")
    }

    // Regression: a join flipped hangs at count thresholds and hopped ornaments between whorls.
    @Test
    fun `a node joining moves no other ornament once the tree has eased`() {
        val tree = FlatTree()
        tree.begin(1600f, 1000f, 2f)
        tree.turn(0.0, 0.0)
        val s = scene(89)
        for (step in 1..100) s.update(step * 100L)
        val at = Placed()
        val before = (1L..89L).map {
            tree.placeOrnament(ornament(s, it), at)
            at.x to at.y
        }
        s.onEvent(MeshEvent.NodeSeen(90L, null, at(0.05, 100.0), true, 0), 0)
        s.update(10_100)
        for (step in 1..200) s.update(10_100 + step * 100L)
        val moved = (1L..89L).count { n ->
            tree.placeOrnament(ornament(s, n), at)
            abs(at.x - before[(n - 1).toInt()].first) > 1.0 || abs(at.y - before[(n - 1).toInt()].second) > 1.0
        }
        assertEquals(0, moved, "$moved of 89 ornaments moved when one node joined")
    }

    // Regression: ties at the cut let more than 300 pass and collection order could skip the brightest ornament.
    @Test
    fun `halos go to exactly the three hundred brightest even with ties at the cut`() {
        val glow = FloatArray(301) { 0.99f }
        glow[200] = 1f
        val gate = HaloGate()
        gate.begin(glow, glow.size)
        val granted = BooleanArray(glow.size)
        for (i in glow.indices.reversed()) granted[i] = gate.admits(glow[i])
        assertEquals(HaloGate.BUDGET, granted.count { it })
        assertTrue(granted[200], "the brightest ornament lost its halo")
        val spread = FloatArray(1000) { (it * 7 % 1000) / 1000f }
        gate.begin(spread, spread.size)
        val top = spread.indices.filter { gate.admits(spread[it]) }
        assertEquals(HaloGate.BUDGET, top.size)
        assertTrue(top.all { spread[it] >= 0.7f }, "a halo went below the 300th brightest")
    }

    // Regression: the spatial tree had no check that ornaments hang inside its boughs.
    @Test
    fun `spatial ornaments hang inside the bough envelope at every turn`() {
        val s = scene(300)
        for (n in 301L..500L) s.onEvent(MeshEvent.NodeSeen(n, null, null, true, 0), 0)
        s.update(0)
        val tree = SpatialTree()
        val at = Placed()
        for (spin in listOf(0.0, 1.9, 4.4)) {
            tree.turn(spin, 0.0)
            for (n in 1L..500L) {
                tree.placeOrnament(ornament(s, n), at)
                val t = (SpatialTree.TIP_Y_M - at.y) / SpatialTree.TREE_H_M
                val r = hypot(at.x, at.z - SpatialTree.CENTER_Z_M)
                val limit = SpatialTree.MAX_RADIUS_M * TreeProfile.widthAt(t) * BoughTable.MAX_TIP_SHARE + 1e-3
                assertTrue(r <= limit, "node $n at t=$t is $r m from the trunk, limit $limit")
                assertTrue(at.y >= 0.0 && t in 0.0..1.05, "node $n is off the tree at t=$t")
            }
        }
    }

    // Regression: the top light floated above the tree instead of sitting on the leader tip.
    @Test
    fun `the anchor sits on the leader tip in both views`() {
        val flat = FlatTree()
        flat.begin(1600f, 1000f, 2f)
        flat.turn(0.0, 0.0)
        val at = Placed()
        flat.placeAnchor(at)
        assertEquals(flat.tipY.toDouble(), at.y, 1e-3)
        assertEquals(flat.cx.toDouble(), at.x, 1e-3)
        val spatial = SpatialTree()
        spatial.turn(1.3, 0.0)
        spatial.placeAnchor(at)
        assertEquals(SpatialTree.TIP_Y_M, at.y, 1e-6)
        assertEquals(SpatialTree.CENTER_Z_M, at.z, 1e-6)
    }

    @Test
    fun `packet heard creates a ripple and sparks the ornament`() {
        val s = scene(10)
        s.onEvent(MeshEvent.PacketHeard(3L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(100)
        assertTrue(ornament(s, 3L).flare > 0.0)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.1, 800f, 600f, 2f, flat)
        assertTrue(flat.ringCount >= 1, "expected the packet ripple")
    }

    @Test
    fun `reduced motion slows snowfall and holds ripples in place`() {
        val normal = scene(8)
        normal.onEvent(MeshEvent.PacketHeard(1L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        normal.update(200)
        val earlyNormal = normal.spread(normal.ripples.first())
        normal.update(2000)
        val lateNormal = normal.spread(normal.ripples.first())

        val reduced = scene(8)
        reduced.reducedMotion = true
        reduced.onEvent(MeshEvent.PacketHeard(1L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        reduced.update(200)
        val earlyReduced = reduced.spread(reduced.ripples.first())
        reduced.update(2000)
        val lateReduced = reduced.spread(reduced.ripples.first())

        assertTrue(lateNormal > earlyNormal, "normal ripple should grow: $earlyNormal -> $lateNormal")
        assertEquals(earlyReduced, lateReduced, 1e-9, "reduced motion ripple should stay in place")

        // Reduced motion halves snowfall displacement over the same elapsed time.
        val nOut = DisplayList()
        val rOut = DisplayList()
        FlatScene().emit(normal, light, 2.0, 800f, 600f, 2f, nOut)
        FlatScene().emit(reduced, light, 2.0, 800f, 600f, 2f, rOut)
        assertTrue(nOut.sprites[1] != rOut.sprites[1], "reduced motion should slow snowfall")
    }

    @Test
    fun `blackout turns backdrop black and zeroes all alphas`() {
        val s = scene(12)
        val flat = DisplayList()
        FlatScene().emit(s, blackout, 0.0, 800f, 600f, 2f, flat)
        assertEquals(DisplayList.BLACK, flat.top)
        assertEquals(DisplayList.BLACK, flat.bottom)
        for (i in 0 until flat.spriteCount) {
            assertEquals(0f, flat.sprites[i * DisplayList.SPRITE_STRIDE + 7])
        }
        for (i in 0 until flat.lineVertexCount) {
            assertEquals(0f, flat.lines[i * DisplayList.LINE_STRIDE + 6])
        }
        for (i in 0 until flat.ringCount) {
            assertEquals(0f, flat.rings[i * DisplayList.RING_STRIDE + 8])
        }
    }

    @Test
    fun `all spatial primitives stay on or above the floor and within reach`() {
        val s = scene(60)
        s.onEvent(MeshEvent.PacketHeard(5L, PacketKind.Text, 5f, -80, 1, false, 0), 0)
        s.onEvent(MeshEvent.Neighbors(1L, listOf(2L, 3L, 10L), 0), 0)
        for (step in 1..300) s.update(step * 100L)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.5, spatial)
        for (i in 0 until spatial.spriteCount) {
            val at = i * DisplayList.SPRITE_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.sprites[at], spatial.sprites[at + 1], spatial.sprites[at + 2]),
                "sprite $i out of reach",
            )
        }
        for (i in 0 until spatial.lineVertexCount) {
            val at = i * DisplayList.LINE_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.lines[at], spatial.lines[at + 1], spatial.lines[at + 2]),
                "line vertex $i out of reach",
            )
        }
        for (i in 0 until spatial.ringCount) {
            val at = i * DisplayList.RING_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.rings[at], spatial.rings[at + 1], spatial.rings[at + 2]),
                "ring $i out of reach",
            )
        }
    }

    // Regression: a frame that walked every pair of nodes would emit millions of primitives at 2000 nodes.
    @Test
    fun `two thousand nodes emit a bounded number of primitives`() {
        val s = scene(2000)
        for (step in 1..300) s.update(step * 100L)
        val out = DisplayList()
        FlatScene().emit(s, light, 0.5, 1920f, 1080f, 2f, out)
        assertTrue(out.spriteCount in 2000..SPRITE_BOUND, "flat sprites ${out.spriteCount}")
        assertTrue(out.lineVertexCount / 2 in 1..SEGMENT_BOUND, "flat segments ${out.lineVertexCount / 2}")
        SpatialScene().emit(s, light, 0.5, out)
        assertTrue(out.spriteCount in 2000..SPRITE_BOUND, "spatial sprites ${out.spriteCount}")
        assertTrue(out.lineVertexCount / 2 in 1..SEGMENT_BOUND, "spatial segments ${out.lineVertexCount / 2}")
    }

    private fun spritesOf(out: DisplayList, pass: Int): List<FloatArray> {
        val g = Group()
        val found = ArrayList<FloatArray>()
        for (i in 0 until out.groupCount) {
            out.group(i, g)
            if (g.pass != pass) continue
            for (k in g.spriteStart until g.spriteEnd) {
                val at = k * DisplayList.SPRITE_STRIDE
                found += out.sprites.copyOfRange(at, at + DisplayList.SPRITE_STRIDE)
            }
        }
        return found
    }

    private fun emitFlat(s: SceneModel): DisplayList {
        val out = DisplayList()
        FlatScene().emit(s, light, 0.1, 1280f, 720f, 1f, out)
        return out
    }

    // Regression: the cap of 1 made a five node mesh five 3 px dots; a sparse mesh's baubles must be larger.
    @Test
    fun `a sparse mesh's ornaments are larger than a dense mesh's but never past the cap`() {
        val area = 118_000f
        val r0 = 3f
        val sparse = ornamentScale(5, area, r0)
        assertTrue(sparse > 1f, "sparse scale $sparse should grow past the base radius")
        assertTrue(sparse <= MAX_GROWTH, "sparse scale $sparse passed the cap $MAX_GROWTH")
        assertTrue(sparse > ornamentScale(400, area, r0), "sparse ornaments should out-size dense ones")
        assertTrue(ornamentScale(2000, area, r0) < 1f, "a crowd must still shrink below the base radius")
    }

    // Regression: a heard ornament looked like an idle one; it must flare with a white-ish pip and a brighter pool.
    @Test
    fun `a heard ornament's pool is brighter and larger than an idle one's and adds a pip`() {
        val idle = scene(5)
        val heard = scene(5)
        for (step in 1..300) {
            idle.update(step * 100L)
            heard.update(step * 100L)
        }
        heard.onEvent(MeshEvent.PacketHeard(3L, PacketKind.Text, 5f, -80, 0, false, 30_000), 30_000)
        heard.update(30_100)
        idle.update(30_100)
        val quiet = emitFlat(idle)
        val loud = emitFlat(heard)

        val quietPools = spritesOf(quiet, ScenePasses.HALOS)
        val loudPools = spritesOf(loud, ScenePasses.HALOS)
        assertEquals(quietPools.size, loudPools.size)
        // Each ornament emits its pool then its halo, so even entries are pools and both scenes share the order.
        val poolIdx = quietPools.indices.filter { it % 2 == 0 }
        val brighter = poolIdx.maxBy { loudPools[it][7] - quietPools[it][7] }
        assertTrue(
            loudPools[brighter][7] - quietPools[brighter][7] > 0.08f,
            "heard pool alpha ${loudPools[brighter][7]} should clearly outshine idle ${quietPools[brighter][7]}",
        )
        assertTrue(loudPools[brighter][3] > quietPools[brighter][3], "heard pool should swell")

        val minCore = spritesOf(quiet, ScenePasses.CORES).minOf { it[3] }
        assertTrue(poolIdx.all { quietPools[it][3] >= 6f * minCore }, "pool radius should be at least six cores")
        assertTrue(
            spritesOf(loud, ScenePasses.CORES).size > spritesOf(quiet, ScenePasses.CORES).size,
            "a heard ornament should add a white-ish pip",
        )
    }

    // Regression: on a sparse mesh quiet ornaments drew as dim specks, so large baubles never showed.
    @Test
    fun `an idle ornament on a sparse mesh is drawn larger and brighter than on a dense mesh`() {
        val sparse = scene(5)
        val dense = scene(400)
        for (step in 1..300) {
            sparse.update(step * 100L)
            dense.update(step * 100L)
        }
        val small = spritesOf(emitFlat(sparse), ScenePasses.CORES)
        val crowd = spritesOf(emitFlat(dense), ScenePasses.CORES)
        val smallest = small.minOf { it[3] }
        val widest = crowd.map { it[3] }.average().toFloat()
        assertTrue(smallest > 1.4f * widest, "sparse smallest core $smallest against dense mean $widest")
        val dimmest = small.minOf { it[7] }
        assertTrue(dimmest > 0.5f, "an idle ornament on a sparse mesh is a speck: $dimmest")
    }

    // Regression: an ornament on the far side drew as bright as one in front, so the tree read as flat.
    @Test
    fun `an ornament behind the tree is dimmer than one in front`() {
        val tree = FlatTree()
        tree.begin(1280f, 720f, 1f)
        tree.turn(0.0, 0.0)
        val front = tree.fadeAt(0.0)
        val side = tree.fadeAt(PI / 2)
        val back = tree.fadeAt(PI)
        assertTrue(front > side && side > back, "fade should fall front $front side $side back $back")
        assertEquals(1f, front, 1e-6f)
        assertEquals(1f, SpatialTree().fadeAt(PI), "spatial ornaments add onto the field and do not depth fade")
    }

    // Regression: the flat tree stood still; its ornaments must drift round as the clock runs.
    @Test
    fun `the flat tree turns so an ornament moves across it over time`() {
        val s = scene(1)
        s.update(100)
        val before = spritesOf(emitFlat(s), ScenePasses.CORES).first()[0]
        for (step in 2..200) s.update(step * 100L)
        val after = spritesOf(emitFlat(s), ScenePasses.CORES).first()[0]
        assertTrue(abs(after - before) > 4f, "ornament x stayed at $before after 20 s, now $after")
    }

    // Regression: reduced motion must slow the turn, as it does snow and ripples.
    @Test
    fun `reduced motion turns the tree at half pace`() {
        val normal = scene(3)
        val reduced = scene(3)
        reduced.reducedMotion = true
        for (step in 1..200) {
            normal.update(step * 100L)
            reduced.update(step * 100L)
        }
        val a = (normal.visual as HolidayInstance).spinAngle
        val b = (reduced.visual as HolidayInstance).spinAngle
        val turned = { x: Double -> minOf(x, TAU - x) }
        assertTrue(turned(a) > 0.1, "normal tree barely turned: $a")
        assertEquals(0.5, turned(b) / turned(a), 0.05, "reduced turn $b against normal $a")
    }

    private companion object {
        const val GOLDEN_DEG = 137.508
        const val SPRITE_BOUND = 3400
        const val SEGMENT_BOUND = 1900
    }
}
