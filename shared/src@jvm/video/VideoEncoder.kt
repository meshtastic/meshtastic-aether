package org.meshtastic.aether.video

import org.meshtastic.aether.audio.BlockPump
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.log.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "video"

/** ffmpeg, found on the PATH. */
private const val FFMPEG = "ffmpeg"
private const val BYTES_PER_SAMPLE = 2
private const val TS_PACKET = 188

/** MPEG-TS packets read from ffmpeg at a time: about 12 KB, a few tens of milliseconds at the stream's bitrate. */
private const val TS_READ_PACKETS = 64

/** Audio blocks queued for ffmpeg, about two seconds; a full queue drops a block rather than stall the clock. */
private const val AUDIO_QUEUE_BLOCKS = 192
private const val ACCEPT_TIMEOUT_MILLIS = 10_000
private const val STOP_WAIT_SECONDS = 2L

/** Silence written at a time in place of dropped audio, a whole number of frames for up to eight channels. */
private const val SILENCE_CHUNK = 16 * 1024

/** The audio socket's address, IPv4 on both ends: ffmpeg dials this literal, so the server binds it too. */
private const val LOOPBACK = "127.0.0.1"

/** The audio's bitrate in the video: AAC at this many kbit/s per channel. */
private const val AAC_KBPS_PER_CHANNEL = 80

/** Seconds between keyframes: a player that joins mid-stream waits at most this long for a picture. */
private const val KEYFRAME_SECONDS = 2

/** The x264 rate cap at 540p30, scaled by pixels and frame rate for other sizes. */
private const val BASE_KBPS = 2_500
private const val BASE_PIXELS_PER_SECOND = 960 * 540 * 30

/** The audio ffmpeg reads: 16-bit PCM of [layout] at [sampleRate] from `tcp://127.0.0.1:[port]`. */
data class PcmInput(val port: Int, val sampleRate: Int, val layout: ChannelLayout)

/** The video's picture: its size and frame rate. */
data class VideoFormat(val width: Int, val height: Int, val fps: Int) {
    /** The bitrate x264 is held under, in kbit/s: [BASE_KBPS] at 540p30, scaled by pixels per second. */
    val maxKbps: Int get() = (BASE_KBPS.toLong() * width * height * fps / BASE_PIXELS_PER_SECOND).toInt()
        .coerceAtLeast(BASE_KBPS / 4)

    companion object {
        val DEFAULT = VideoFormat(960, 540, 30)
    }
}

/** The H.264 encoder ffmpeg runs, named by `--video-encoder`: x264 on the CPU, or NVENC on an NVIDIA GPU. */
enum class H264Encoder(val flag: String) {
    X264("x264"),
    NVENC("nvenc"),
    ;

    /** The ffmpeg video encode options at a rate cap of [kbps] with a keyframe every [gop] pictures. */
    internal fun args(kbps: Int, gop: Int): List<String> = when (this) {
        X264 -> listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency", "-pix_fmt", "yuv420p",
            "-g", "$gop", "-crf", "23", "-maxrate", "${kbps}k", "-bufsize", "${kbps * 2}k",
        )

        NVENC -> listOf(
            "-c:v", "h264_nvenc", "-preset", "p1", "-tune", "ll", "-rc", "vbr", "-cq", "23", "-b:v", "0", "-bf", "0",
            "-pix_fmt", "yuv420p", "-g", "$gop", "-maxrate", "${kbps}k", "-bufsize", "${kbps * 2}k",
        )
    }

    companion object {
        fun fromFlag(value: String): H264Encoder? = entries.firstOrNull { it.flag == value.trim().lowercase() }
    }
}

/**
 * The ffmpeg command line that reads BGRA pictures of [format] on stdin and the [audio] from its loopback port, and
 * writes H.264 and AAC as MPEG-TS to stdout when [serve], and to [pushTo]
 * when given. x264 runs at `veryfast` with `zerolatency`, so a picture leaves as soon as it is encoded, under a
 * capped bitrate, with a keyframe every [KEYFRAME_SECONDS] for players that join late.
 */
fun ffmpegArgs(
    format: VideoFormat,
    audio: PcmInput,
    serve: Boolean = true,
    pushTo: String? = null,
    h264: H264Encoder = H264Encoder.X264,
): List<String> {
    require(serve || pushTo != null) { "the video needs somewhere to go" }
    val kbps = format.maxKbps
    val video = listOf(
        "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${format.width}x${format.height}", "-r", "${format.fps}",
        "-thread_queue_size", "64", "-i", "pipe:0",
    )
    val pcm = listOf(
        "-f", "s16le", "-ar", "${audio.sampleRate}", "-ac", "${audio.layout.channels}", "-thread_queue_size", "512",
        "-i", "tcp://$LOOPBACK:${audio.port}",
    )
    val encode = listOf("-map", "0:v", "-map", "1:a") +
        h264.args(kbps, format.fps * KEYFRAME_SECONDS) +
        listOf("-c:a", "aac", "-b:a", "${AAC_KBPS_PER_CHANNEL * audio.layout.channels}k")
    val out = when {
        pushTo == null -> listOf("-f", "mpegts", "pipe:1")
        !serve -> listOf("-f", pushFormat(pushTo), pushTo)
        else -> listOf("-f", "tee", "[f=mpegts]pipe:1|[f=${pushFormat(pushTo)}:onfail=ignore]${teeEscaped(pushTo)}")
    }
    return listOf(FFMPEG, "-hide_banner", "-loglevel", "error") + video + pcm + encode + out
}

/** [url] escaped for one of the tee muxer's outputs, where `|`, `[`, `]`, `\` and `'` are its own syntax. */
internal fun teeEscaped(url: String): String = buildString {
    for (c in url) {
        if (c in TEE_SPECIAL) append('\\')
        append(c)
    }
}

private const val TEE_SPECIAL = "\\'|[]"

/** The container ffmpeg pushes to [url] in: RTSP's own, FLV for RTMP, else MPEG-TS (SRT, UDP and the rest). */
internal fun pushFormat(url: String): String = when (url.substringBefore("://").lowercase()) {
    "rtsp", "rtsps" -> "rtsp"
    "rtmp", "rtmps" -> "flv"
    else -> "mpegts"
}

/** Whether ffmpeg runs here: `ffmpeg -version` starts and exits cleanly. */
fun ffmpegAvailable(): Boolean = try {
    val p = ProcessBuilder(FFMPEG, "-hide_banner", "-version").redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    if (p.waitFor(STOP_WAIT_SECONDS * 2, TimeUnit.SECONDS)) {
        p.exitValue() == 0
    } else {
        p.destroyForcibly()
        false
    }
} catch (e: IOException) {
    Log.d(TAG, "no ffmpeg: ${e.message}")
    false
}

/**
 * Whether `ffmpeg -h full` lists the demuxer's `-thread_queue_size`: ffmpeg 9 keeps only the muxer's and refuses it
 * on an input.
 */
internal fun takesInputQueueSize(help: String): Boolean =
    help.lineSequence().any { it.trimStart().startsWith("-thread_queue_size") && "demuxer" in it }

/** [args] with each input's `-thread_queue_size` and its value taken out. */
internal fun withoutInputQueues(args: List<String>): List<String> {
    val out = ArrayList<String>(args.size)
    var i = 0
    while (i < args.size) {
        if (args[i] == "-thread_queue_size" && args.getOrNull(i + 2) == "-i") i += 2 else out += args[i++]
    }
    return out
}

private val ffmpegInputQueues: Boolean by lazy {
    var file: File? = null
    try {
        file = File.createTempFile("ffmpeg-help", ".txt")
        // To a file, so a stalled ffmpeg cannot block a read before the timed wait.
        val p = ProcessBuilder(FFMPEG, "-hide_banner", "-h", "full").redirectErrorStream(true)
            .redirectOutput(file).start()
        if (p.waitFor(STOP_WAIT_SECONDS * 2, TimeUnit.SECONDS)) {
            takesInputQueueSize(file.readText())
        } else {
            p.destroyForcibly()
            Log.d(TAG, "ffmpeg help timed out")
            false
        }
    } catch (e: IOException) {
        Log.d(TAG, "ffmpeg help: ${e.message}")
        false
    } finally {
        file?.delete()
    }
}

/**
 * One ffmpeg process that encodes the pictures handed to [writePicture] and the audio handed to [offerAudio] into
 * MPEG-TS, which [onStream] receives in whole 188-byte packets on a thread of its own. Audio goes over a loopback
 * socket, since a process has one stdin, through a queue, so the audio clock never waits on the encoder.
 */
class VideoEncoder(
    val format: VideoFormat,
    private val sampleRate: Int,
    private val layout: ChannelLayout,
    pushTo: String?,
    /** Takes the MPEG-TS for HTTP viewers; null when the video is only pushed to [pushTo]. */
    private val onStream: ((ByteArray, Int) -> Unit)?,
    h264: H264Encoder = H264Encoder.X264,
) : AutoCloseable {
    private val audioServer = ServerSocket(0, 1, InetAddress.getByName(LOOPBACK)).apply {
        soTimeout = ACCEPT_TIMEOUT_MILLIS
    }
    private val process: Process = ProcessBuilder(
        ffmpegArgs(format, PcmInput(audioServer.localPort, sampleRate, layout), onStream != null, pushTo, h264)
            .let { if (ffmpegInputQueues) it else withoutInputQueues(it) },
    )
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
    private val pictures: OutputStream = process.outputStream
    private val audio = ArrayBlockingQueue<ByteArray>(AUDIO_QUEUE_BLOCKS)
    private val bytesPerFrame = layout.channels * BYTES_PER_SAMPLE

    @Volatile private var closed = false
    private var droppedAudio = 0L

    /** Bytes of audio dropped since the pump last wrote, made up in silence so the sound stays on the picture. */
    private val gapBytes = AtomicLong()

    private val audioThread = Thread(::pumpAudio, "aether-video-audio").apply {
        isDaemon = true
        start()
    }
    private val readThread = Thread({ pumpStream(process.inputStream) }, "aether-video-out").apply {
        isDaemon = true
        start()
    }

    /** Whether ffmpeg is still running. */
    val alive: Boolean get() = process.isAlive

    /** The sink's thread: [frames] interleaved frames of [block] as 16-bit PCM for ffmpeg; never blocks. */
    fun offerAudio(block: FloatArray, frames: Int) {
        if (closed) return
        val bytes = ByteArray(frames * bytesPerFrame)
        for (i in 0 until frames * layout.channels) {
            val s = BlockPump.toPcm16(block[i]).toInt()
            bytes[2 * i] = s.toByte()
            bytes[2 * i + 1] = (s shr Byte.SIZE_BITS).toByte()
        }
        if (!audio.offer(bytes)) {
            gapBytes.addAndGet(bytes.size.toLong())
            if (droppedAudio++ % AUDIO_QUEUE_BLOCKS == 0L) {
                Log.w(
                    TAG,
                    "ffmpeg is behind on audio; dropped $droppedAudio blocks",
                )
            }
        }
    }

    /** Writes one BGRA picture [copies] times, for the picture slots it stands in for; throws once ffmpeg has gone. */
    fun writePicture(bgra: ByteArray, copies: Int = 1) {
        repeat(copies) { pictures.write(bgra) }
        pictures.flush()
    }

    private fun pumpAudio() {
        try {
            audioServer.accept().use { socket ->
                val out = socket.getOutputStream()
                val silence = ByteArray(SILENCE_CHUNK)
                while (!closed) {
                    val block = audio.poll(STOP_WAIT_SECONDS, TimeUnit.SECONDS) ?: continue
                    writeSilence(out, silence, gapBytes.getAndSet(0))
                    out.write(block)
                }
            }
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "ffmpeg never opened the audio input", e)
        } catch (e: IOException) {
            if (!closed) Log.w(TAG, "audio to ffmpeg stopped: ${e.message}")
        } catch (e: InterruptedException) {
            Log.d(TAG, "audio pump interrupted: ${e.message}")
        }
    }

    private fun writeSilence(out: OutputStream, silence: ByteArray, bytes: Long) {
        var left = bytes
        while (left > 0) {
            val n = minOf(left, silence.size.toLong()).toInt()
            out.write(silence, 0, n)
            left -= n
        }
    }

    private fun pumpStream(input: InputStream) {
        val buf = ByteArray(TS_PACKET * TS_READ_PACKETS)
        try {
            while (true) {
                val n = input.readNBytes(buf, 0, buf.size)
                if (n <= 0) break
                onStream?.invoke(buf, n - n % TS_PACKET)
            }
        } catch (e: IOException) {
            if (!closed) Log.w(TAG, "ffmpeg's stream stopped: ${e.message}")
        }
        if (!closed) Log.e(TAG, "ffmpeg exited (${runCatching { process.waitFor() }.getOrNull()})")
    }

    override fun close() {
        if (closed) return
        closed = true
        // Closing stdin can block while the pipe is full, so it gets its own thread and a deadline before the kill.
        Thread({ val _ = runCatching { pictures.close() } }, "aether-video-close").apply {
            isDaemon = true
            start()
            join(TimeUnit.SECONDS.toMillis(STOP_WAIT_SECONDS))
        }
        audioServer.close()
        audioThread.interrupt()
        if (!process.waitFor(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
        readThread.join(TimeUnit.SECONDS.toMillis(STOP_WAIT_SECONDS))
    }
}
