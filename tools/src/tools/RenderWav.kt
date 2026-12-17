package org.meshtastic.aether.tools

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.aether.Genres
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.SimulatedMeshSource
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.synth.wavBytes
import org.meshtastic.aether.synth.wavHeader
import org.meshtastic.aether.synth.wavHeaderBytes
import java.io.BufferedInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.system.exitProcess

enum class Density(val nodes: Int, val speed: Double) {
    Silent(nodes = 0, speed = 1.0),
    Sparse(nodes = 6, speed = 1.0),
    Busy(nodes = 150, speed = 30.0),
}

sealed interface Command {
    data class Render(
        val density: Density,
        val hours: Double,
        val out: String,
        val seed: Long,
        val startEpochMs: Long = START_EPOCH_MS,
        val genre: MusicGenre = Genres.default,
        val layout: ChannelLayout = ChannelLayout.Stereo,
        val pins: ParamPins = ParamPins.NONE,
    ) : Command

    data class Analyze(val wav: String) : Command

    data class Video(val spec: VideoSpec, val out: String) : Command

    data class Midi(val spec: MidiSpec, val out: String) : Command

    data class Ddp(val spec: DdpSpec) : Command
}

const val USAGE = "usage: RenderWav <silent|sparse|busy> <hours> <outPath> [seed] [--at <UTC instant>] " +
    "[--tune key=value,...] " +
    "[--genre <id>] [--channels 2.0|5.1|7.1]  |  RenderWav analyze <wav>  |  " +
    "RenderWav video <seconds> <out.mp4> [--nodes N] [--speed X] " +
    "[--seed N] [--at <UTC instant>] [--warmup S] [--fps N] [--size WxH] [--brightness 0-100] " +
    "[--genre <id>] [--visual <id>] [--view flat|spatial]  |  " +
    "RenderWav midi <seconds> <out.mid> [--nodes N] [--speed X] [--seed N] " +
    "[--at <UTC instant>] " +
    "[--range 48|2] [--layout one|two, where two needs an output per track] [--allowance S] [--genre <id>]  |  " +
    "RenderWav ddp [--port 4048] [--leds N] [--layout strip|ring|matrix WxH] [--record out.mp4] [--png out.png] " +
    "[--seconds S] [--wait S]"

private const val AT_FLAG = "--at"
private const val GENRE_FLAG = "--genre"
private const val CHANNELS_FLAG = "--channels"
private const val TUNE_FLAG = "--tune"

/** A render takes density, hours and the output path; an optional seed follows them. */
private const val RENDER_ARGS = 3
private const val DEFAULT_SEED = 1L

/** The `--at` instant as epoch milliseconds, or the fixed Wednesday evening start when the flag is absent. */
internal fun startEpochMs(all: List<String>, at: Int): Long {
    if (at < 0) return START_EPOCH_MS
    val value = all.getOrNull(at + 1)
    require(value != null) { "$AT_FLAG needs an instant; $USAGE" }
    return try {
        java.time.Instant.parse(value).toEpochMilli()
    } catch (e: java.time.format.DateTimeParseException) {
        throw IllegalArgumentException("$AT_FLAG takes a UTC instant like 2026-11-29T23:00:00Z: '$value'", e)
    }
}

/**
 * The command [all] names. Every render takes `--tune key=value[,key=value]`, repeatable, which holds Debug Panel
 * parameters at a value for the whole render as the app's flag does.
 */
fun parseArgs(all: List<String>): Command {
    val tuneAt = all.indices.filter { all[it] == TUNE_FLAG }
    val tuneValues = tuneAt.map { requireNotNull(all.getOrNull(it + 1)) { "$TUNE_FLAG needs key=value; $USAGE" } }
    val pins = ParamPins.parse(tuneValues).getOrElse {
        throw IllegalArgumentException("$TUNE_FLAG: ${it.message}; ${ParamPins.usage()}", it)
    }
    val skip = tuneAt.flatMap { listOf(it, it + 1) }.toSet()
    val rest = all.filterIndexed { i, _ -> i !in skip }
    return when (val cmd = parseCommand(rest)) {
        is Command.Render -> cmd.copy(pins = pins)

        is Command.Video -> cmd.copy(spec = cmd.spec.copy(pins = pins))

        is Command.Midi -> cmd.copy(spec = cmd.spec.copy(pins = pins))

        is Command.Analyze -> {
            require(tuneAt.isEmpty()) { "$TUNE_FLAG does not apply to analyze; $USAGE" }
            cmd
        }

        is Command.Ddp -> {
            require(tuneAt.isEmpty()) { "$TUNE_FLAG does not apply to ddp; $USAGE" }
            cmd
        }
    }
}

private fun parseCommand(all: List<String>): Command = when (all.firstOrNull()) {
    "video" -> parseVideoArgs(all)
    "midi" -> parseMidiArgs(all)
    "ddp" -> parseDdpArgs(all)
    else -> parseRenderOrAnalyze(all)
}

private fun parseRenderOrAnalyze(all: List<String>): Command {
    require(all.isNotEmpty()) { USAGE }
    val at = all.indexOf(AT_FLAG)
    val startEpochMs = startEpochMs(all, at)
    val genreAt = all.indexOf(GENRE_FLAG)
    val genreValue = if (genreAt >= 0) {
        requireNotNull(all.getOrNull(genreAt + 1)) { "$GENRE_FLAG needs a genre id (${Genres.idList()}); $USAGE" }
    } else {
        null
    }
    val genre = parseGenreFlag(genreValue)
    val channelsAt = all.indexOf(CHANNELS_FLAG)
    val layout = parseChannelsFlag(if (channelsAt >= 0) all.getOrNull(channelsAt + 1) ?: "" else null)
    val skip = listOf(at, genreAt, channelsAt).filter { it >= 0 }.flatMap { listOf(it, it + 1) }.toSet()
    val args = all.filterIndexed { i, _ -> i !in skip }
    require(args.isNotEmpty()) { USAGE }
    if (args[0] == "analyze") {
        require(args.size == 2 && at < 0 && genreAt < 0 && channelsAt < 0) { USAGE }
        return Command.Analyze(args[1])
    }
    require(args.size in RENDER_ARGS..RENDER_ARGS + 1) { USAGE }
    val density = Density.entries.firstOrNull { it.name.equals(args[0], ignoreCase = true) }
        ?: throw IllegalArgumentException("unknown density '${args[0]}'; $USAGE")
    val hours = args[1].toDoubleOrNull()
    require(hours != null && hours > 0.0 && hours.isFinite()) { "hours must be a positive number: '${args[1]}'" }
    val seedArg = args.getOrNull(RENDER_ARGS)
    val seed = if (seedArg != null) {
        seedArg.toLongOrNull() ?: throw IllegalArgumentException("seed must be an integer: '$seedArg'")
    } else {
        DEFAULT_SEED
    }
    return Command.Render(density, hours, args[2], seed, startEpochMs, genre, layout)
}

/** The offline render's sample rate. */
internal const val RENDER_SAMPLE_RATE = 48_000
private const val STEREO = 2
internal const val START_EPOCH_MS = 1_795_636_800_000L // 2026-11-25T20:00:00Z, a Wednesday evening

private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_DAY = 86_400_000L
internal const val SECONDS_PER_HOUR = 3600.0
private const val NANOS_PER_SECOND = 1e9
private const val DAYS_PER_WEEK = 7L

/** Day 0 of the epoch was a Thursday, three days past Monday in the Monday = 1 week. */
private const val EPOCH_DAYS_PAST_MONDAY = 3L

internal fun momentAt(epochMs: Long): LocalMoment {
    val days = Math.floorDiv(epochMs, MILLIS_PER_DAY)
    val inDay = Math.floorMod(epochMs, MILLIS_PER_DAY)
    return LocalMoment(
        dayOfWeek = Math.floorMod(days + EPOCH_DAYS_PAST_MONDAY, DAYS_PER_WEEK).toInt() + 1,
        minuteOfDay = (inDay / MILLIS_PER_MINUTE).toInt(),
        epochMillis = epochMs,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun generateEvents(
    nodes: Int,
    speed: Double,
    seed: Long,
    durationMs: Long,
    startEpochMs: Long = START_EPOCH_MS,
): List<MeshEvent> {
    if (nodes == 0) return emptyList()
    val out = ArrayList<MeshEvent>()
    runTest(timeout = kotlin.time.Duration.INFINITE) {
        val src = SimulatedMeshSource(seed, nodes, speed) { startEpochMs + currentTime }
        val flow: Flow<MeshEvent> = src.events
        withTimeoutOrNull(durationMs) { flow.collect { out += it } }
    }
    return out
}

class RenderSummary(val frames: Long, val events: Int, val notes: Long, val nonFinite: Long, val clipped: Long)

// The canonical 44-byte RIFF/WAVE header that wavBytes writes: 16-bit little-endian stereo PCM.
private const val WAV_HEADER_BYTES = 44
private const val WAVE_TAG_OFFSET = 8
private const val TAG_LENGTH = 4
private const val FORMAT_OFFSET = 20
private const val CHANNELS_OFFSET = 22
private const val SAMPLE_RATE_OFFSET = 24
private const val BITS_OFFSET = 34

/** A RIFF size is 32 bits; a longer render keeps its samples and caps the header there. */
private const val MAX_DATA_BYTES = Int.MAX_VALUE.toLong() - 128
private const val PCM_FORMAT = 1
private const val BITS_PER_SAMPLE = 16
private const val BYTES_PER_SAMPLE = 2
private const val BYTES_PER_FRAME = BYTES_PER_SAMPLE * STEREO
private const val PCM16_FULL_SCALE = 32767f
private const val READ_BUFFER_BYTES = 1 shl 20
private const val DEFAULT_WINDOW_SECONDS = 300

/** Counts the samples a render must never produce: non-finite ones, and finite ones at or past [CLIP_LEVEL]. */
private class SampleHealth {
    var nonFinite = 0L
    var clipped = 0L

    fun check(x: Float) {
        if (x.isNaN() || x.isInfinite()) {
            nonFinite++
        } else if (kotlin.math.abs(x) >= CLIP_LEVEL) {
            clipped++
        }
    }
}

/** Appends samples to the WAV data chunk, converting and writing one second of audio at a time. */
private class PcmChunkWriter(private val raf: RandomAccessFile, private val layout: ChannelLayout) {
    private val chunk = FloatArray(RENDER_SAMPLE_RATE * layout.channels)
    private val headerBytes = wavHeaderBytes(layout)
    private var fill = 0

    fun add(x: Float) {
        chunk[fill++] = x
        if (fill == chunk.size) {
            raf.write(wavBytes(chunk, RENDER_SAMPLE_RATE, layout), headerBytes, chunk.size * BYTES_PER_SAMPLE)
            fill = 0
        }
    }

    fun flush() {
        if (fill > 0) {
            raf.write(wavBytes(chunk.copyOf(fill), RENDER_SAMPLE_RATE, layout), headerBytes, fill * BYTES_PER_SAMPLE)
        }
    }
}

fun render(cmd: Command.Render): RenderSummary {
    val frames = (cmd.hours * SECONDS_PER_HOUR * RENDER_SAMPLE_RATE).toLong()
    val channels = cmd.layout.channels
    val health = SampleHealth()
    var counts: Pair<Int, Long>
    RandomAccessFile(cmd.out, "rw").use { raf ->
        raf.setLength(0)
        raf.write(wavHeader(0, RENDER_SAMPLE_RATE, cmd.layout))
        val writer = PcmChunkWriter(raf, cmd.layout)
        counts = renderStream(cmd) { buf, n ->
            for (i in 0 until n * channels) {
                health.check(buf[i])
                writer.add(buf[i])
            }
        }
        writer.flush()
        val dataBytes = (frames * channels * BYTES_PER_SAMPLE).coerceAtMost(MAX_DATA_BYTES).toInt()
        raf.seek(0)
        raf.write(wavHeader(dataBytes, RENDER_SAMPLE_RATE, cmd.layout))
    }
    return RenderSummary(frames, counts.first, counts.second, health.nonFinite, health.clipped)
}

private fun ByteArray.u8(offset: Int): Int = this[offset].toUByte().toInt()

/** Reads a 16-bit stereo PCM WAV written by [wavBytes] and returns per-window stats. */
fun analyzeWav(path: String, windowSec: Int = DEFAULT_WINDOW_SECONDS): List<WindowStats> {
    BufferedInputStream(File(path).inputStream(), READ_BUFFER_BYTES).use { ins ->
        val head = ins.readNBytes(WAV_HEADER_BYTES)
        require(
            head.size == WAV_HEADER_BYTES &&
                String(head, 0, TAG_LENGTH) == "RIFF" &&
                String(head, WAVE_TAG_OFFSET, TAG_LENGTH) == "WAVE",
        ) { "not a WAV: $path" }
        fun u16(o: Int) = head.u8(o) or (head.u8(o + 1) shl Byte.SIZE_BITS)
        fun u32(o: Int) = u16(o).toLong() or (u16(o + 2).toLong() shl Short.SIZE_BITS)
        require(
            u16(FORMAT_OFFSET) == PCM_FORMAT && u16(CHANNELS_OFFSET) == STEREO && u16(BITS_OFFSET) == BITS_PER_SAMPLE,
        ) { "expected 16-bit stereo PCM" }
        val rate = u32(SAMPLE_RATE_OFFSET).toInt()
        val an = WindowAnalyzer(rate, windowSec.toLong() * rate)
        val bytes = ByteArray(rate * BYTES_PER_FRAME)
        val floats = FloatArray(rate * STEREO)
        while (true) {
            val got = ins.readNBytes(bytes, 0, bytes.size) / BYTES_PER_FRAME
            if (got == 0) break
            for (i in 0 until got * STEREO) {
                val lo = bytes.u8(BYTES_PER_SAMPLE * i)
                val hi = bytes[BYTES_PER_SAMPLE * i + 1].toInt() // signed: carries the sample's sign
                floats[i] = (lo or (hi shl Byte.SIZE_BITS)) / PCM16_FULL_SCALE
            }
            an.push(floats, got)
        }
        return an.finish()
    }
}

fun main(args: Array<String>) {
    val cmd = try {
        parseArgs(args.toList())
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
    }
    when (cmd) {
        is Command.Render -> {
            val t0 = System.nanoTime()
            val s = render(cmd)
            val secs = (System.nanoTime() - t0) / NANOS_PER_SECOND
            println(
                "rendered ${cmd.density} ${s.frames / RENDER_SAMPLE_RATE} s audio in ${"%.1f".format(secs)} s: " +
                    "events=${s.events} notes=${s.notes} nonFinite=${s.nonFinite} clipped=${s.clipped} -> ${cmd.out}",
            )
        }

        is Command.Analyze -> print(formatStats(analyzeWav(cmd.wav)))

        is Command.Video -> {
            val t0 = System.nanoTime()
            val pictures = renderVideo(cmd.spec, cmd.out)
            val secs = (System.nanoTime() - t0) / NANOS_PER_SECOND
            println("rendered $pictures pictures in ${"%.1f".format(secs)} s -> ${cmd.out}")
        }

        is Command.Ddp -> try {
            runDdp(cmd.spec)?.let { println(formatDdpSummary(it)) }
        } catch (e: IllegalStateException) {
            System.err.println(e.message)
            exitProcess(1)
        }

        is Command.Midi -> {
            val r = renderMidi(cmd.spec)
            java.io.File(cmd.out).writeBytes(r.bytes)
            println("${formatMidiStats(r.stats)} -> ${cmd.out}")
        }
    }
}
