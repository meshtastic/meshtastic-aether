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

/**
 * A world-locked sound field for the sink to play in place of its speakers: [configure] marks an AudioTrack builder as
 * a first-order ambisonic field (Android XR's SceneCore does this), and [yaw] turns the field, radians counter-clockwise
 * seen from above, so its front lines up with the scene's north.
 */
class SoundField(val yaw: Double, val configure: (AudioTrack.Builder) -> Unit)

/** Where the sink's audio goes, set by the host. */
object AndroidAudioRoute {
    /** The app's context, set before the first session, so the sink can ask where audio is going. */
    @Volatile var context: Context? = null

    /**
     * The sound field to play while a headset's spatial view shows, null otherwise. A running sink notices a change
     * at its next block and reopens its track, keeping its clock.
     */
    @Volatile var soundField: SoundField? = null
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

/** Ambisonic channels by index (W, Y, Z, X), not by speaker: a sound field has no speaker positions. */
private const val AMBISONIC_INDEX_MASK = (1 shl AmbisonicEncoder.CHANNELS) - 1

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
    // A PCM profile, not only a compressed one such as AC3 over ARC, since the track sends PCM.
    return manager.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES).any { d ->
        d.type in MULTICHANNEL_TYPES && d.audioProfiles.any { p ->
            p.format in PCM_ENCODINGS &&
                (p.channelMasks.isEmpty() || p.channelMasks.any { Integer.bitCount(it) >= layout.channels })
        }
    }
}

class AndroidAudioSink(requested: ChannelLayout = ChannelLayout.Stereo) : AudioSink {
    override val sampleRate: Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf {
        it > 0
    } ?: 48_000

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
        val encoder = AmbisonicEncoder(layout)
        val fieldBuf = FloatArray(PUMP_BLOCK_FRAMES * AmbisonicEncoder.CHANNELS)
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var current = t
            var field: SoundField? = null
            // A field whose track would not open plays the speakers instead, and is not asked again.
            var refused: SoundField? = null
            while (running) {
                val wanted = AndroidAudioRoute.soundField?.takeUnless { it === refused }
                if (wanted !== field) {
                    current = switchTrack(current, wanted) ?: run {
                        refused = wanted
                        switchTrack(null, null)
                    } ?: run {
                        running = false
                        return@Thread
                    }
                    field = wanted.takeIf { refused !== it }
                    wanted?.let { encoder.yaw = it.yaw }
                }
                pump.renderFloat(buf, PUMP_BLOCK_FRAMES)
                val out = if (field != null) fieldBuf.also { encoder.encode(buf, it, PUMP_BLOCK_FRAMES) } else buf
                var offset = 0
                while (running && offset < out.size) {
                    val wrote = current.write(out, offset, out.size - offset, AudioTrack.WRITE_BLOCKING)
                    offset = advanceWrite(offset, out.size, wrote)
                    if (offset == WRITE_FAILED) {
                        if (wrote == AudioTrack.ERROR_DEAD_OBJECT && running) {
                            current = recoverTrack(current, field) ?: run {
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
        }, "aether-audio").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Replaces [old] (none when null) with a track for [field], or for the speakers when it is null, carrying the clock
     * across; null when the new track would not open, with [old] already released.
     */
    private fun switchTrack(old: AudioTrack?, field: SoundField?): AudioTrack? {
        if (old != null) {
            synchronized(clockLock) {
                baseFrames += counter.update(old.playbackHeadPosition)
                counter = WrapSafeFrameCounter()
            }
            track = null
            try {
                old.stop()
                old.release()
            } catch (_: RuntimeException) {
                // Already stopped or dead.
            }
        }
        val fresh = (if (field != null) openFieldTrack(field) else openTrack()) ?: return null
        fresh.play()
        track = fresh
        Log.i(TAG, if (field != null) "playing a world-locked sound field" else "playing ${layout.label}")
        return fresh
    }

    /** A first-order ambisonic track for [field]; null, logged, when the platform refuses it. */
    private fun openFieldTrack(field: SoundField): AudioTrack? {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelIndexMask(AMBISONIC_INDEX_MASK)
            .build()
        val bytes = sampleRate * LOOKAHEAD_MS / 1000 * AmbisonicEncoder.CHANNELS * Float.SIZE_BYTES
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(MEDIA_ATTRIBUTES)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .also(field.configure)
                .build()
        } catch (e: RuntimeException) {
            Log.w(TAG, "sound field track refused; playing ${layout.label}: $e")
            return null
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            Log.w(TAG, "sound field track failed to initialize (state=${t.state}); playing ${layout.label}")
            t.release()
            return null
        }
        return t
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
    private fun recoverTrack(dead: AudioTrack, field: SoundField?): AudioTrack? {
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
            val fresh = (if (field != null) openFieldTrack(field) else openTrack()) ?: continue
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
