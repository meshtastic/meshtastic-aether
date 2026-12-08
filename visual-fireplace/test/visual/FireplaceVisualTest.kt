package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class FireplaceVisualTest {
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
    private val self = 0x0AE050B0L
    private val east = 0x0AF05060L
    private val north = 0x0A40F060L

    private fun scene(nodes: Int): SceneModel {
        val s = SceneModel(1000, FireplaceVisual)
        for (n in 1L..nodes) s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, 0.0), true, 0), 0)
        s.update(0)
        return s
    }

    /** Our node with one node due east of it and one due north. */
    private fun compass(): SceneModel {
        val s = SceneModel(1000, FireplaceVisual)
        s.onEvent(MeshEvent.Self(self, null, GeoPoint(45.0, -93.0), 0), 0)
        s.onEvent(MeshEvent.NodeSeen(east, null, GeoPoint(45.0, -92.9), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(north, null, GeoPoint(45.1, -93.0), true, 0), 0)
        s.update(0)
        s.update(30_000)
        return s
    }

    private fun group(list: DisplayList, pass: Int): Group {
        val g = Group()
        for (i in 0 until list.groupCount) {
            list.group(i, g)
            if (g.pass == pass) return g
        }
        error("no group for pass $pass")
    }

    /** Our node and [node] alone, so the bed's one coal is [node]'s whatever its tint. */
    private fun alone(node: Long, at: GeoPoint): SceneModel {
        val s = SceneModel(1000, FireplaceVisual)
        s.onEvent(MeshEvent.Self(self, null, GeoPoint(45.0, -93.0), 0), 0)
        s.onEvent(MeshEvent.NodeSeen(node, null, at, true, 0), 0)
        s.update(0)
        s.update(30_000)
        return s
    }

    /** Where the only coal of [list] lies: its ember, the first of its two sprites. */
    private fun coal(list: DisplayList): FloatArray {
        val g = group(list, ScenePasses.CORES)
        assertEquals(2, g.spriteEnd - g.spriteStart)
        val at = g.spriteStart * DisplayList.SPRITE_STRIDE
        return floatArrayOf(list.sprites[at], list.sprites[at + 1], list.sprites[at + 2])
    }

    // Regression: a node dropped from the bed, or the heart's coal missing for our own node.
    @Test
    fun `every node but our own is one ember in both views`() {
        val s = compass()
        val flat = DisplayList()
        FlatScene().emit(s, light, 30.0, 640f, 360f, 2f, flat)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 30.0, spatial)
        for (list in listOf(flat, spatial)) {
            // Each node's coal is an ember and its core, ringed in its own color.
            val g = group(list, ScenePasses.CORES)
            assertEquals(4, g.spriteEnd - g.spriteStart)
            assertEquals(2, g.ringEnd - g.ringStart)
            assertEquals(1, group(list, ScenePasses.ANCHOR).spriteEnd - group(list, ScenePasses.ANCHOR).spriteStart)
        }
    }

    // Regression: a flipped axis puts embers on the wrong side of the heart. The design: east to the right, north at
    // the back of the bed, which is higher in the frame and farther from a viewer who faces north.
    @Test
    fun `embers lie at their bearing round the heart`() {
        val east = alone(east, GeoPoint(45.0, -92.9))
        val north = alone(north, GeoPoint(45.1, -93.0))
        fun flat(s: SceneModel) = coal(DisplayList().also { FlatScene().emit(s, light, 30.0, 640f, 360f, 2f, it) })
        fun spatial(s: SceneModel) = coal(DisplayList().also { SpatialScene().emit(s, light, 30.0, it) })
        val heart = 320f
        assertTrue(flat(east)[0] > heart, "east ember at x ${flat(east)[0]}")
        assertTrue(flat(north)[1] < flat(east)[1], "north ember is not behind")
        assertTrue(spatial(east)[0] > 0f)
        assertTrue(spatial(north)[2] < spatial(east)[2], "north ember is not farther away")
    }

    private fun sparkHeight(s: SceneModel, frame: Long): Float {
        s.update(frame)
        val flat = DisplayList()
        FlatScene().emit(s, light, frame / 1000.0, 640f, 360f, 2f, flat)
        val g = group(flat, ScenePasses.RIPPLES)
        assertEquals(1, g.spriteEnd - g.spriteStart)
        return flat.sprites[g.spriteStart * DisplayList.SPRITE_STRIDE + 1]
    }

    // Regression: a spark that stays in the bed or falls. Flat y grows downward, so a rising spark's y shrinks.
    @Test
    fun `a packet sends a spark up from its ember`() {
        val s = compass()
        s.onEvent(MeshEvent.PacketHeard(east, PacketKind.Text, 5f, -80, 0, false, 30_000), 30_000)
        val early = sparkHeight(s, 30_300)
        val late = sparkHeight(s, 31_500)
        assertTrue(late < early, "spark at $late after $early")
    }

    // Regression: a heard node leaving the fire its own color. The design mixes up to 0.4 of the node's color into the
    // glow under its coal as its spark starts, so a green node's glow gains well over 0.3 of green on red.
    @Test
    fun `a heard node tints the glow under its coal in its color`() {
        fun greenOverRed(heard: Boolean): Float {
            val s = alone(north, GeoPoint(45.05, -92.9))
            if (heard) s.onEvent(MeshEvent.PacketHeard(north, PacketKind.Text, 5f, -80, 0, false, 30_000), 30_000)
            s.update(30_400)
            val flat = DisplayList()
            FlatScene().emit(s, light, 30.4, 640f, 360f, 2f, flat)
            // The coal's glow is the fire group's last sprite.
            val at = (group(flat, ScenePasses.HALOS).spriteEnd - 1) * DisplayList.SPRITE_STRIDE
            return flat.sprites[at + 5] - flat.sprites[at + 4]
        }
        val gain = greenOverRed(heard = true) - greenOverRed(heard = false)
        assertTrue(gain > 0.3f, "green gained $gain on red")
    }

    // Regression: reduced motion must slow the fire to the scene's turn scale, not leave it at full pace.
    @Test
    fun `reduced motion burns the fire at the turn scale`() {
        val calm = SceneModel(1000, FireplaceVisual).apply { reducedMotion = true }
        val full = SceneModel(1000, FireplaceVisual)
        calm.update(0)
        full.update(0)
        for (frame in 100L..2000L step 100L) calm.update(frame)
        for (frame in 100L..1000L step 100L) full.update(frame)
        val a = (calm.visual as FireplaceInstance).seconds
        val b = (full.visual as FireplaceInstance).seconds
        assertEquals(b, a, 1e-6)
        // Two seconds at half pace is one second of fire: 30 of the design's 30 Hz ticks.
        assertEquals(30L, (calm.visual as FireplaceInstance).grid.ticks)
        assertEquals(30L, (full.visual as FireplaceInstance).grid.ticks)
    }

    // Regression: packets that never reach the fire. The design feeds the bed more and cools less as blaze rises, so
    // a blazing fire is hotter overall than a resting one driven by the same random draws.
    @Test
    fun `packets make the fire burn higher`() {
        fun total(heard: Boolean): Long {
            val s = scene(3)
            if (heard) repeat(8) { s.visual.onPacket(s, 1L, 1f) }
            val fire = s.visual as FireplaceInstance
            repeat(30) { fire.step(s, 1.0 / 30) }
            return fire.grid.cells.sumOf { it.toLong() }
        }
        assertTrue(total(heard = true) > total(heard = false))
    }

    private fun gridAfter(fps: Int, seconds: Int): HeatGrid {
        val grid = HeatGrid(7L)
        repeat(fps * seconds) { grid.advance(1.0 / fps, 0.0) }
        return grid
    }

    // Regression: ticks tied to frames, which makes the fire burn faster on a 120 Hz screen. The design: fixed 30 Hz
    // ticks, so two seconds is 60 ticks at any frame rate.
    @Test
    fun `two seconds at 45 fps and at 120 fps give the same grid`() {
        val slow = gridAfter(45, 2)
        val fast = gridAfter(120, 2)
        assertEquals(60L, slow.ticks)
        assertEquals(60L, fast.ticks)
        assertTrue(slow.cells.contentEquals(fast.cells))
    }

    // Regression: a pause (backgrounded app) replaying every missed tick in one frame.
    @Test
    fun `a long pause runs a capped number of ticks`() {
        val grid = HeatGrid(7L)
        grid.advance(600.0, 0.0)
        assertEquals(HeatGrid.MAX_TICKS_PER_FRAME.toLong(), grid.ticks)
        grid.advance(1.0 / 30, 0.0)
        assertEquals(HeatGrid.MAX_TICKS_PER_FRAME + 1L, grid.ticks)
    }

    // Regression: the pre-warm missing, which starts the fire as a cold grid. The design pre-warms 120 ticks.
    @Test
    fun `a new fire is already burning`() {
        val grid = HeatGrid(7L)
        assertEquals(0L, grid.ticks)
        assertTrue(grid.heat(HeatGrid.COLS / 2, HeatGrid.ROWS - 1) > 0)
        var top = HeatGrid.ROWS
        for (row in 0 until HeatGrid.ROWS) {
            for (col in 0 until HeatGrid.COLS) if (grid.heat(col, row) >= HeatGrid.VISIBLE) top = minOf(top, row)
        }
        assertTrue(top < HeatGrid.ROWS - 4, "the warm fire reaches only row $top")
    }

    private fun columnHeat(withNode: Boolean): Long {
        val s = SceneModel(1000, FireplaceVisual)
        if (withNode) s.onEvent(MeshEvent.NodeSeen(east, null, null, true, 0), 0)
        s.update(0)
        for (frame in 100L..2000L step 100L) s.update(frame)
        val grid = (s.visual as FireplaceInstance).grid
        // Both scenes draw the same random numbers and neither blazes, so the only difference is the node's own
        // coals. The column is where that node's coals lie, read from a twin scene that holds the node.
        val twin = SceneModel(1000, FireplaceVisual)
        twin.onEvent(MeshEvent.NodeSeen(east, null, null, true, 0), 0)
        twin.update(0)
        val coal = twin.orb(east)!!.visualState(FireplaceVisual) as Coal
        // The flat hearth puts the firebox at 0.78u and the coal band at 0.72u across.
        val col = ((coal.shownX * 0.72 / 0.78 + 1) / 2 * HeatGrid.COLS).toInt()
        var sum = 0L
        for (row in 0 until HeatGrid.ROWS) sum += grid.heat(col, row)
        return sum
    }

    // Regression: a node's glow never reaching the fire. The design adds 45 * glow at the node's column, so a node's
    // column is hotter than the same fire without it.
    @Test
    fun `a node's column holds more heat than the same fire without it`() {
        assertTrue(columnHeat(withNode = true) > columnHeat(withNode = false))
    }

    // Regression: an ember's glow ignored, so a heard node's column is no hotter than its unheard twin's. The design
    // adds 45 * glow at the ember's column.
    @Test
    fun `a brighter ember heats its column more`() {
        fun column(glow: Double): Long {
            val grid = HeatGrid(7L)
            grid.addEmber(5, glow)
            repeat(30) { grid.advance(1.0 / 30, 0.0) }
            var sum = 0L
            for (row in 0 until HeatGrid.ROWS) sum += grid.heat(5, row)
            return sum
        }
        assertTrue(column(1.0) > column(0.1))
    }

    // Regression: blaze not feeding the bed. The bed burns at 0.85 + 0.15 * blaze, eased over about half a second,
    // so after two seconds held at blaze 1 the bed is 1 / 0.85 times the heat of one at blaze 0 on the same draws.
    @Test
    fun `blaze feeds the bed by 0 point 85 plus 0 point 15 times blaze`() {
        fun bed(blaze: Double): Double {
            val grid = HeatGrid(7L)
            repeat(60) { grid.advance(1.0 / 30, blaze) }
            var sum = 0.0
            for (col in 0 until HeatGrid.COLS) sum += grid.heat(col, HeatGrid.ROWS - 1)
            return sum
        }
        assertEquals(1.0 / 0.85, bed(1.0) / bed(0.0), 0.02)
    }

    private fun unplaced(count: Int): SceneModel {
        val s = SceneModel(1000, FireplaceVisual)
        for (n in 1L..count) s.onEvent(MeshEvent.NodeSeen(n * 7919L, null, null, true, 0), 0)
        s.update(0)
        return s
    }

    // Regression: unplaced nodes on the disc's rim, off the coal band or all piled in the middle. The design: inside
    // the band, with 30 to 50 percent of scattered radii under 0.6.
    @Test
    fun `two hundred unplaced nodes sit inside the coal band and spread out`() {
        val s = unplaced(200)
        var inner = 0
        for (o in s.orbs) {
            val coal = o.visualState(FireplaceVisual) as Coal
            val r = hypot(coal.x, coal.y)
            assertTrue(r <= 0.88 + 1e-9, "radius $r is past the band")
            if (r < 0.6) inner++
        }
        assertTrue(inner in 60..100, "$inner of 200 radii are under 0.6")
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        val u = minOf(0.30f * 640f, 0.5f * 360f)
        val floor = 0.86f * 360f
        val core = group(flat, ScenePasses.CORES)
        assertEquals(400, core.spriteEnd - core.spriteStart)
        for (si in core.spriteStart until core.spriteEnd) {
            val x = flat.sprites[si * DisplayList.SPRITE_STRIDE]
            val y = flat.sprites[si * DisplayList.SPRITE_STRIDE + 1]
            assertTrue(abs(x - 320f) <= 0.72f * u + 0.01f, "core at x $x")
            // A mound at most 0.03u high in the middle, 0.05u deep, spilling toward the viewer.
            assertTrue(y <= floor + 0.025f * u + 0.01f && y >= floor - 0.08f * u - 0.01f, "core at y $y")
        }
    }

    // Regression: flames drawn outside the firebox: 0.78u either side and 1.25u up from the fire's foot, 0.06u over
    // the floor, give or take a cell's radius, jitter and rise between ticks, with the coals' glow in the bed.
    @Test
    fun `fire sprites stay inside the firebox`() {
        val s = scene(20)
        repeat(8) { s.visual.onPacket(s, 1L, 1f) }
        val fire = s.visual as FireplaceInstance
        repeat(60) { fire.step(s, 1.0 / 30) }
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        val u = 0.5f * 360f
        val floor = 0.86f * 360f
        val foot = floor - 0.06f * u
        val cell = 1.25f * u / HeatGrid.ROWS
        val g = group(flat, ScenePasses.HALOS)
        assertTrue(g.spriteEnd > g.spriteStart)
        for (si in g.spriteStart until g.spriteEnd) {
            val x = flat.sprites[si * DisplayList.SPRITE_STRIDE]
            val y = flat.sprites[si * DisplayList.SPRITE_STRIDE + 1]
            assertTrue(abs(x - 320f) <= 0.85f * u + cell, "fire at x $x")
            // The glows under the coals reach 0.025u in front of the floor line,
            // where the bed spills toward the viewer.
            assertTrue(y <= floor + 0.025f * u && y >= foot - 1.25f * u - 2 * cell, "fire at y $y")
        }
    }

    // Regression: a sprite budget blown by the fire. The design draws at most one sprite a cell, a bloom at the
    // fire's foot and a glow under each coal.
    @Test
    fun `the fire draws at most a sprite a cell plus a bloom and a glow per coal`() {
        val s = scene(200)
        repeat(20) { s.visual.onPacket(s, 1L, 1f) }
        val fire = s.visual as FireplaceInstance
        val flat = DisplayList()
        val budget = HeatGrid.COLS * HeatGrid.ROWS + 1 + 200
        for (frame in 1..120) {
            fire.step(s, 1.0 / 60)
            FlatScene().emit(s, light, 0.0, 1920f, 1080f, 2f, flat)
            val g = group(flat, ScenePasses.HALOS)
            val n = g.spriteEnd - g.spriteStart
            assertTrue(n <= budget, "$n fire sprites")
        }
    }

    @Test
    fun `two thousand nodes fill a frame without walking every pair`() {
        val s = scene(2000)
        val view = FlatScene()
        val out = DisplayList()
        repeat(20) { view.emit(s, light, 0.0, 1920f, 1080f, 2f, out) }
        // The best of three batches, so a busy CI runner's stall in one batch does not count against the visual.
        val perFrame = (1..3).minOf {
            val start = TimeSource.Monotonic.markNow()
            repeat(10) { view.emit(s, light, 0.0, 1920f, 1080f, 2f, out) }
            start.elapsedNow().inWholeMicroseconds / 10.0 / 1000
        }
        // A desktop JVM fills this in well under 1 ms, CI's coverage agent and the Wasm and iOS test builds in several
        // times that. The bound catches a frame that walks every pair of nodes, not a few percent of tuning.
        assertTrue(perFrame < 50.0, "$perFrame ms a frame")
    }

    @Test
    fun `the spatial fire pit stays on or above the floor and within viewer reach`() {
        val s = SceneModel(1000, FireplaceVisual)
        s.onEvent(MeshEvent.Self(1L, null, GeoPoint(45.0, -93.0), 0), 0)
        for (n in 2L..25L) s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(45.0 + n * 0.001, -93.0), true, 0), 0)
        s.onEvent(MeshEvent.Neighbors(2L, listOf(1L, 3L), 0), 0)
        s.onEvent(MeshEvent.PacketHeard(2L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(200)
        repeat(4) { s.visual.onPacket(s, 2L, 1f) }
        val out = DisplayList()
        SpatialScene().emit(s, light, 0.2, out)
        val sheet = group(out, ScenePasses.HALOS)
        assertTrue(sheet.spriteEnd - sheet.spriteStart <= 360, "the sheet draws at most 24 by 15 cells")
        assertTrue(out.lineVertexCount > 0)
        for (i in 0 until out.spriteCount) {
            val at = i * DisplayList.SPRITE_STRIDE
            assertTrue(SpatialLayout.inReach(out.sprites[at], out.sprites[at + 1], out.sprites[at + 2]))
        }
        for (i in 0 until out.lineVertexCount) {
            val at = i * DisplayList.LINE_STRIDE
            assertTrue(SpatialLayout.inReach(out.lines[at], out.lines[at + 1], out.lines[at + 2]))
        }
        for (i in 0 until out.ringCount) {
            val at = i * DisplayList.RING_STRIDE
            assertTrue(SpatialLayout.inReach(out.rings[at], out.rings[at + 1], out.rings[at + 2]))
        }
    }
}
