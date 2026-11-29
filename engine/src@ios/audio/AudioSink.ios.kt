@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalAtomicApi::class)

package org.meshtastic.aether.audio

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataPlayedBack
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.Foundation.NSDate
import platform.Foundation.NSCondition
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSThread
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.darwin.NSObjectProtocol
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

private const val BLOCK_FRAMES = 1024
private const val BUFFERS_IN_FLIGHT = 12
private const val POOL_SIZE = BUFFERS_IN_FLIGHT + 1
private const val WAIT_SECONDS = 0.005
private const val STOP_JOIN_SECONDS = 1.0

/** Stereo for now: this platform's multichannel output comes in its own change, so [requested] is not yet used. */
actual fun createAudioSink(requested: ChannelLayout): AudioSink = IosAudioSink()

class IosAudioSink : AudioSink {
    private val engine = AVAudioEngine()
    private val player = AVAudioPlayerNode()
    private val condition = NSCondition()

    override val sampleRate: Int = engine.outputNode.outputFormatForBus(0u).sampleRate.toInt().takeIf { it > 0 } ?: 48_000

    @Volatile private var running = false
    @Volatile private var feederAlive = false
    @Volatile private var interrupted = false
    private val generation = AtomicInt(0)
    private val outstanding = AtomicInt(0)
    private val playedFrames = AtomicLong(0L)
    private val observers = ArrayList<NSObjectProtocol>()

    override fun start(renderer: BlockRenderer) {
        condition.lock()
        try {
            if (running) return
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, null)
            session.setActive(true, null)
            val format = AVAudioFormat(
                commonFormat = platform.AVFAudio.AVAudioPCMFormatFloat32,
                sampleRate = sampleRate.toDouble(),
                channels = 2u,
                interleaved = false,
            )
            engine.attachNode(player)
            engine.connect(player, engine.mainMixerNode, format)
            engine.startAndReturnError(null)
            player.play()
            running = true
            interrupted = false
            feederAlive = true
            val gen = generation.addAndFetch(1)
            outstanding.store(0)
            playedFrames.store(0L)
            observeRestarts()

            val pump = BlockPump(renderer, BLOCK_FRAMES)
            val interleaved = FloatArray(BLOCK_FRAMES * 2)
            // Pooled so the loop allocates nothing; one more than the in-flight cap so a free buffer always exists.
            val pool = Array(POOL_SIZE) {
                AVAudioPCMBuffer(pCMFormat = format, frameCapacity = BLOCK_FRAMES.toUInt()).also { it.frameLength = BLOCK_FRAMES.toUInt() }
            }
            NSThread.detachNewThreadWithBlock {
                NSThread.setThreadPriority(1.0)
                var next = 0
                try {
                    while (running) {
                        if (interrupted || outstanding.load() >= BUFFERS_IN_FLIGHT) {
                            NSThread.sleepForTimeInterval(WAIT_SECONDS)
                            continue
                        }
                        autoreleasepool {
                            pump.renderFloat(interleaved, BLOCK_FRAMES)
                            val buffer = pool[next]
                            next = (next + 1) % POOL_SIZE
                            val channels = buffer.floatChannelData!!
                            val left = channels[0]!!
                            val right = channels[1]!!
                            for (i in 0 until BLOCK_FRAMES) {
                                left[i] = interleaved[i * 2]
                                right[i] = interleaved[i * 2 + 1]
                            }
                            outstanding.addAndFetch(1)
                            player.scheduleBuffer(
                                buffer,
                                completionCallbackType = AVAudioPlayerNodeCompletionDataPlayedBack,
                                completionHandler = { _ ->
                                    if (running && generation.load() == gen && !interrupted) {
                                        playedFrames.addAndFetch(BLOCK_FRAMES.toLong())
                                    }
                                    outstanding.addAndFetch(-1)
                                },
                            )
                        }
                    }
                } finally {
                    condition.lock()
                    feederAlive = false
                    condition.broadcast()
                    condition.unlock()
                }
            }
        } finally {
            condition.unlock()
        }
    }

    /** Tracks audio interruptions (calls, Siri), route changes and engine reconfigurations without fighting them. */
    private fun observeRestarts() {
        val center = NSNotificationCenter.defaultCenter
        observers.add(
            center.addObserverForName(AVAudioSessionInterruptionNotification, null, null) { note ->
                onInterruption(note)
            },
        )
        observers.add(
            center.addObserverForName(AVAudioSessionRouteChangeNotification, null, null) { note ->
                onRouteChange(note)
            },
        )
        observers.add(
            center.addObserverForName(AVAudioEngineConfigurationChangeNotification, null, null) { _ ->
                if (!interrupted) restartEngine()
            },
        )
    }

    private fun onInterruption(note: NSNotification?) {
        val type = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue ?: return
        when (type) {
            AVAudioSessionInterruptionTypeBegan -> {
                interrupted = true
                generation.addAndFetch(1)
                condition.lock()
                try {
                    if (running && player.playing) player.pause()
                } finally {
                    condition.unlock()
                }
            }
            AVAudioSessionInterruptionTypeEnded -> {
                val options = (note.userInfo?.get(AVAudioSessionInterruptionOptionKey) as? NSNumber)?.unsignedLongValue ?: 0uL
                interrupted = false
                if ((options and AVAudioSessionInterruptionOptionShouldResume) != 0uL) {
                    restartEngine()
                }
            }
        }
    }

    private fun onRouteChange(note: NSNotification?) {
        val reason = (note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedLongValue ?: return
        if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
            interrupted = true
            condition.lock()
            try {
                if (running && player.playing) player.pause()
            } finally {
                condition.unlock()
            }
            return
        }
        if (!interrupted) restartEngine()
    }

    private fun restartEngine() {
        condition.lock()
        try {
            if (!running) return
            AVAudioSession.sharedInstance().setActive(true, null)
            if (!engine.running) engine.startAndReturnError(null)
            if (!player.playing) player.play()
        } finally {
            condition.unlock()
        }
    }

    override fun stop() {
        condition.lock()
        try {
            running = false
            generation.addAndFetch(1)
            val center = NSNotificationCenter.defaultCenter
            observers.forEach { center.removeObserver(it) }
            observers.clear()
            val deadline = NSDate.dateWithTimeIntervalSinceNow(STOP_JOIN_SECONDS)
            while (feederAlive) {
                if (!condition.waitUntilDate(deadline)) break
            }
            player.stop()
            engine.stop()
            engine.detachNode(player)
            AVAudioSession.sharedInstance().setActive(
                false,
                withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = null,
            )
        } finally {
            condition.unlock()
        }
    }

    /** Frames whose buffers have finished playing; a coarse 1024-frame clock, never ahead of the speaker. */
    override fun playbackFrame(): Long = playedFrames.load()
}
