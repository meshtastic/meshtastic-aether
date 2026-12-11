@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package org.meshtastic.aether.video

import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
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

    // A headless --video run has no window or ImageComposeScene to register Compose's graphics before the raster draws.
    @Test
    fun `a raster draws in a process where nothing registered Compose graphics`() {
        val engine = AmbientEngine(SimulatedMeshSource(1L, 20, 1.0) { 0L }, Still, 1L, EngineTiming(400))
        engine.scene.update(0L)
        clearSkikoComposeImplementation()
        val raster = SceneRaster(64, 36, strips = 1)
        try {
            val frame = raster.play(raster.record(engine, Brightness.light(Brightness.DEFAULT)))
            assertTrue(frame.any { it != 0.toByte() }, "the background drew")
        } finally {
            raster.close()
            registerSkikoComposeImplementation()
        }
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
