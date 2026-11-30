package org.meshtastic.aether.video

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.ui.AmbientEngine
import java.io.IOException

private const val TAG = "video"
private const val MILLIS_PER_SECOND = 1000L

/** Slots a stall may leave behind before the gap is logged: a few seconds of pictures written twice. */
private const val STALL_LOG_SECONDS = 2

/**
 * The picture slot audio frame [frame] falls in at [fps]: slot k starts at frame k × rate / fps, so the stream's k-th
 * picture is the scene at the k-th slot's audio, and the pictures stay on the sound however late one is drawn.
 */
internal fun slotAt(frame: Long, fps: Int, sampleRate: Int): Long = frame * fps / sampleRate

/** The first audio frame of picture slot [slot]. */
internal fun slotStart(slot: Long, fps: Int, sampleRate: Int): Long = (slot * sampleRate + fps - 1) / fps

/**
 * Draws the scene for the video, one picture per slot on the audio clock. The scene is advanced and recorded on the
 * engine's thread, which runs this; the picture is played into pixels and written to ffmpeg on [pixels], so the
 * engine is free while the cores draw. A picture that takes longer than a slot leaves the slots it overran filled
 * with the picture before it, so the video never drifts from the audio; and the slow frames reach the scene's node
 * budget through [org.meshtastic.aether.visual.SceneModel.recordFrame], so the scene sheds detail until it keeps up.
 */
internal class VideoLoop(
    private val engine: AmbientEngine,
    private val raster: SceneRaster,
    private val encoder: VideoEncoder,
    private val light: () -> SceneLight,
    private val sampleRate: Int,
    private val pixels: CoroutineDispatcher,
) {
    private val fps = encoder.format.fps

    /** Runs until cancelled, or until ffmpeg stops taking pictures. */
    suspend fun run() {
        var next = 0L
        var stalls = 0L
        while (true) {
            val now = engine.playbackFrame()
            val due = slotStart(next, fps, sampleRate)
            if (now < due) {
                delay(((due - now) * MILLIS_PER_SECOND / sampleRate).coerceAtLeast(1L))
                continue
            }
            val scene = engine.scene
            scene.recordFrame(System.nanoTime(), refreshHz = fps.toFloat())
            scene.update(now)
            val picture = raster.record(engine, light())
            val slot = slotAt(now, fps, sampleRate)
            val missed = (slot - next).toInt()
            if (missed >= fps * STALL_LOG_SECONDS && stalls++ % fps == 0L) {
                Log.w(TAG, "drawing fell ${missed * MILLIS_PER_SECOND / fps} ms behind; repeating pictures")
            }
            val written = withContext(pixels) {
                try {
                    if (missed > 0) encoder.writePicture(raster.frame, missed)
                    encoder.writePicture(raster.play(picture))
                    true
                } catch (e: IOException) {
                    Log.e(TAG, "ffmpeg stopped taking pictures: ${e.message}")
                    false
                } finally {
                    picture.close()
                }
            }
            if (!written) return
            next = slot + 1
        }
    }
}
