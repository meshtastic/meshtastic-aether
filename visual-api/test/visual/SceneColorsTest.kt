package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.theme.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SceneColorsTest {
    private val darkLight =
        SceneLight(0xFF0F1017.toInt(), 0xFF0F1017.toInt(), 0, -1, 0xFF67EA94.toInt(), -1, dimFloor = 1.0)
    private val brightLight =
        SceneLight(0xFF2C2D3C.toInt(), 0xFF0F1017.toInt(), 0, -1, 0xFF67EA94.toInt(), -1, dimFloor = 1.0)

    private object StubVisual : SceneVisual {
        override val id = "stub"
        override val name = "Stub"
        override val description = "Stub visual."

        override fun create(): VisualInstance = object : VisualInstance {
            override fun onTexture(texture: Texture) = Unit
            override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit
            override fun onLayout(scene: SceneModel) = Unit
            override fun step(scene: SceneModel, dtSeconds: Double) = Unit
            override fun flatView() = FlatView { _, _, _, _, _, _, out -> out.clear() }
            override fun spatialView() = SpatialView { _, _, _, out -> out.clear() }
        }
    }

    @Test
    fun `node color uses the low 24 bits when contrast holds and lifts dark nodes against the light`() {
        val colors = SceneColors()
        colors.use(darkLight)
        assertEquals(0xFF40C8F0.toInt(), colors.node(0x0A40C8F0L))
        val darkOnDark = colors.node(0x000010L)
        assertTrue(contrastRatio(rgbOf(darkOnDark), rgbOf(darkLight.backgroundTop)) >= MIN_NODE_CONTRAST)

        colors.use(brightLight)
        val darkOnBright = colors.node(0x000010L)
        assertTrue(contrastRatio(rgbOf(darkOnBright), rgbOf(brightLight.backgroundTop)) >= MIN_NODE_CONTRAST)
        assertNotEquals(darkOnDark, darkOnBright)
    }

    @Test
    fun `anchor uses our own node color when known and falls back to the light anchor color`() {
        val colors = SceneColors()
        colors.use(darkLight)
        val scene = SceneModel(1000, StubVisual)
        assertEquals(darkLight.anchor, colors.anchor(scene, darkLight))

        scene.onEvent(MeshEvent.Self(0x0A40C8F0L, null, GeoPoint(45.0, -93.0), 0), 0)
        assertEquals(0xFF40C8F0.toInt(), colors.anchor(scene, darkLight))
    }

    @Test
    fun `shifted returns the node color at zero degrees and rotates hue for non-zero degrees`() {
        val colors = SceneColors()
        colors.use(darkLight)
        val node = 0x0AE05040L
        assertEquals(colors.node(node), colors.shifted(node, 0))
        assertNotEquals(colors.node(node), colors.shifted(node, 30))
    }
}
