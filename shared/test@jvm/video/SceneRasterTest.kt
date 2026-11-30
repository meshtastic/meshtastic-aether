package org.meshtastic.aether.video

import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.mesh.SimulatedMeshSource
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.EngineTiming
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class SceneRasterTest {
    private object Still : AudioSink {
        override val sampleRate = 48_000
        override fun start(renderer: BlockRenderer) = Unit
        override fun stop() = Unit
        override fun playbackFrame() = 0L
    }

    // Each band plays the same picture shifted up by its top; a seam or an off-by-one row would differ here.
    @Test
    fun `a frame split into bands is the frame drawn whole`() {
        val engine = AmbientEngine(SimulatedMeshSource(1L, 20, 1.0) { 0L }, Still, 1L, EngineTiming(400))
        engine.scene.update(0L)
        val light = Brightness.light(Brightness.DEFAULT)
        val whole = SceneRaster(160, 90, strips = 1)
        val split = SceneRaster(160, 90, strips = 3)
        try {
            val a = whole.play(whole.record(engine, light)).copyOf()
            val b = split.play(split.record(engine, light))
            assertTrue(a.any { it != 0.toByte() }, "the background drew")
            assertContentEquals(a, b)
        } finally {
            whole.close()
            split.close()
        }
    }
}
