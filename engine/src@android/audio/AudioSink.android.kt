package org.meshtastic.aether.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import org.meshtastic.aether.log.Log

private const val TAG = "audio"
private const val LOOKAHEAD_MS = 250
private const val RECOVER_WAIT_MS = 200L
private const val STOP_JOIN_MS = 1000L

/** Stereo for now: this platform's multichannel output comes in its own change, so [requested] is not yet used. */
actual fun createAudioSink(requested: ChannelLayout): AudioSink = AndroidAudioSink()

class AndroidAudioSink : AudioSink {
    override val sampleRate: Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: 48_000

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
        val pump = BlockPump(renderer)
        val buf = FloatArray(PUMP_BLOCK_FRAMES * 2)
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
        val minBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        if (minBytes <= 0) {
            Log.e(TAG, "AudioTrack.getMinBufferSize failed ($minBytes) for $sampleRate Hz")
            return null
        }
        val wantBytes = sampleRate * LOOKAHEAD_MS / 1000 * 2 * 4
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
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
