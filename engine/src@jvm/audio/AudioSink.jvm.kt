package org.meshtastic.aether.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

private const val LOOKAHEAD_MS = 250
private const val MILLIS_PER_SECOND = 1000
private const val STOP_JOIN_MILLIS = 1000L
private const val ZERO_WRITE_SLEEP_MILLIS = 5L
private const val PCM_BITS = 16
private val PREFERRED_RATES = intArrayOf(48_000, 44_100, 96_000, 32_000, 22_050)

/** First candidate the device accepts, else [fallback]; the rate is asked of the mixer, never assumed. */
internal fun negotiateSampleRate(candidates: IntArray, fallback: Int, supports: (Int) -> Boolean): Int =
    candidates.firstOrNull(supports) ?: fallback

private fun format(rate: Int, channels: Int = 2) = AudioFormat(rate.toFloat(), PCM_BITS, channels, true, false)

private fun supports(rate: Int, channels: Int) =
    AudioSystem.isLineSupported(DataLine.Info(SourceDataLine::class.java, format(rate, channels)))

/**
 * [requested] when the device takes it at [rate], else stereo: the line is asked, never assumed. A system mixer
 * (PipeWire, PulseAudio, Core Audio) may accept six or eight channels for a stereo device and fold them down itself.
 */
internal fun negotiateLayout(requested: ChannelLayout, rate: Int, supports: (Int, Int) -> Boolean): ChannelLayout =
    if (requested != ChannelLayout.Stereo && supports(rate, requested.channels)) requested else ChannelLayout.Stereo

actual fun createAudioSink(requested: ChannelLayout): AudioSink = JvmAudioSink(requested)

class JvmAudioSink(requested: ChannelLayout = ChannelLayout.Stereo) : AudioSink {
    override val sampleRate: Int = negotiateSampleRate(PREFERRED_RATES, fallback = 48_000) { supports(it, 2) }

    override val layout: ChannelLayout = negotiateLayout(requested, sampleRate, ::supports)

    @Volatile private var line: SourceDataLine? = null

    @Volatile private var running = false
    private var thread: Thread? = null

    @Synchronized
    override fun start(renderer: BlockRenderer) {
        if (running) return
        val fmt = format(sampleRate, layout.channels)
        val l = AudioSystem.getSourceDataLine(fmt)
        l.open(fmt, sampleRate * LOOKAHEAD_MS / MILLIS_PER_SECOND * fmt.frameSize)
        l.start()
        line = l
        running = true
        val pump = BlockPump(renderer, channels = layout.channels)
        val rec = ProcessRecorder.get(sampleRate, layout)
        val bytes = ByteArray(PUMP_BLOCK_FRAMES * fmt.frameSize)
        thread = Thread({
            while (running) {
                pump.renderPcm16Bytes(bytes, PUMP_BLOCK_FRAMES)
                rec?.offer(bytes, bytes.size)
                var offset = 0
                while (running && offset < bytes.size) {
                    val wrote = l.write(bytes, offset, bytes.size - offset)
                    offset = advanceWrite(offset, bytes.size, wrote)
                    if (offset == WRITE_FAILED) {
                        running = false
                        return@Thread
                    }
                    if (wrote == 0) {
                        if (!l.isOpen || !l.isRunning) {
                            running = false
                            return@Thread
                        }
                        try {
                            Thread.sleep(ZERO_WRITE_SLEEP_MILLIS)
                        } catch (_: InterruptedException) {
                            running = false
                            return@Thread
                        }
                    }
                }
            }
        }, "aether-audio").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    @Synchronized
    override fun stop() {
        running = false
        val l = line ?: return
        l.stop()
        l.flush()
        thread?.join(STOP_JOIN_MILLIS)
        thread = null
        l.close()
        line = null
    }

    override fun playbackFrame(): Long = line?.longFramePosition ?: 0L

    override fun playbackTimestamp(): FrameTime? = line?.let { FrameTime(it.longFramePosition, System.nanoTime()) }
}
