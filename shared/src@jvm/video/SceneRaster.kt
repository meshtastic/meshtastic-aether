@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package org.meshtastic.aether.video

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SkiaGraphicsContext
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect
import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.visual.SceneRenderer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private const val BYTES_PER_PIXEL = 4

/**
 * Draws the flat scene into BGRA bytes on the CPU, with no window and no Compose scene: the app's own [SceneRenderer]
 * records each frame as a picture, and [strips] threads play it back into horizontal bands of one frame at once.
 * Skia's raster backend draws on one thread, and the full-screen background alone is most of a frame, so splitting the
 * frame is what lets a small computer's other cores help.
 */
internal class SceneRaster(
    val width: Int,
    val height: Int,
    strips: Int = Runtime.getRuntime().availableProcessors(),
) : AutoCloseable {
    init {
        // Compose draws through the graphics a window or ImageComposeScene registers; a headless run has neither.
        registerSkikoComposeImplementation()
    }

    private val renderer = SceneRenderer()
    private val graphics = SkiaGraphicsContext()
    private val haloLayers = listOf(graphics.createGraphicsLayer(), graphics.createGraphicsLayer())
    private val drawScope = CanvasDrawScope()
    private val density = Density(1f)
    private val size = Size(width.toFloat(), height.toFloat())
    private val bounds = Rect.makeWH(width.toFloat(), height.toFloat())

    private class Strip(val top: Int, val rows: Int, width: Int) {
        val info: ImageInfo = ImageInfo.makeN32(width, rows, ColorAlphaType.PREMUL)
        val bitmap = Bitmap().apply { allocPixels(info) }
        val canvas = Canvas(bitmap)
    }

    private val bands: List<Strip> = run {
        val n = strips.coerceIn(1, height)
        val base = height / n
        (0 until n).map { i ->
            val top = i * base
            Strip(top, if (i == n - 1) height - top else base, width)
        }
    }

    /** The threads that play each frame, one band each. */
    val strips: Int get() = bands.size

    private val pool: ExecutorService? = if (bands.size > 1) {
        Executors.newFixedThreadPool(bands.size - 1) { r -> Thread(r, "aether-raster").apply { isDaemon = true } }
    } else {
        null
    }

    /** The last frame played, BGRA top row first; [play] overwrites it in place. */
    val frame = ByteArray(width * height * BYTES_PER_PIXEL)

    /**
     * Records [engine]'s scene as it stands, in [light], as a picture for [play]. It reads the scene, so it runs on the
     * engine's thread after the scene is advanced; the picture it returns is the caller's to close.
     */
    fun record(engine: AmbientEngine, light: SceneLight): Picture {
        val recorder = PictureRecorder()
        try {
            val canvas = recorder.beginRecording(bounds)
            drawScope.draw(density, LayoutDirection.Ltr, canvas.asComposeCanvas(), size) {
                renderer.draw(this, engine, engine.scene, light, haloLayers)
            }
            return recorder.finishRecordingAsPicture()
        } finally {
            recorder.close()
        }
    }

    /** Plays [picture] into [frame], a band per thread, and returns it; any thread but one already in [play]. */
    fun play(picture: Picture): ByteArray {
        val rest = bands.drop(1).map { s -> checkNotNull(pool).submit(Callable { play(s, picture) }) }
        // Every band finishes before this returns or throws: the caller closes the picture the others still read.
        val failures = buildList {
            runCatching { play(bands[0], picture) }.exceptionOrNull()?.let(::add)
            rest.forEach { f -> runCatching { f.get() }.exceptionOrNull()?.let(::add) }
        }
        failures.firstOrNull()?.let { first ->
            failures.drop(1).forEach(first::addSuppressed)
            throw first
        }
        return frame
    }

    private fun play(s: Strip, picture: Picture) {
        s.canvas.clear(0)
        s.canvas.save()
        s.canvas.translate(0f, -s.top.toFloat())
        s.canvas.drawPicture(picture)
        s.canvas.restore()
        val bytes = checkNotNull(s.bitmap.readPixels(s.info, width * BYTES_PER_PIXEL, 0, 0))
        System.arraycopy(bytes, 0, frame, s.top * width * BYTES_PER_PIXEL, bytes.size)
    }

    override fun close() {
        pool?.shutdownNow()
        haloLayers.forEach { graphics.releaseGraphicsLayer(it) }
        graphics.close()
        bands.forEach {
            it.canvas.close()
            it.bitmap.close()
        }
    }
}
