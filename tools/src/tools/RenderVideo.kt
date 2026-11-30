package org.meshtastic.aether.tools

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode
import org.meshtastic.aether.Genres
import org.meshtastic.aether.Visuals
import org.meshtastic.aether.audio.AudioSink
import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.audio.FrameTime
import org.meshtastic.aether.mesh.SimulatedMeshSource
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.synth.wavBytes
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.LocalSceneLight
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.EngineOptions
import org.meshtastic.aether.ui.EngineTiming
import org.meshtastic.aether.ui.parseBrightness
import org.meshtastic.aether.visual.AmbientScene
import org.meshtastic.aether.visual.PinholeView
import org.meshtastic.aether.visual.SceneVisual
import org.meshtastic.aether.visual.SpatialFrame
import org.meshtastic.aether.visual.SpatialMesh
import org.meshtastic.aether.visual.SpatialSource
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.roundToInt
import kotlin.time.Duration

private const val VIDEO_SAMPLE_RATE = 48_000

/** The README screenshots' size. */
private const val DEFAULT_WIDTH = 1600
private const val DEFAULT_HEIGHT = 1075
private const val LOOKAHEAD_MS = 400
private const val MILLIS_PER_SECOND = 1000L
private const val NANOS_PER_SECOND = 1_000_000_000L

/** Rounds of draining due work the engine gets to start its sink before the render gives up. */
private const val START_DRAINS = 16

/** Above this the picture period is under a fifth of the composer's tick. */
private const val MAX_FPS = 240

/** H.264 in 4:2:0 needs even sides; an odd size loses its last row or column. */
private const val EVEN_CROP = "crop=trunc(iw/2)*2:trunc(ih/2)*2:0:0"

/**
 * An [AudioSink] that plays nothing: the caller pulls each block, and the frames pulled so far are the playback clock
 * the composer and the scene read. With it the real engine runs offline, as fast as the machine allows, with every
 * picture frame on exactly its audio frame.
 */
class OfflineSink(override val sampleRate: Int) : AudioSink {
    private var renderer: BlockRenderer? = null
    private var played = 0L

    val started: Boolean get() = renderer != null

    override fun start(renderer: BlockRenderer) {
        this.renderer = renderer
    }

    override fun stop() {
        renderer = null
    }

    override fun playbackFrame(): Long = played

    /** The virtual clock: frame k plays at k / rate seconds. */
    override fun playbackTimestamp(): FrameTime = FrameTime(played, played * NANOS_PER_SECOND / sampleRate)

    /** Renders [frames] into [out] and advances the clock by them; false, with nothing rendered, before [start]. */
    fun pull(out: FloatArray, frames: Int): Boolean {
        val r = renderer ?: return false
        r.render(out, frames)
        played += frames
        return true
    }
}

/** Which picture a video shows: the flat scene, or a spatial view as a headset's eye sees it. */
enum class VideoView { FLAT, SPATIAL }

/**
 * A spatial render's camera turns right once in this many seconds, from north at the first kept picture, so a 20
 * second clip looks all the way round the viewer.
 */
private const val TURN_SECONDS = 20.0
private const val FULL_TURN_DEGREES = 360.0

/** What to render: the simulated mesh, the clock, the picture and how much to skip while the mesh fills in. */
data class VideoSpec(
    val seconds: Double,
    val nodes: Int = 150,
    val speed: Double = 10.0,
    val seed: Long = 1L,
    val startEpochMs: Long = START_EPOCH_MS,
    val fps: Int = 30,
    val width: Int = DEFAULT_WIDTH,
    val height: Int = DEFAULT_HEIGHT,
    val warmupSeconds: Double = 45.0,
    val brightness: Float = Brightness.DEFAULT,
    val genre: MusicGenre = Genres.default,
    val visual: SceneVisual = Visuals.default,
    val view: VideoView = VideoView.FLAT,
    val pins: ParamPins = ParamPins.NONE,
) {
    val audioFramesPerPicture: Int get() = VIDEO_SAMPLE_RATE / fps
    val warmupPictures: Int get() = (warmupSeconds * fps).roundToInt()
    val pictures: Int get() = (seconds * fps).roundToInt()

    /** Where the encoded video starts in the audio: the warm-up's whole pictures, not its nominal seconds. */
    val warmupSecondsExact: Double get() = warmupPictures.toDouble() / fps
}

/** Where a render ended: audio frames pulled, and the virtual clock, which stands on the last picture's frame. */
data class RenderClock(val audioFrames: Long, val virtualMillis: Long)

/**
 * Runs the app's own [AmbientEngine] on a virtual clock over the simulated mesh and draws [AmbientScene] offscreen
 * at exactly [VideoSpec.fps], or for [VideoView.SPATIAL] the session's spatial view through [PinholeView]. Every
 * audio block goes to [onAudio], from the first frame of the warm-up. Each picture after the warm-up goes to
 * [onPicture] as BGRA bytes, top row first, with its index and the playback frame it was drawn at: picture k shows
 * audio frame k times the frames per picture, before that picture's block is pulled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun renderFrames(
    spec: VideoSpec,
    onAudio: (FloatArray, Int) -> Unit,
    onPicture: (ByteArray, Int, Long) -> Unit,
): RenderClock {
    require(VIDEO_SAMPLE_RATE % spec.fps == 0) { "fps must divide $VIDEO_SAMPLE_RATE" }
    var clock = RenderClock(0L, 0L)
    runTest(timeout = Duration.INFINITE) {
        val sink = OfflineSink(VIDEO_SAMPLE_RATE)
        val now = { spec.startEpochMs + currentTime }
        val source = SimulatedMeshSource(spec.seed, spec.nodes, spec.speed, now)
        // The rate limit runs on the simulated mesh's own clock, so a sped-up mesh is limited as a real one would be.
        val timing = EngineTiming(
            LOOKAHEAD_MS,
            now = now,
            composerContext = StandardTestDispatcher(testScheduler),
            elapsed = { (currentTime * spec.speed).toLong() },
        )
        val engine = AmbientEngine(
            source,
            sink,
            spec.seed,
            timing,
            EngineOptions(genre = spec.genre, visual = spec.visual, pins = spec.pins),
        )
        engine.volume = 1f
        backgroundScope.launch { engine.run() }
        // The first composer tick and the sink's start happen at time zero; draining what is due is enough.
        repeat(START_DRAINS) { if (!sink.started) runCurrent() }
        check(sink.started) { "the engine never started its sink" }
        val painter = when (spec.view) {
            VideoView.FLAT -> FlatPainter(spec, engine)
            VideoView.SPATIAL -> SpatialPainter(spec, engine)
        }
        try {
            drive(spec, sink, painter, onAudio, onPicture)
        } finally {
            painter.close()
        }
        clock = RenderClock(sink.playbackFrame(), currentTime)
    }
    return clock
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.drive(
    spec: VideoSpec,
    sink: OfflineSink,
    painter: Painter,
    onAudio: (FloatArray, Int) -> Unit,
    onPicture: (ByteArray, Int, Long) -> Unit,
) {
    val block = FloatArray(spec.audioFramesPerPicture * 2)
    val bitmap = Bitmap()
    try {
        bitmap.allocN32Pixels(spec.width, spec.height)
        for (i in 0 until spec.warmupPictures + spec.pictures) {
            val shown = sink.playbackFrame()
            advanceTimeBy((shown * MILLIS_PER_SECOND / VIDEO_SAMPLE_RATE - currentTime).coerceAtLeast(0))
            runCurrent()
            val keep = i >= spec.warmupPictures
            val nanos = i * NANOS_PER_SECOND / spec.fps
            val bgra = painter.paint(nanos, i - spec.warmupPictures, if (keep) bitmap else null)
            if (bgra != null) onPicture(bgra, i - spec.warmupPictures, shown)
            sink.pull(block, spec.audioFramesPerPicture)
            onAudio(block, spec.audioFramesPerPicture)
        }
    } finally {
        bitmap.close()
    }
}

private fun ffmpeg(vararg args: String): Process = try {
    ProcessBuilder("ffmpeg", "-y", "-v", "error", *args)
        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start()
} catch (e: IOException) {
    throw IllegalStateException("ffmpeg is not on the PATH", e)
}

/** Draws the pictures of one render. */
private interface Painter : Closeable {
    /**
     * Draws the frame at [nanos], the [kept]th picture after the warm-up (negative within it); its BGRA bytes when
     * [into] is given, else null (a warm-up frame).
     */
    fun paint(nanos: Long, kept: Int, into: Bitmap?): ByteArray?
}

/** The flat scene, as the app's window draws it. */
private class FlatPainter(spec: VideoSpec, engine: AmbientEngine) : Painter {
    private val scene = ImageComposeScene(spec.width, spec.height, Density(1f)) {
        CompositionLocalProvider(LocalSceneLight provides Brightness.light(spec.brightness)) {
            AmbientScene(engine, Modifier.fillMaxSize())
        }
    }

    override fun paint(nanos: Long, kept: Int, into: Bitmap?): ByteArray? = scene.render(nanos).use { image ->
        if (into == null) return@use null
        check(image.readPixels(into)) { "could not read the picture at $nanos ns" }
        checkNotNull(into.readPixels())
    }

    override fun close() = scene.close()
}

/**
 * The session's spatial view, as a headset's eye on the anchor sees it: [SpatialMesh]'s triangles, the ones the
 * Android XR view uploads, through [PinholeView] onto the frame's own field color, added as the headset and AR
 * passes add them. The camera turns once every [TURN_SECONDS].
 */
private class SpatialPainter(private val spec: VideoSpec, engine: AmbientEngine) : Painter {
    private val source = SpatialSource(engine) { Brightness.light(spec.brightness) }
    private val view = PinholeView(spec.width, spec.height)
    private var mesh = SpatialMesh(INITIAL_SPRITES, INITIAL_LINES, INITIAL_RINGS)
    private val paint = Paint().apply {
        color = WHITE
        blendMode = BlendMode.PLUS
    }
    private var canvas: Canvas? = null
    private var target: Bitmap? = null

    override fun paint(nanos: Long, kept: Int, into: Bitmap?): ByteArray? {
        val frame = source.frame(nanos)
        if (into == null) return null
        fit(frame)
        view.look(frame, mesh, -FULL_TURN_DEGREES * kept / spec.fps / TURN_SECONDS)
        val c = canvasOn(into)
        c.clear(argb(frame.background))
        if (view.vertexCount > 0) {
            c.drawVertices(VertexMode.TRIANGLES, view.positions, view.colors, null, null, BlendMode.MODULATE, paint)
        }
        return checkNotNull(into.readPixels())
    }

    /** Grows the mesh until it holds every sprite, line and ring of [frame]. */
    private fun fit(frame: SpatialFrame) {
        val sprites = capacityFor(frame.spriteCount, mesh.spriteCapacity)
        val lines = capacityFor(frame.lineVertexCount / 2, mesh.lineCapacity)
        val rings = capacityFor(frame.ringCount, mesh.ringCapacity)
        if (sprites != mesh.spriteCapacity || lines != mesh.lineCapacity || rings != mesh.ringCapacity) {
            mesh = SpatialMesh(sprites, lines, rings)
        }
    }

    private fun capacityFor(needed: Int, now: Int): Int {
        var c = now
        while (c < needed) c *= 2
        return c
    }

    private fun canvasOn(bitmap: Bitmap): Canvas {
        if (target !== bitmap) {
            canvas?.close()
            canvas = Canvas(bitmap)
            target = bitmap
        }
        return checkNotNull(canvas)
    }

    private fun argb(rgb: FloatArray): Int = OPAQUE or (channel(rgb[0]) shl RED_SHIFT) or
        (channel(rgb[1]) shl GREEN_SHIFT) or channel(rgb[2])

    private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * BYTE_MAX + HALF).toInt()

    override fun close() {
        canvas?.close()
        paint.close()
        source.close()
    }

    private companion object {
        const val INITIAL_SPRITES = 1024
        const val INITIAL_LINES = 1024
        const val INITIAL_RINGS = 256
        const val WHITE = -1
        const val OPAQUE = -0x1000000
        const val RED_SHIFT = 16
        const val GREEN_SHIFT = 8
        const val BYTE_MAX = 255f
        const val HALF = 0.5f
    }
}

/** Streams [spec]'s pictures into [encoder] and its audio into [wav]; the picture count. */
private fun encodePictures(spec: VideoSpec, encoder: Process, wav: File): Int {
    var pictures = 0
    try {
        WavStream(wav, VIDEO_SAMPLE_RATE).use { audio ->
            encoder.outputStream.buffered().use { video ->
                renderFrames(spec, onAudio = audio::write) { bgra, _, _ ->
                    video.write(bgra)
                    pictures++
                }
            }
        }
    } catch (e: IOException) {
        throw IllegalStateException("ffmpeg stopped while encoding (exit ${encoder.waitFor()})", e)
    }
    return pictures
}

/** Renders [spec] to [out] as H.264 and AAC through ffmpeg, which must be on the PATH. Returns the picture count. */
fun renderVideo(spec: VideoSpec, out: String): Int {
    val wav = File("$out.wav")
    val silent = File("$out.video.mp4")
    val encoder = ffmpeg(
        "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${spec.width}x${spec.height}", "-r", spec.fps.toString(),
        "-i", "-", "-vf", EVEN_CROP, "-c:v", "libx264", "-preset", "slow", "-crf", "22", "-pix_fmt", "yuv420p",
        silent.path,
    )
    val pictures: Int
    try {
        pictures = encodePictures(spec, encoder, wav)
        check(encoder.waitFor() == 0) { "ffmpeg failed encoding the pictures" }
        val mux = ffmpeg(
            "-i", silent.path, "-ss", spec.warmupSecondsExact.toString(), "-i", wav.path, "-map", "0:v", "-map", "1:a",
            "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest", "-movflags", "+faststart", out,
        )
        check(mux.waitFor() == 0) { "ffmpeg failed muxing the audio" }
    } finally {
        encoder.destroy()
        silent.delete()
        wav.delete()
    }
    return pictures
}

/** The canonical 44-byte header [wavBytes] writes, and where its two size fields sit. */
private const val WAV_HEADER = 44
private const val RIFF_SIZE_AT = 4L
private const val DATA_SIZE_AT = 40L
private const val RIFF_SIZE_HEADER_PART = 36
private const val PCM16_BYTES_PER_FRAME = 4

/** A 16-bit stereo WAV written block by block; [close] fills in the sizes. */
internal class WavStream(file: File, private val sampleRate: Int) : Closeable {
    private val raf = RandomAccessFile(file, "rw").also {
        it.setLength(0)
        it.write(wavBytes(FloatArray(0), sampleRate))
    }
    private var frames = 0L

    fun write(block: FloatArray, count: Int) {
        val bytes = wavBytes(if (count * 2 == block.size) block else block.copyOf(count * 2), sampleRate)
        raf.write(bytes, WAV_HEADER, count * PCM16_BYTES_PER_FRAME)
        frames += count
    }

    override fun close() {
        val data = frames * PCM16_BYTES_PER_FRAME
        raf.seek(RIFF_SIZE_AT)
        raf.write(littleEndian32(RIFF_SIZE_HEADER_PART + data))
        raf.seek(DATA_SIZE_AT)
        raf.write(littleEndian32(data))
        raf.close()
    }

    private fun littleEndian32(v: Long): ByteArray =
        ByteArray(Int.SIZE_BYTES) { (v ushr (Byte.SIZE_BITS * it)).toByte() }
}

private val VIDEO_FLAGS =
    setOf("nodes", "speed", "seed", "at", "warmup", "fps", "size", "brightness", "genre", "visual", "view")

/** The simulator's node limit. */
internal const val MAX_VIDEO_NODES = 200

/** The `--name value` flags of [all] (after the command word), and the words that are not flags. */
internal fun splitFlags(
    all: List<String>,
    allowed: Set<String> = VIDEO_FLAGS,
): Pair<Map<String, String>, List<String>> {
    val flags = HashMap<String, String>()
    val positional = ArrayList<String>()
    var i = 1
    while (i < all.size) {
        val a = all[i]
        if (a.startsWith("--")) {
            require(i + 1 < all.size) { "$a needs a value; $USAGE" }
            flags[a.removePrefix("--")] = all[i + 1]
            i += 2
        } else {
            positional += a
            i++
        }
    }
    val unknown = flags.keys - allowed
    require(unknown.isEmpty()) { "unknown flag --${unknown.first()}; $USAGE" }
    return flags to positional
}

internal fun Map<String, String>.number(name: String, default: Double): Double {
    val raw = this[name] ?: return default
    val v = raw.toDoubleOrNull()
    require(v != null && v.isFinite() && v >= 0.0) { "--$name must be a non-negative number: '$raw'" }
    return v
}

private fun Map<String, String>.size(): List<Int> {
    val size = (this["size"] ?: "${DEFAULT_WIDTH}x$DEFAULT_HEIGHT").split("x").map { it.toIntOrNull() ?: 0 }
    require(size.size == 2 && size.all { it > 0 }) { "--size takes WxH, like 1600x1075" }
    return size
}

/** `video <seconds> <out.mp4>` followed by `--name value` flags; see [USAGE]. */
internal fun parseVideoArgs(all: List<String>): Command.Video {
    val (flags, positional) = splitFlags(all)
    require(positional.size == 2) { USAGE }
    val seconds = positional[0].toDoubleOrNull()
    require(seconds != null && seconds > 0.0 && seconds.isFinite()) {
        "seconds must be a positive number: '${positional[0]}'"
    }
    val defaults = VideoSpec(seconds)
    val size = flags.size()
    val brightness = flags["brightness"]?.let { requireNotNull(parseBrightness(it)) { "--brightness is 0 to 100" } }
    val seed = flags["seed"]?.let { requireNotNull(it.toLongOrNull()) { "--seed must be an integer" } }
    val genre = parseGenreFlag(flags["genre"])
    val spec = defaults.copy(
        nodes = flags.number("nodes", defaults.nodes.toDouble()).toInt().coerceIn(0, MAX_VIDEO_NODES),
        speed = flags.number("speed", defaults.speed),
        seed = seed ?: defaults.seed,
        startEpochMs = startEpochMs(all, if ("at" in flags) all.indexOf("--at") else -1),
        fps = flags.number("fps", defaults.fps.toDouble()).toInt(),
        width = size[0],
        height = size[1],
        warmupSeconds = flags.number("warmup", defaults.warmupSeconds),
        brightness = brightness ?: defaults.brightness,
        genre = genre,
        visual = parseVisualFlag(flags["visual"], genre),
        view = parseViewFlag(flags["view"]),
    )
    require(spec.fps in 1..MAX_FPS && VIDEO_SAMPLE_RATE % spec.fps == 0) {
        "--fps must divide $VIDEO_SAMPLE_RATE and be at most $MAX_FPS"
    }
    require(spec.speed > 0.0) { "--speed must be above zero" }
    return Command.Video(spec, positional[1])
}

/** `--view flat|spatial`; flat when absent. */
private fun parseViewFlag(raw: String?): VideoView {
    if (raw == null) return VideoView.FLAT
    return VideoView.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: throw IllegalArgumentException("--view takes flat or spatial: '$raw'")
}
