package org.meshtastic.aether.tools

import org.meshtastic.aether.light.LightChoice
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

private const val DEFAULT_PORT = 4048
private const val DEFAULT_LEDS = 60
private const val DEFAULT_SECONDS = 10.0
private const val DEFAULT_WAIT = 60.0
private const val MAX_PORT = 65_535
private const val VIDEO_FPS = 30
private const val NANOS_PER_SECOND = 1_000_000_000L
private const val MILLIS_PER_SECOND = 1000
private const val POLL_MILLIS = 50L
private const val STRIP_PITCH = 9
private const val STRIP_MIN_WIDTH = 800
private const val STRIP_MAX_WIDTH = 3840
private const val STRIP_HEIGHT = 200
private const val RING_SIZE = 640
private const val RING_FRACTION = 0.38
private const val MATRIX_SPAN = 960
private const val MATRIX_MAX_CELL = 48
private const val MATRIX_MIN_CELL = 8
private const val LIVE_REFRESH_MILLIS = 33
private const val BYTE_MASK = 0xFF
private const val CHANNELS = 3
private const val HALF = 0.5
private const val DDP_USAGE = "usage: ddp [--port 4048] [--leds N] [--layout strip|ring|matrix WxH] " +
    "[--record out.mp4] [--png out.png] [--seconds S] [--wait S]"

/** How the LEDs are laid out in the picture, in strip order. */
sealed interface LedLayout {
    data object Strip : LedLayout

    data object Ring : LedLayout

    /** [width] LEDs a row, rows top to bottom, each running left to right. */
    data class Matrix(val width: Int, val height: Int) : LedLayout
}

/**
 * What `ddp` does: listens on [port] for a strip of [leds] LEDs drawn in [layout]. With [record] or [png] it runs
 * headless and stops [seconds] after the first frame, else it opens a window. It gives up if no frame comes within
 * [wait] seconds.
 */
data class DdpSpec(
    val port: Int = DEFAULT_PORT,
    val leds: Int = DEFAULT_LEDS,
    val layout: LedLayout = LedLayout.Strip,
    val record: String? = null,
    val png: String? = null,
    val seconds: Double? = null,
    val wait: Double = DEFAULT_WAIT,
) {
    val headless: Boolean get() = record != null || png != null
}

/** `ddp` followed by its flags; see [DDP_USAGE]. */
internal fun parseDdpArgs(all: List<String>): Command.Ddp {
    var spec = DdpSpec()
    var i = 1
    while (i < all.size) {
        val flag = all[i]
        spec = spec.withFlag(flag) {
            require(i + 1 < all.size) { "$flag needs a value; $DDP_USAGE" }
            i += 1
            all[i]
        }
        i++
    }
    val matrix = spec.layout as? LedLayout.Matrix ?: return Command.Ddp(spec)
    val cells = matrix.width * matrix.height
    require("--leds" !in all || spec.leds == cells) {
        "--leds ${spec.leds} does not match the ${matrix.width}x${matrix.height} matrix"
    }
    require(cells <= LightChoice.MAX_LEDS) { "a matrix holds at most ${LightChoice.MAX_LEDS} LEDs" }
    return Command.Ddp(spec.copy(leds = cells))
}

private fun DdpSpec.withFlag(flag: String, next: () -> String): DdpSpec = when (flag) {
    "--port" -> copy(port = next().toIntOrNull()?.takeIf { it in 0..MAX_PORT } ?: badFlag(flag))
    "--leds" -> copy(leds = next().toIntOrNull()?.takeIf { it in 1..LightChoice.MAX_LEDS } ?: badFlag(flag))
    "--record" -> copy(record = next())
    "--png" -> copy(png = next())
    "--seconds" -> copy(seconds = positive(flag, next()))
    "--wait" -> copy(wait = positive(flag, next()))
    "--layout" -> copy(layout = parseLayout(next(), next))
    else -> throw IllegalArgumentException("unknown ddp argument '$flag'; $DDP_USAGE")
}

private fun badFlag(flag: String): Nothing = throw IllegalArgumentException("bad value for $flag; $DDP_USAGE")

private fun positive(flag: String, raw: String): Double = raw.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
    ?: badFlag(flag)

private fun parseLayout(kind: String, size: () -> String): LedLayout = when (kind) {
    "strip" -> LedLayout.Strip

    "ring" -> LedLayout.Ring

    "matrix" -> {
        val raw = size()
        val cells = raw.split("x").map { it.toIntOrNull() ?: 0 }
        require(cells.size == 2 && cells.all { it > 0 }) { "--layout matrix takes WxH, like 16x8: '$raw'" }
        LedLayout.Matrix(cells[0], cells[1])
    }

    else -> throw IllegalArgumentException("--layout takes strip, ring or matrix WxH: '$kind'")
}

/**
 * Draws RGB pixels as lit LEDs behind a diffuser onto [image], the picture both the window and the files show. The
 * bytes are linear light (an LED's PWM duty), so each LED adds a small bright core and a wide soft halo to a linear
 * buffer, which is encoded to sRGB at the end: dim LEDs still read, and neighbors' halos mix.
 */
class LedPainter(layout: LedLayout, private val leds: Int) {
    private val xs = DoubleArray(leds)
    private val ys = DoubleArray(leds)
    private val spread: Double
    val image: BufferedImage
    private val linear: FloatArray
    private val haloSigma: Double
    private val reach: Int
    private val side: Int
    private val sprite: FloatArray

    init {
        val width: Int
        val height: Int
        when (layout) {
            LedLayout.Strip -> {
                width = (leds * STRIP_PITCH).coerceIn(STRIP_MIN_WIDTH, STRIP_MAX_WIDTH)
                height = STRIP_HEIGHT
                val pitch = width.toDouble() / leds
                spread = pitch
                for (i in 0 until leds) {
                    xs[i] = (i + HALF) * pitch
                    ys[i] = height * HALF
                }
            }

            LedLayout.Ring -> {
                width = RING_SIZE
                height = RING_SIZE
                val ring = RING_SIZE * RING_FRACTION
                spread = (2 * PI * ring / leds).coerceIn(MIN_SPREAD, MAX_SPREAD)
                for (i in 0 until leds) {
                    val angle = 2 * PI * i / leds - PI / 2
                    xs[i] = RING_SIZE * HALF + ring * cos(angle)
                    ys[i] = RING_SIZE * HALF + ring * sin(angle)
                }
            }

            is LedLayout.Matrix -> {
                val cell = (MATRIX_SPAN / maxOf(layout.width, layout.height)).coerceIn(MATRIX_MIN_CELL, MATRIX_MAX_CELL)
                width = layout.width * cell
                height = layout.height * cell
                spread = cell.toDouble()
                for (i in 0 until leds) {
                    xs[i] = (i % layout.width + HALF) * cell
                    ys[i] = (i / layout.width + HALF) * cell
                }
            }
        }
        image = BufferedImage(width and 1.inv(), height and 1.inv(), BufferedImage.TYPE_3BYTE_BGR)
        linear = FloatArray(image.width * image.height * CHANNELS)
        haloSigma = minOf(spread * HALO_SIGMA, MAX_HALO_SIGMA)
        reach = (haloSigma * HALO_REACH).toInt()
        side = 2 * reach + 1
        sprite = halo()
    }

    /** The picture's pixel bytes, blue-green-red, top row first: what ffmpeg reads as `bgr24`. */
    val raw: ByteArray get() = (image.raster.dataBuffer as DataBufferByte).data

    /** Draws the first [leds] pixels of [rgb] (red, green, blue, one byte each). */
    fun paint(rgb: ByteArray) {
        linear.fill(BACKGROUND_LINEAR)
        for (i in 0 until leds) {
            val r = TO_LINEAR[rgb[i * CHANNELS].toInt() and BYTE_MASK]
            val g = TO_LINEAR[rgb[i * CHANNELS + 1].toInt() and BYTE_MASK]
            val b = TO_LINEAR[rgb[i * CHANNELS + 2].toInt() and BYTE_MASK]
            addLed(xs[i], ys[i], r + UNLIT_LINEAR, g + UNLIT_LINEAR, b + UNLIT_LINEAR)
        }
        val out = raw
        for (px in 0 until image.width * image.height) {
            for (c in 0 until CHANNELS) {
                val v = linear[px * CHANNELS + c].coerceIn(0f, 1f)
                out[px * CHANNELS + CHANNELS - 1 - c] = FROM_LINEAR[(v * (FROM_LINEAR.size - 1)).toInt()]
            }
        }
    }

    private fun addLed(x: Double, y: Double, r: Float, g: Float, b: Float) {
        val cx = x.toInt()
        val cy = y.toInt()
        for (dy in -reach..reach) {
            val py = cy + dy
            if (py < 0 || py >= image.height) continue
            for (dx in -reach..reach) {
                val px = cx + dx
                if (px < 0 || px >= image.width) continue
                val w = sprite[(dy + reach) * side + dx + reach]
                val at = (py * image.width + px) * CHANNELS
                linear[at] += r * w
                linear[at + 1] += g * w
                linear[at + 2] += b * w
            }
        }
    }

    /** One LED's light as weights over the pixels around its center, the same for every LED of the picture. */
    private fun halo(): FloatArray {
        val core = spread * CORE_SIGMA
        val soft = haloSigma
        return FloatArray(side * side) {
            val dx = it % side - reach
            val dy = it / side - reach
            val d2 = (dx * dx + dy * dy).toDouble()
            (exp(-d2 / (2 * core * core)) + HALO_GAIN * exp(-d2 / (2 * soft * soft))).toFloat()
        }
    }

    private companion object {
        const val BACKGROUND_LINEAR = 0.0005f
        const val UNLIT_LINEAR = 0.004f
        const val CORE_SIGMA = 0.2
        const val HALO_SIGMA = 1.4
        const val HALO_REACH = 3.0
        const val MAX_HALO_SIGMA = 24.0
        const val HALO_GAIN = 0.5
        const val MIN_SPREAD = 4.0
        const val MAX_SPREAD = 40.0
        const val LUT_SIZE = 4096
        const val SRGB_LINEAR_CUT = 0.0031308
        const val SRGB_LINEAR_SLOPE = 12.92
        const val SRGB_SCALE = 1.055
        const val SRGB_OFFSET = 0.055
        const val SRGB_GAMMA = 2.4

        /** An LED byte as linear light: PWM duty is linear, so 255 is full output. */
        val TO_LINEAR = FloatArray(BYTE_MASK + 1) { it / BYTE_MASK.toFloat() }

        /** Linear light, quantized to [LUT_SIZE] steps, as an sRGB byte. */
        val FROM_LINEAR = ByteArray(LUT_SIZE) {
            val v = it / (LUT_SIZE - 1.0)
            val high = SRGB_SCALE * v.pow(1 / SRGB_GAMMA) - SRGB_OFFSET
            val e = if (v <= SRGB_LINEAR_CUT) v * SRGB_LINEAR_SLOPE else high
            (e * BYTE_MASK + HALF).toInt().coerceIn(0, BYTE_MASK).toByte()
        }
    }
}

/** What a headless run saw. */
data class DdpSummary(val frames: Long, val packets: Long, val seconds: Double, val unsupported: Long = 0) {
    val framesPerSecond: Double get() = if (seconds > 0.0) frames / seconds else 0.0
    val packetsPerFrame: Double get() = if (frames > 0) packets.toDouble() / frames else 0.0
}

fun formatDdpSummary(s: DdpSummary): String = "received ${s.frames} frames in ${"%.1f".format(s.seconds)} s " +
    "(${"%.1f".format(s.framesPerSecond)} frames/s, ${"%.2f".format(s.packetsPerFrame)} packets/frame)" +
    if (s.unsupported > 0) ", ${s.unsupported} packets of other data types ignored" else ""

/** Runs [spec]: a window, or a recording and picture; the summary of what was received, null for a window. */
fun runDdp(spec: DdpSpec): DdpSummary? {
    val latest = AtomicReference<ByteArray?>(null)
    val assembler = DdpFrameAssembler(spec.leds) { latest.set(it.copyOf()) }
    DdpListener(spec.port, assembler).use { listener ->
        System.err.println("listening for DDP on UDP port ${listener.port}, ${spec.leds} LEDs")
        val painter = LedPainter(spec.layout, spec.leds)
        return if (spec.headless) {
            runHeadless(spec, painter, latest, assembler)
        } else {
            runWindow(spec, painter, latest)
            null
        }
    }
}

private fun runHeadless(
    spec: DdpSpec,
    painter: LedPainter,
    latest: AtomicReference<ByteArray?>,
    assembler: DdpFrameAssembler,
): DdpSummary {
    val waitUntil = System.nanoTime() + (spec.wait * NANOS_PER_SECOND).toLong()
    while (latest.get() == null) {
        check(System.nanoTime() < waitUntil) { "no DDP frame arrived on port ${spec.port} within ${spec.wait} s" }
        Thread.sleep(POLL_MILLIS)
    }
    val encoder = spec.record?.let { startEncoder(painter, it) }
    val out = encoder?.outputStream?.buffered()
    val start = checkNotNull(assembler.firstFrameNanos)
    val total = ((spec.seconds ?: DEFAULT_SECONDS) * VIDEO_FPS).toLong().coerceAtLeast(1)
    var written = 0L
    try {
        while (written < total) {
            val due = ((System.nanoTime() - start) * VIDEO_FPS / NANOS_PER_SECOND + 1).coerceIn(written, total)
            if (due == written) {
                Thread.sleep(1)
                continue
            }
            painter.paint(checkNotNull(latest.get()))
            if (out != null) repeat((due - written).toInt()) { out.write(painter.raw) }
            written = due
        }
        out?.close()
        if (encoder != null) check(encoder.waitFor() == 0) { "ffmpeg failed encoding the frames" }
    } catch (e: IOException) {
        throw IllegalStateException("ffmpeg stopped while encoding (exit ${encoder?.waitFor()})", e)
    } finally {
        encoder?.destroy()
    }
    val elapsed = (System.nanoTime() - start).toDouble() / NANOS_PER_SECOND
    spec.png?.let { check(ImageIO.write(painter.image, "png", File(it))) { "could not write $it" } }
    return DdpSummary(assembler.frames, assembler.packets, elapsed, assembler.unsupported)
}

private fun startEncoder(painter: LedPainter, out: String): Process = ffmpeg(
    "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", "${painter.image.width}x${painter.image.height}",
    "-r", VIDEO_FPS.toString(), "-i", "-", "-c:v", "libx264", "-preset", "fast", "-crf", "20",
    "-pix_fmt", "yuv420p", out,
)

/**
 * Opens a small window drawing the latest frame. It never takes focus: the window cannot become focused, is not asked
 * to front and is not always on top, so a fullscreen app keeps the keyboard.
 */
private fun runWindow(spec: DdpSpec, painter: LedPainter, latest: AtomicReference<ByteArray?>) {
    val closed = CountDownLatch(1)
    SwingUtilities.invokeLater {
        val panel = object : JPanel() {
            override fun paintComponent(g: Graphics) {
                super.paintComponent(g)
                g.drawImage(painter.image, 0, 0, width, height, null)
            }
        }
        panel.preferredSize = Dimension(painter.image.width, painter.image.height)
        val frame = JFrame("Aether DDP :${spec.port}")
        frame.isAutoRequestFocus = false
        frame.focusableWindowState = false
        frame.defaultCloseOperation = JFrame.DO_NOTHING_ON_CLOSE
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) {
                frame.dispose()
                closed.countDown()
            }
        })
        frame.add(panel, BorderLayout.CENTER)
        frame.pack()
        var shown: ByteArray? = null
        Timer(LIVE_REFRESH_MILLIS) {
            val data = latest.get()
            if (data != null && data !== shown) {
                shown = data
                painter.paint(data)
                panel.repaint()
            }
        }.start()
        frame.isVisible = true
    }
    val seconds = spec.seconds
    if (seconds == null) {
        closed.await()
    } else {
        closed.await((seconds * MILLIS_PER_SECOND).toLong(), TimeUnit.MILLISECONDS)
    }
    SwingUtilities.invokeLater { Window.getWindows().forEach { it.dispose() } }
}
