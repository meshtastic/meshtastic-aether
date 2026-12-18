package org.meshtastic.aether

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import org.meshtastic.aether.audio.AudioStreamServer
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.light.LightChoice
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.video.H264Encoder
import org.meshtastic.aether.video.SceneRaster
import org.meshtastic.aether.video.VIDEO_PATH
import org.meshtastic.aether.video.VideoEncoder
import org.meshtastic.aether.video.VideoFanOut
import org.meshtastic.aether.video.VideoFormat
import org.meshtastic.aether.video.VideoLoop
import org.meshtastic.aether.visual.SceneVisual
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.Executors

private const val TAG = "headless"

private const val MAX_VIDEO_WIDTH = 3840
private const val MAX_VIDEO_HEIGHT = 2160
private const val MAX_VIDEO_FPS = 60

/** The video asked for: its picture, and where ffmpeg pushes it besides the `--stream` port (null for nowhere). */
internal data class VideoPlan(
    val format: VideoFormat,
    val pushTo: String? = null,
    val visual: SceneVisual = Visuals.default,
    /** The scene's brightness, 0 to 1. */
    val brightness: Float = Brightness.DEFAULT,
    val encoder: H264Encoder = H264Encoder.X264,
)

/**
 * The saved genre and visual ids, brightness and lights: what plays, how the video looks and where the lights go
 * unless `--genre`, `--visual`, `--brightness` or `--wled` and `--wled-leds` say otherwise.
 */
internal data class SavedLook(
    val genre: String? = null,
    val visual: String? = null,
    val brightness: Float? = null,
    val lights: LightChoice = LightChoice(),
)

/**
 * A `--video` value, `WxH` or `WxH@FPS` like `1280x720@30`, or null when it is not one: both sides even (H.264's
 * 4:2:0 needs them so), up to 3840x2160, at 1 to 60 pictures a second. With no fps the default's is kept.
 */
internal fun parseVideoFormat(value: String): VideoFormat? {
    val m = Regex("""(\d+)x(\d+)(?:@(\d+))?""").matchEntire(value.trim().lowercase()) ?: return null
    val (w, h, fps) = m.groupValues.drop(1).map { it.ifEmpty { "${VideoFormat.DEFAULT.fps}" }.toIntOrNull() }
    return checked(w, h, fps)
}

/** The format when [w] and [h] are even and in range and [fps] is too, else null. */
private fun checked(w: Int?, h: Int?, fps: Int?): VideoFormat? = when {
    w == null || h == null || fps == null -> null
    w !in 2..MAX_VIDEO_WIDTH || h !in 2..MAX_VIDEO_HEIGHT || w % 2 != 0 || h % 2 != 0 -> null
    fps !in 1..MAX_VIDEO_FPS -> null
    else -> VideoFormat(w, h, fps)
}

/**
 * `--video [WxH[@FPS]]`, `--video-to URL` and `--video-encoder x264|nvenc`: the video asked for, null for none, or the
 * line that refuses it.
 */
internal fun videoPlan(args: Array<String>, stream: Int?): Pair<VideoPlan?, String?> {
    val toAt = args.indexOf("--video-to")
    val hasVideo = "--video" in args || toAt >= 0
    val (encoder, encoderError) = encoderArg(args, hasVideo)
    if (!hasVideo) return null to encoderError
    val pushTo = valueAfter(args, "--video-to")
    val value = valueAfter(args, "--video")
    val format = value?.let(::parseVideoFormat)
    return when {
        toAt >= 0 && (pushTo == null || "://" !in pushTo) ->
            null to "Cannot use --video-to: expected a URL, like rtsp://localhost:8554/aether or srt://host:9000."

        value != null && format == null ->
            null to "Cannot use --video \"$value\": expected WxH or WxH@FPS with even sides, like 960x540@30."

        encoderError != null -> null to encoderError

        stream == null && pushTo == null ->
            null to "--video needs --stream [PORT] to serve it, or --video-to URL to push it."

        else -> VideoPlan(format ?: VideoFormat.DEFAULT, pushTo, encoder = encoder) to null
    }
}

/** The word after [flag], or null when the flag is absent or the next word is another flag. */
private fun valueAfter(args: Array<String>, flag: String): String? {
    val at = args.indexOf(flag)
    return if (at < 0) null else args.getOrNull(at + 1)?.takeUnless { it.startsWith("--") }
}

/** `--video-encoder x264|nvenc`: the encoder it names (x264 with no flag) and the line that refuses it, if any. */
private fun encoderArg(args: Array<String>, hasVideo: Boolean): Pair<H264Encoder, String?> {
    if ("--video-encoder" !in args) return H264Encoder.X264 to null
    val value = valueAfter(args, "--video-encoder")
    val encoder = value?.let(H264Encoder::fromFlag)
    return when {
        !hasVideo -> H264Encoder.X264 to "--video-encoder needs --video or --video-to."

        encoder == null ->
            H264Encoder.X264 to "Cannot use --video-encoder \"${value.orEmpty()}\": expected x264 or nvenc."

        else -> encoder to null
    }
}

/** What the sink's clock hands each block to: the WAV stream, the video's encoder, both, or nothing (null). */
internal fun tapFor(stream: AudioStreamServer?, encoder: VideoEncoder?): ((FloatArray, Int) -> Unit)? = when {
    stream != null && encoder != null -> { block, frames ->
        stream.offer(block, frames)
        encoder.offerAudio(block, frames)
    }

    stream != null -> stream::offer

    encoder != null -> encoder::offerAudio

    else -> null
}

/** The video's parts: ffmpeg, the viewers on the stream port, the CPU rasterizer and the thread that fills pixels. */
internal class VideoOut(val plan: VideoPlan, val encoder: VideoEncoder, val fanOut: VideoFanOut?) : AutoCloseable {
    val raster = SceneRaster(plan.format.width, plan.format.height)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(
            r,
            "aether-video",
        ).apply { isDaemon = true }
    }
    val pixels = executor.asCoroutineDispatcher()

    override fun close() {
        fanOut?.close()
        encoder.close()
        executor.shutdownNow()
        raster.close()
    }
}

internal fun openVideo(plan: VideoPlan, layout: ChannelLayout, stream: AudioStreamServer?): VideoOut {
    val fanOut = stream?.let { s -> VideoFanOut().also { s.route(VIDEO_PATH, it::serve) } }
    val encoder = try {
        VideoEncoder(plan.format, STREAM_RATE, layout, plan.pushTo, fanOut?.let { it::offer }, plan.encoder)
    } catch (e: IOException) {
        throw Refusal("Couldn't start ffmpeg for --video: ${e.message}", e)
    }
    return VideoOut(plan, encoder, fanOut)
}

/** Starts drawing the video on the engine's thread, the one [this] runs on, as the window draws on its own. */
internal fun CoroutineScope.launchVideo(video: VideoOut, engine: AmbientEngine): Job {
    val light = Brightness.light(video.plan.brightness)
    return launch {
        try {
            VideoLoop(engine, video.raster, video.encoder, { light }, STREAM_RATE, video.pixels).run()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: RuntimeException) {
            Log.e(TAG, "drawing the video failed", e) // a bug in the picture must not take the music with it
        }
        Log.w(TAG, "the video stopped; the music plays on")
    }
}

internal fun logVideo(video: VideoOut, stream: AudioStreamServer?) {
    val f = video.plan.format
    Log.i(
        TAG,
        "video=${f.width}x${f.height}@${f.fps} H.264 (${video.plan.encoder.flag}) under ${f.maxKbps} kbit/s, " +
            "${video.raster.strips} drawing threads",
    )
    stream?.let { Log.i(TAG, "video at http://${hostName()}:${it.port}$VIDEO_PATH") }
    video.plan.pushTo?.let { Log.i(TAG, "video pushed to ${redacted(it)}") }
}

/** [url] as scheme://host:port, so a stream key or password in its path, query or user info stays out of the log. */
internal fun redacted(url: String): String {
    val u = try {
        URI(url)
    } catch (_: URISyntaxException) {
        null
    }
    val host = u?.host ?: return "${url.substringBefore("://", "unknown")}://(hidden)"
    val port = if (u.port >= 0) ":${u.port}" else ""
    return "${u.scheme}://$host$port"
}
