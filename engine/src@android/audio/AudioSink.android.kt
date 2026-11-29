package org.meshtastic.aether.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import org.meshtastic.aether.log.Log

private const val TAG = "audio"
private const val LOOKAHEAD_MS = 250
private const val RECOVER_WAIT_MS = 200L
private const val STOP_JOIN_MS = 1000L

actual fun createAudioSink(requested: ChannelLayout): AudioSink = AndroidAudioSink(requested)

/** The app's context, set by the host before the first session, so the sink can ask where audio is going. */
object AndroidAudioRoute {
    @Volatile var context: Context? = null
}

private val MEDIA_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
    .build()

/** The AudioTrack channel mask for [layout]; Android interleaves by mask bit, which is the extensible WAV order. */
private fun channelMask(layout: ChannelLayout): Int = when (layout) {
    ChannelLayout.Stereo -> AudioFormat.CHANNEL_OUT_STEREO
    ChannelLayout.Surround51 -> AudioFormat.CHANNEL_OUT_5POINT1
    ChannelLayout.Surround71 -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
}

private fun floatFormat(rate: Int, mask: Int): AudioFormat = AudioFormat.Builder()
    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
    .setSampleRate(rate)
    .setChannelMask(mask)
    .build()

/** Outputs that carry surround to a receiver or a multichannel interface: HDMI (ARC and eARC) and USB audio. */
private val MULTICHANNEL_TYPES = buildSet {
    add(AudioDeviceInfo.TYPE_HDMI)
    add(AudioDeviceInfo.TYPE_HDMI_ARC)
    add(AudioDeviceInfo.TYPE_USB_DEVICE)
    add(AudioDeviceInfo.TYPE_USB_HEADSET)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_HDMI_EARC)
}

private val PCM_ENCODINGS = setOf(
    AudioFormat.ENCODING_PCM_8BIT,
    AudioFormat.ENCODING_PCM_16BIT,
    AudioFormat.ENCODING_PCM_24BIT_PACKED,
    AudioFormat.ENCODING_PCM_32BIT,
    AudioFormat.ENCODING_PCM_FLOAT,
)

/**
 * Whether [layout] reaches the listener as surround rather than as Android's own fold-down to stereo, asked on
 * Android 13 and later only: the spatializer would render it (head-tracked on supported earbuds), or the output media
 * is routed to is an HDMI or USB device with a PCM profile of that many channels. An empty mask list is a device that
 * takes any count. Older versions, and a sink with no context to ask, play stereo.
 */
private fun takesLayout(layout: ChannelLayout, rate: Int): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    val manager = AndroidAudioRoute.context?.getSystemService(AudioManager::class.java) ?: return false
    val spatializer = manager.spatializer
    val spatial = spatializer.isAvailable && spatializer.isEnabled
    if (spatial && spatializer.canBeSpatialized(MEDIA_ATTRIBUTES, floatFormat(rate, channelMask(layout)))) return true
    val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    return manager.getDevicesForAttributes(MEDIA_ATTRIBUTES).any { routed ->
        outputs.any { d ->
            // A PCM profile, not only a compressed one such as AC3 over ARC, since the track sends PCM.
            d.type == routed.type && d.address == routed.address && d.type in MULTICHANNEL_TYPES &&
                d.audioProfiles.any { p ->
                    p.format in PCM_ENCODINGS &&
                        (p.channelMasks.isEmpty() || p.channelMasks.any { Integer.bitCount(it) >= layout.channels })
                }
        }
    }
}

class AndroidAudioSink(requested: ChannelLayout = ChannelLayout.Stereo) : AudioSink {
    override val sampleRate: Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: 48_000

    override val layout: ChannelLayout =
        negotiateLayout(requested, sampleRate) { rate, _ -> takesLayout(requested, rate) }.also {
            if (it != requested) Log.i(TAG, "${requested.label} not available on this output; playing stereo")
        }

    private val mask = channelMask(layout)

    private val lifecycleLock = Any()
    private val clockLock = Any()

    @Volatile private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private var counter = WrapSafeFrameCounter()
    private var baseFrames = 0L

    override fun start(renderer: BlockRenderer) = synchronized(lifecycleLock) {
        if (running) return@synchronized
        val t = openTrack() ?: return@synchronized
        synchronized(clockLock) {
            counter = WrapSafeFrameCounter()
            baseFrames = 0L
        }
        track = t
        running = true
        t.play()
        val pump = BlockPump(renderer, channels = layout.channels)
        val buf = FloatArray(PUMP_BLOCK_FRAMES * layout.channels)
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var current = t
            while (running) {
                pump.renderFloat(buf, PUMP_BLOCK_FRAMES)
                var offset = 0
                while (running && offset < buf.size) {
                    val wrote = current.write(buf, offset, buf.size - offset, AudioTrack.WRITE_BLOCKING)
                    offset = advanceWrite(offset, buf.size, wrote)
                    if (offset == WRITE_FAILED) {
                        if (wrote == AudioTrack.ERROR_DEAD_OBJECT && running) {
                            current = recoverTrack(current) ?: run {
                                running = false
                                return@Thread
                            }
                            break
                        }
                        running = false
                        return@Thread
                    }
                }
            }
        }, "aether-audio").apply { isDaemon = true; start() }
    }

    private fun openTrack(): AudioTrack? {
        val minBytes = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBytes <= 0) {
            Log.e(TAG, "AudioTrack.getMinBufferSize failed ($minBytes) for $sampleRate Hz")
            return null
        }
        val wantBytes = sampleRate * LOOKAHEAD_MS / 1000 * layout.channels * Float.SIZE_BYTES
        val t = AudioTrack.Builder()
            .setAudioAttributes(MEDIA_ATTRIBUTES)
            .setAudioFormat(floatFormat(sampleRate, mask))
            .setBufferSizeInBytes(maxOf(minBytes, wantBytes))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            Log.e(TAG, "AudioTrack failed to initialize (state=${t.state})")
            t.release()
            return null
        }
        return t
    }

    /** Rebuilds a dead AudioTrack after a route change or audioserver restart while preserving frame continuity. */
    private fun recoverTrack(dead: AudioTrack): AudioTrack? {
        Log.w(TAG, "AudioTrack dead; reopening")
        synchronized(clockLock) {
            baseFrames += counter.update(dead.playbackHeadPosition)
            counter = WrapSafeFrameCounter()
        }
        track = null
        try {
            dead.release()
        } catch (_: RuntimeException) {
            // Already dead.
        }
        while (running) {
            try {
                Thread.sleep(RECOVER_WAIT_MS)
            } catch (_: InterruptedException) {
                return null
            }
            if (!running) return null
            val fresh = openTrack() ?: continue
            fresh.play()
            track = fresh
            return fresh
        }
        return null
    }

    override fun stop() = synchronized(lifecycleLock) {
        running = false
        val t = track
        t?.let {
            try {
                it.stop()
                it.flush()
            } catch (_: IllegalStateException) {
                // Track may already be uninitialized or dead.
            }
        }
        thread?.let { th ->
            th.interrupt()
            try {
                th.join(STOP_JOIN_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val alive = thread?.isAlive == true
        thread = null
        val active = track ?: t
        track = null
        if (!alive) {
            active?.let {
                try {
                    it.release()
                } catch (_: RuntimeException) {
                    // Best-effort release.
                }
            }
        }
    }

    override fun playbackFrame(): Long = synchronized(clockLock) {
        val t = track ?: return baseFrames
        baseFrames + counter.update(t.playbackHeadPosition)
    }
}
