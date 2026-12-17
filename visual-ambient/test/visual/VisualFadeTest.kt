package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.theme.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VisualFadeTest {
    /** A visual that draws one crisp sprite per node it draws and records what the scene tells it. */
    private class Dots(override val id: String) : SceneVisual {
        override val name = id
        override val description = "One dot per node."
        val made = ArrayList<Instance>()

        override fun create(): VisualInstance = Instance(this).also { made += it }

        class Instance(val of: SceneVisual) : VisualInstance {
            val packets = ArrayList<Long>()
            var steps = 0
            var layouts = 0
            var textures = 0

            override fun onTexture(texture: Texture) {
                textures++
            }

            override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
                packets += node
            }

            override fun onLayout(scene: SceneModel) {
                layouts++
                for (o in scene.orbs) o.setVisualState(of, o.node)
            }

            override fun step(scene: SceneModel, dtSeconds: Double) {
                steps++
            }

            private fun emit(scene: SceneModel, out: DisplayList) {
                out.clear()
                out.top = if (of.id == "a") RED else BLUE
                out.bottom = out.top
                for (o in scene.orbs) {
                    if (scene.handover.draws(this, o.node)) out.sprite(0f, 0f, 0f, 1f, out.top, 1f, crisp = true)
                }
                out.endGroup(ScenePasses.CORES)
            }

            override fun flatView() = FlatView { scene, _, _, _, _, _, out -> emit(scene, out) }

            override fun spatialView() = SpatialView { scene: SceneModel, _: SceneLight, _: Double, out ->
                emit(
                    scene,
                    out,
                )
            }
        }
    }

    private val sr = 1000
    private val light = SceneLight(0, 0, 0, 0, 0, 0, dimFloor = 1.0)

    private fun scene(visual: SceneVisual, nodes: Int): SceneModel {
        val s = SceneModel(sr, visual)
        for (n in 1L..nodes) s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, 0.0), true, 0), 0)
        s.update(0)
        return s
    }

    @Test
    fun `every node is drawn by exactly one visual all through a fade and hands over once`() {
        val a = Dots("a")
        val b = Dots("b")
        val s = scene(a, 200)
        val old = s.visual
        s.switchTo(b, seconds = 4.0)
        val new = s.visual
        assertSame(old, s.leaving)
        val handedAt = HashMap<Long, Int>()
        for (step in 0 until 40) {
            for (o in s.orbs) {
                val byOld = s.handover.draws(old, o.node)
                val byNew = s.handover.draws(new, o.node)
                assertTrue(byOld != byNew, "node ${o.node} at step $step")
                if (byNew && o.node !in handedAt) handedAt[o.node] = step
                if (o.node in handedAt) assertTrue(byNew, "node ${o.node} never goes back")
            }
            s.update(s.lastFrame + sr / 10)
        }
        assertTrue(handedAt.size > 190, "nearly every node has handed over before the last tenth: ${handedAt.size}")
        assertNull(s.leaving, "the fade ends after its four seconds")
        assertTrue(
            s.orbs.all { it.visualState(a) == null && it.visualState(b) == it.node },
            "the old states are dropped",
        )
    }

    @Test
    fun `half way through a fade about half the nodes have handed over`() {
        val s = scene(Dots("a"), 1000)
        val old = s.visual
        s.switchTo(Dots("b"), seconds = 4.0)
        s.update(2L * sr)
        val handed = s.orbs.count { !s.handover.draws(old, it.node) }
        assertTrue(handed in 400..600, "$handed of 1000")
        assertEquals(0.5f, s.handover.share(s.visual), 1e-6f)
    }

    @Test
    fun `both visuals hear every packet and step while the new one starts from the music already playing`() {
        val a = Dots("a")
        val b = Dots("b")
        val s = scene(a, 3)
        s.onTexture(Texture(220.0, 0.5f, 0.5f, 0.5f, 0f, 0f, 0f, emptyMap()))
        s.switchTo(b)
        val old = a.made.single()
        val new = b.made.single()
        assertEquals(1, new.textures, "the new visual starts on the sounding texture")
        assertEquals(1, new.layouts, "and lays the scene out at once")
        val oldSteps = old.steps
        val newSteps = new.steps
        s.onEvent(MeshEvent.PacketHeard(2, PacketKind.Text, 5f, -80, 0, false, 0), s.lastFrame)
        s.update(s.lastFrame + 1)
        assertEquals(listOf(2L), old.packets)
        assertEquals(listOf(2L), new.packets)
        assertEquals(oldSteps + 1, old.steps, "the leaving visual keeps moving")
        assertEquals(newSteps + 1, new.steps)
    }

    @Test
    fun `a switch to the chosen visual does nothing and one during a fade drops the visual leaving`() {
        val a = Dots("a")
        val b = Dots("b")
        val c = Dots("c")
        val s = scene(a, 5)
        val first = s.visual
        s.switchTo(a)
        assertSame(first, s.visual)
        assertNull(s.leaving)
        s.switchTo(b)
        s.update(s.lastFrame + sr)
        s.switchTo(c)
        assertSame(b.made.single(), s.leaving)
        assertTrue(s.orbs.all { it.visualState(a) == null }, "the visual cut short leaves nothing behind")
    }

    @Test
    fun `a view mid fade draws one sprite per node and blends the backdrop`() {
        val s = scene(Dots("a"), 100)
        s.switchTo(Dots("b"), seconds = 4.0)
        s.update(s.lastFrame + sr)
        val out = DisplayList()
        FlatScene().emit(s, light, 0.0, 100f, 100f, 1f, out)
        assertEquals(100, out.spriteCount)
        assertEquals(2, out.groupCount, "each visual keeps its own group")
        assertEquals(DisplayList.mix(RED, BLUE, 0.25f), out.top)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.0, spatial)
        assertEquals(100, spatial.spriteCount)
    }

    @Test
    fun `the ambient look draws on both sides of a handover`() {
        for (forward in listOf(true, false)) {
            val dots = Dots("b")
            val s = scene(if (forward) AmbientVisual else dots, 50)
            s.switchTo(if (forward) dots else AmbientVisual, seconds = 4.0)
            s.update(s.lastFrame + 2L * sr)
            val flat = DisplayList()
            FlatScene().emit(s, light, 2.0, 200f, 100f, 1f, flat)
            val spatial = DisplayList()
            SpatialScene().emit(s, light, 2.0, spatial)
            assertTrue(flat.spriteCount > 0 && spatial.spriteCount > 0, "forward=$forward")
        }
    }

    @Test
    fun `updating state for a visual in the second slot keeps it out of the first slot`() {
        val a = Dots("a")
        val b = Dots("b")
        val c = Dots("c")
        val s = scene(a, 2)
        val orb = s.orbs.first()
        s.switchTo(b, seconds = 4.0)
        // Finish the fade so a is forgotten from slot A while b stays in slot B.
        s.update(s.lastFrame + 4L * sr)
        assertNull(orb.visualState(a))
        assertEquals(orb.node, orb.visualState(b))
        // Updating b must keep it in slot B, so switching to c later drops b completely.
        orb.setVisualState(b, 999L)
        assertEquals(999L, orb.visualState(b))
        s.switchTo(c, seconds = 4.0)
        s.update(s.lastFrame + 4L * sr)
        assertNull(orb.visualState(b), "updated state in the second slot is forgotten cleanly")
        assertEquals(orb.node, orb.visualState(c))
    }

    private companion object {
        val RED = 0xFFFF0000.toInt()
        val BLUE = 0xFF0000FF.toInt()
    }
}
