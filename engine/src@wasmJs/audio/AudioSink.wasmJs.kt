@file:OptIn(ExperimentalWasmJsInterop::class)

package org.meshtastic.aether.audio

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

private const val CHUNK_FRAMES = 4096
private const val AHEAD_SECONDS = 1.0
private const val TICK_MS = 100

external class AudioContext : JsAny {
    val currentTime: Double
    val sampleRate: Double
    val destination: JsAny
    fun createBuffer(channels: Int, length: Int, sampleRate: Double): AudioBuffer
    fun createBufferSource(): AudioBufferSourceNode
    fun resume(): JsAny
    fun close(): JsAny
}

external class AudioBuffer : JsAny {
    fun getChannelData(channel: Int): JsAny
}

external class AudioBufferSourceNode : JsAny {
    var buffer: AudioBuffer?
    fun connect(destination: JsAny): JsAny
    fun start(whenSeconds: Double)
}

@JsFun("() => new (globalThis.AudioContext || globalThis.webkitAudioContext)()")
private external fun newAudioContext(): AudioContext

@JsFun("(data, i, v) => { data[i] = v; }")
private external fun setSample(data: JsAny, i: Int, v: Float)

@JsFun("(f, ms) => setInterval(f, ms)")
private external fun setIntervalJs(f: () -> Unit, ms: Int): Int

@JsFun("(id) => clearInterval(id)")
private external fun clearIntervalJs(id: Int)

@JsFun("(ctx) => { const p = ctx.resume(); if (p && p.catch) p.catch(() => {}); }")
private external fun resumeContextQuietly(ctx: AudioContext)

@JsFun("(ctx) => { const p = ctx.close(); if (p && p.catch) p.catch(() => {}); }")
private external fun closeContextQuietly(ctx: AudioContext)

@JsFun("(ctx) => ctx.destination.maxChannelCount | 0")
private external fun maxChannelCount(ctx: AudioContext): Int

/**
 * Sets the destination to [channels] discrete channels, so each buffer channel reaches one device channel without the
 * browser's up- or down-mix. False when the browser refuses.
 */
@JsFun(
    "(ctx, n) => { try { const d = ctx.destination; d.channelCount = n; d.channelCountMode = 'explicit';" +
        " d.channelInterpretation = 'discrete'; return true; } catch (e) { return false; } }",
)
private external fun openDiscreteChannels(ctx: AudioContext, channels: Int): Boolean

/** The context made inside the first gesture; the sink adopts it so audio is never created outside one. */
private var gestureContext: AudioContext? = null

/** The currently running sink's context, so a later user gesture can unlock it if it started suspended. */
private var activeContext: AudioContext? = null

/** Browsers keep the context suspended until a gesture; call this from a click or key handler. */
fun resumeAudioFromGesture() {
    val ctx = activeContext ?: gestureContext ?: newAudioContext().also { gestureContext = it }
    resumeContextQuietly(ctx)
}

actual fun createAudioSink(requested: ChannelLayout): AudioSink =
    WebAudioSink(gestureContext?.also { gestureContext = null } ?: newAudioContext(), requested)

/**
 * Plays through Web Audio. A surround [requested] layout plays when the output device reports that many channels
 * (`destination.maxChannelCount`, which a browser on a stereo device reports as 2) and the destination takes them as
 * discrete channels; otherwise stereo.
 */
class WebAudioSink internal constructor(
    private val ctx: AudioContext,
    requested: ChannelLayout = ChannelLayout.Stereo,
) : AudioSink {
    override val sampleRate: Int = ctx.sampleRate.toInt()

    override val layout: ChannelLayout = negotiateLayout(requested, sampleRate) { _, channels ->
        maxChannelCount(ctx) >= channels && openDiscreteChannels(ctx, channels)
    }

    private val channels = layout.channels

    private var timer = -1
    private var pump: BlockPump? = null
    private val floats = FloatArray(CHUNK_FRAMES * channels)
    private val scheduler = ChunkScheduler(sampleRate, CHUNK_FRAMES)

    override fun start(renderer: BlockRenderer) {
        if (timer >= 0) return
        activeContext = ctx
        resumeContextQuietly(ctx)
        pump = BlockPump(renderer, channels = channels)
        scheduler.begin(ctx.currentTime)
        timer = setIntervalJs({ fill() }, TICK_MS)
        fill()
    }

    private fun fill() {
        val p = pump ?: return
        while (scheduler.needsChunk(ctx.currentTime, AHEAD_SECONDS)) {
            p.renderFloat(floats, CHUNK_FRAMES)
            val buf = ctx.createBuffer(channels, CHUNK_FRAMES, sampleRate.toDouble())
            for (c in 0 until channels) {
                val data = buf.getChannelData(c)
                for (i in 0 until CHUNK_FRAMES) setSample(data, i, floats[i * channels + c])
            }
            val src = ctx.createBufferSource()
            src.buffer = buf
            src.connect(ctx.destination)
            src.start(scheduler.claim(ctx.currentTime))
        }
    }

    override fun stop() {
        if (timer >= 0) clearIntervalJs(timer)
        timer = -1
        pump = null
        if (activeContext === ctx) activeContext = null
        closeContextQuietly(ctx)
    }

    override fun playbackFrame(): Long = if (timer < 0) 0L else scheduler.playedFrames(ctx.currentTime)
}
