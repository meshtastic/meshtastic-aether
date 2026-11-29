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

/** The context made inside the first gesture; the sink adopts it so audio is never created outside one. */
private var gestureContext: AudioContext? = null

/** The currently running sink's context, so a later user gesture can unlock it if it started suspended. */
private var activeContext: AudioContext? = null

/** Browsers keep the context suspended until a gesture; call this from a click or key handler. */
fun resumeAudioFromGesture() {
    val ctx = activeContext ?: gestureContext ?: newAudioContext().also { gestureContext = it }
    resumeContextQuietly(ctx)
}

/** Stereo for now: this platform's multichannel output comes in its own change, so [requested] is not yet used. */
actual fun createAudioSink(requested: ChannelLayout): AudioSink =
    WebAudioSink(gestureContext?.also { gestureContext = null } ?: newAudioContext())

class WebAudioSink internal constructor(private val ctx: AudioContext) : AudioSink {
    override val sampleRate: Int = ctx.sampleRate.toInt()

    private var timer = -1
    private var pump: BlockPump? = null
    private val floats = FloatArray(CHUNK_FRAMES * 2)
    private val scheduler = ChunkScheduler(sampleRate, CHUNK_FRAMES)

    override fun start(renderer: BlockRenderer) {
        if (timer >= 0) return
        activeContext = ctx
        resumeContextQuietly(ctx)
        pump = BlockPump(renderer)
        scheduler.begin(ctx.currentTime)
        timer = setIntervalJs({ fill() }, TICK_MS)
        fill()
    }

    private fun fill() {
        val p = pump ?: return
        while (scheduler.needsChunk(ctx.currentTime, AHEAD_SECONDS)) {
            p.renderFloat(floats, CHUNK_FRAMES)
            val buf = ctx.createBuffer(2, CHUNK_FRAMES, sampleRate.toDouble())
            val left = buf.getChannelData(0)
            val right = buf.getChannelData(1)
            for (i in 0 until CHUNK_FRAMES) {
                setSample(left, i, floats[i * 2])
                setSample(right, i, floats[i * 2 + 1])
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
