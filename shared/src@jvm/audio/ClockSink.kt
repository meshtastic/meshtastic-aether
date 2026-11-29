package org.meshtastic.aether.audio

import java.util.concurrent.locks.LockSupport

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val MILLIS_PER_SECOND = 1000
private const val DEFAULT_RATE = 48_000
private const val DEFAULT_AHEAD_MILLIS = 250
private const val STOP_JOIN_MILLIS = 1000L

/**
 * A sink with no sound card: the playback frame is the monotonic clock [nanos] counted in frames since [start], and a
 * thread keeps the renderer [aheadMillis] in front of it, as a real sink's buffer would, throwing the blocks away. It
 * keeps the engine's clock for an output that is not the speaker, such as MIDI with no window and no audio device,
 * or a network stream: [tap] sees each block as it is rendered, interleaved in [layout]'s channels, before it is
 * reused.
 * Tests pass a fake [nanos] and [ownThread] false, and call [fill] themselves.
 */
class ClockSink(
    override val sampleRate: Int = DEFAULT_RATE,
    aheadMillis: Int = DEFAULT_AHEAD_MILLIS,
    private val nanos: () -> Long = System::nanoTime,
    private val ownThread: Boolean = true,
    private val tap: ((block: FloatArray, frames: Int) -> Unit)? = null,
    override val layout: ChannelLayout = ChannelLayout.Stereo,
) : AudioSink {
    private val aheadFrames = aheadMillis.toLong() * sampleRate / MILLIS_PER_SECOND
    private val block = FloatArray(PUMP_BLOCK_FRAMES * layout.channels)
    private val blockNanos = PUMP_BLOCK_FRAMES * NANOS_PER_SECOND / sampleRate

    @Volatile private var startNanos = 0L

    @Volatile private var running = false
    private var renderer: BlockRenderer? = null
    private var renderedFrames = 0L
    private var thread: Thread? = null

    @Synchronized
    override fun start(renderer: BlockRenderer) {
        if (running) return
        this.renderer = renderer
        renderedFrames = 0L
        startNanos = nanos()
        running = true
        if (!ownThread) return
        thread = Thread({
            while (running) {
                fill()
                LockSupport.parkNanos(blockNanos / 2)
            }
        }, "aether-clock").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    /** Renders whole blocks until the renderer is [aheadFrames] past the playback frame; the clock thread calls it. */
    internal fun fill() {
        val r = renderer ?: return
        val target = playbackFrame() + aheadFrames
        while (renderedFrames < target) {
            r.render(block, PUMP_BLOCK_FRAMES)
            tap?.invoke(block, PUMP_BLOCK_FRAMES)
            renderedFrames += PUMP_BLOCK_FRAMES
        }
    }

    @Synchronized
    override fun stop() {
        if (!running) return
        running = false
        thread?.join(STOP_JOIN_MILLIS)
        thread = null
        renderer = null
    }

    override fun playbackFrame(): Long = if (running) frameAt(nanos()) else 0L

    override fun playbackTimestamp(): FrameTime? {
        if (!running) return null
        val t = nanos()
        return FrameTime(frameAt(t), t)
    }

    /** Whole seconds and the remainder apart, so a week of nanoseconds times the rate never overflows a Long. */
    private fun frameAt(t: Long): Long {
        val elapsed = (t - startNanos).coerceAtLeast(0L)
        return elapsed / NANOS_PER_SECOND * sampleRate + elapsed % NANOS_PER_SECOND * sampleRate / NANOS_PER_SECOND
    }
}
