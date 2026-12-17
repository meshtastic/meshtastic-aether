@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalAtomicApi::class)

package org.meshtastic.aether.audio

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import org.meshtastic.aether.log.Log
import platform.AVFAudio.AVAudioChannelLayout
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeCompletionDataPlayedBack
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.maximumOutputNumberOfChannels
import platform.AVFAudio.setActive
import platform.AVFAudio.setPreferredOutputNumberOfChannels
import platform.AVFAudio.setSupportsMultichannelContent
import platform.CoreAudioTypes.AudioChannelLayoutTag
import platform.CoreAudioTypes.kAudioChannelLayoutTag_Stereo
import platform.CoreAudioTypes.kAudioChannelLayoutTag_WAVE_5_1_A
import platform.CoreAudioTypes.kAudioChannelLayoutTag_WAVE_7_1
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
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
import kotlin.concurrent.atomics.minusAssign
import kotlin.concurrent.atomics.plusAssign

private const val BLOCK_FRAMES = 1024
private const val BUFFERS_IN_FLIGHT = 12
private const val POOL_SIZE = BUFFERS_IN_FLIGHT + 1
private const val WAIT_SECONDS = 0.005
private const val STOP_JOIN_SECONDS = 1.0
private const val TAG = "audio"

actual fun createAudioSink(requested: ChannelLayout): AudioSink = IosAudioSink(requested)

/** Core Audio's tag for [layout], in the same WAVE_FORMAT_EXTENSIBLE order the renderer writes. */
private fun layoutTag(layout: ChannelLayout): AudioChannelLayoutTag = when (layout) {
    ChannelLayout.Stereo -> kAudioChannelLayoutTag_Stereo
    ChannelLayout.Surround51 -> kAudioChannelLayoutTag_WAVE_5_1_A
    ChannelLayout.Surround71 -> kAudioChannelLayoutTag_WAVE_7_1
}

/**
 * Whether the route takes [channels] channels: an HDMI or AirPlay receiver with that many, or headphones with spatial
 * audio on, which report a multichannel route once the session says it plays multichannel content.
 */
private fun routeTakes(channels: Int): Boolean {
    val session = AVAudioSession.sharedInstance()
    session.setCategory(AVAudioSessionCategoryPlayback, null)
    session.setSupportsMultichannelContent(true, null)
    session.setActive(true, null)
    if (session.maximumOutputNumberOfChannels < channels) return false
    session.setPreferredOutputNumberOfChannels(channels.toLong(), null)
    return true
}

/**
 * Plays through AVAudioEngine: stereo, or [requested]'s surround layout when the route takes it, so a receiver gets
 * discrete channels and AirPods with spatial audio place them around the head.
 */
class IosAudioSink(requested: ChannelLayout = ChannelLayout.Stereo) : AudioSink {
    private val engine = AVAudioEngine()
    private val player = AVAudioPlayerNode()
    private val condition = NSCondition()

    override val layout: ChannelLayout = negotiateLayout(requested, 0) { _, channels -> routeTakes(channels) }.also {
        if (it != requested) Log.i(TAG, "${requested.label} not available on this route; playing stereo")
    }

    override val sampleRate: Int =
        engine.outputNode.outputFormatForBus(0u).sampleRate.toInt().takeIf { it > 0 } ?: 48_000

    private val channelCount = layout.channels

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
                standardFormatWithSampleRate = sampleRate.toDouble(),
                channelLayout = AVAudioChannelLayout(layoutTag = layoutTag(layout)),
            )
            engine.attachNode(player)
            engine.connect(player, engine.mainMixerNode, format)
            // The mixer's default output is the route's own format; surround names its layout so channels map by name.
            if (channelCount > 2) engine.connect(engine.mainMixerNode, engine.outputNode, format)
            engine.startAndReturnError(null)
            player.play()
            running = true
            interrupted = false
            feederAlive = true
            val gen = generation.addAndFetch(1)
            outstanding.store(0)
            playedFrames.store(0L)
            observeRestarts()

            val pump = BlockPump(renderer, BLOCK_FRAMES, channelCount)
            val interleaved = FloatArray(BLOCK_FRAMES * channelCount)
            // Pooled so the loop allocates nothing; one more than the in-flight cap so a free buffer always exists.
            val pool = Array(POOL_SIZE) {
                AVAudioPCMBuffer(pCMFormat = format, frameCapacity = BLOCK_FRAMES.toUInt()).also {
                    it.frameLength = BLOCK_FRAMES.toUInt()
                }
            }
            NSThread.detachNewThreadWithBlock { feed(pump, interleaved, pool, gen) }
        } finally {
            condition.unlock()
        }
    }

    /** The feeder thread: renders blocks into the pooled buffers and schedules them until [running] ends. */
    private fun feed(pump: BlockPump, interleaved: FloatArray, pool: Array<AVAudioPCMBuffer>, gen: Int) {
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
                    val planes = buffer.floatChannelData!!
                    for (c in 0 until channelCount) {
                        val plane = planes[c]!!
                        for (i in 0 until BLOCK_FRAMES) plane[i] = interleaved[i * channelCount + c]
                    }
                    outstanding += 1
                    player.scheduleBuffer(
                        buffer,
                        completionCallbackType = AVAudioPlayerNodeCompletionDataPlayedBack,
                        completionHandler = { _ ->
                            if (running && generation.load() == gen && !interrupted) {
                                playedFrames += BLOCK_FRAMES.toLong()
                            }
                            outstanding -= 1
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
                generation += 1
                condition.lock()
                try {
                    if (running && player.playing) player.pause()
                } finally {
                    condition.unlock()
                }
            }

            AVAudioSessionInterruptionTypeEnded -> {
                val optionsKey = note.userInfo?.get(AVAudioSessionInterruptionOptionKey)
                val options = (optionsKey as? NSNumber)?.unsignedLongValue ?: 0uL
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
            generation += 1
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
