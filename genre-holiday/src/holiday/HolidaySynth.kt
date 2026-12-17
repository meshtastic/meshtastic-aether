package org.meshtastic.aether.holiday

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.synth.PeakLimiter
import org.meshtastic.aether.synth.QueuedSynth
import org.meshtastic.aether.synth.Reverb
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SpeakerBus
import org.meshtastic.aether.synth.SpeakerPanner
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.noiseLevelFor
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.math.exp

/**
 * The holiday jazz trio synthesizer: warm acoustic piano, upright double bass, brushed drums and cool vibraphone in
 * a cozy wooden studio room built on the Clouds [Reverb] topology. Allocates nothing on the render path.
 */
@OptIn(ExperimentalAtomicApi::class)
class HolidaySynth(val sampleRate: Int, override val layout: ChannelLayout = ChannelLayout.Stereo) :
    QueuedSynth(sampleRate) {
    private val bus = SpeakerBus(sampleRate, layout, MAX_CHUNK)
    private val channels = layout.channels
    private val voices = Array(VOICE_COUNT) {
        HolidayVoice(sampleRate, VOICE_SEED + it * VOICE_SEED_STRIDE, SpeakerPanner(layout))
    }

    private val limiter = PeakLimiter(sampleRate, layout.channels)
    private val reverb = Reverb(sampleRate)
    private val noiseRng = Rng(NOISE_SEED)
    private val noiseScale = noiseLevelFor(sampleRate)
    private val noiseFilter = Svf()
    private val wetLpL = Svf()
    private val wetLpR = Svf()

    private val mono = FloatArray(MAX_CHUNK)
    private val dryL = bus.dry[0]
    private val dryR = bus.dry[1]
    private val sendBus = FloatArray(MAX_CHUNK)
    private val wetL = FloatArray(MAX_CHUNK)
    private val wetR = FloatArray(MAX_CHUNK)
    private val rearWet = if (bus.isSurround) FloatArray(2 * MAX_CHUNK) else null
    private val frame = FloatArray(channels)
    private val beds = SpeakerBus.Beds()
    private val earL = FloatArray(MAX_CHUNK)
    private val earR = FloatArray(MAX_CHUNK)

    @Volatile
    override var headphones = false
    private var binauralMix = 0f

    internal val nonFiniteHits: Int get() = limiter.nonFiniteHits
    internal val activeVoices: Int get() = voices.count { it.active }

    init {
        reverb.rear = rearWet
        reverb.inputGain = INPUT_GAIN
        noiseFilter.setFq((NOISE_CUTOFF_HZ / sampleRate).toFloat(), FILTER_Q)
        wetLpL.setFq((WET_LP_HZ / sampleRate).toFloat(), WET_LP_Q)
        wetLpR.setFq((WET_LP_HZ / sampleRate).toFloat(), WET_LP_Q)
        texture.applyNow()
    }

    override fun trigger(note: NoteEvent) {
        var pick = -1
        for (i in voices.indices) {
            if (!voices[i].active) {
                pick = i
                break
            }
        }
        if (pick < 0) pick = pickVictim(partTier(note.node != null, isBedVoice(note.voice)))
        if (pick < 0 || !voices[pick].begin(note)) dropNote()
    }

    // Node notes give way before the band, and the piano and kit before the bass and comp under them.
    private fun partTier(fromNode: Boolean, isBed: Boolean): Int = when {
        fromNode -> NODE_TIER
        isBed -> BED_TIER
        else -> LEAD_TIER
    }

    private fun victimTier(v: HolidayVoice): Int = partTier(v.fromNode, v.isBed) + (if (v.isReleasing) 0 else 1)

    /** A note steals only a voice of its own part or a lower one, so a node note never cuts the band. */
    private fun pickVictim(incomingPart: Int): Int {
        var best = -1
        var bestTier = Int.MAX_VALUE
        for (i in voices.indices) {
            val v = voices[i]
            if (v.isFading || v.isAttacking || partTier(v.fromNode, v.isBed) > incomingPart) continue
            val tier = victimTier(v)
            val sameTierBetter = tier == bestTier && (
                if (v.isReleasing) v.age > voices[best].age else v.loudness < voices[best].loudness
                )
            if (best < 0 || tier < bestTier || sameTierBetter) {
                best = i
                bestTier = tier
            }
        }
        return best
    }

    override fun renderChunk(n: Int, out: FloatArray, offset: Int) {
        texture.ease(n)
        easeOutputMode(n)
        bus.clear(n)
        sendBus.fill(0f, 0, n)

        for (v in voices) {
            if (v.active) mixVoice(v, n)
        }
        if (texture.noise > NOISE_GATE) addRoomWarmth(n)
        mixMaster(n, out, offset)
    }

    private fun easeOutputMode(n: Int) {
        val target = if (headphones) 1f else 0f
        binauralMix += (target - binauralMix) * (1f - exp(-n.toFloat() / (sampleRate * OUTPUT_MODE_SECONDS)))
        if (binauralMix < MIX_SNAP) {
            binauralMix = 0f
        } else if (binauralMix > 1f - MIX_SNAP) {
            binauralMix = 1f
        }
    }

    private fun mixVoice(v: HolidayVoice, n: Int) {
        v.render(n, mono, texture.brightness)
        val g = 1f
        val gl = v.panLeft * g
        val gr = v.panRight * g
        val sg = v.send * g
        if (bus.isSurround) {
            bus.addPlaced(mono, n, v.gains, g)
            for (i in 0 until n) sendBus[i] += mono[i] * sg
        } else if (binauralMix > 0f) {
            v.binaural.process(mono, n, v.lateral, earL, earR)
            val m = binauralMix
            for (i in 0 until n) {
                dryL[i] += mono[i] * gl * (1f - m) + earL[i] * g * m
                dryR[i] += mono[i] * gr * (1f - m) + earR[i] * g * m
                sendBus[i] += mono[i] * sg
            }
        } else {
            for (i in 0 until n) {
                dryL[i] += mono[i] * gl
                dryR[i] += mono[i] * gr
                sendBus[i] += mono[i] * sg
            }
        }
    }

    private fun addRoomWarmth(n: Int) {
        val level = texture.noise * NOISE_LEVEL
        for (i in 0 until n) {
            val s = noiseFilter.lowPass(noiseRng.nextSigned() * noiseScale + DENORMAL_FLOOR) * level
            dryL[i] += s
            dryR[i] += s
        }
    }

    private fun mixMaster(n: Int, out: FloatArray, offset: Int) {
        reverb.setRt60(MIN_RT60 + (MAX_RT60 - MIN_RT60) * texture.reverbSize.toDouble())
        reverb.process(sendBus, wetL, wetR, n)
        val wet = texture.reverbWet * WET_GAIN
        for (i in 0 until n) {
            val wl = wetLpL.lowPass(wetL[i] + DENORMAL_FLOOR) * wet
            val wr = wetLpR.lowPass(wetR[i] + DENORMAL_FLOOR) * wet
            if (rearWet == null) {
                frame[0] = softWarm(dryL[i] + wl) * MASTER_GAIN
                frame[1] = softWarm(dryR[i] + wr) * MASTER_GAIN
            } else {
                beds.bedLeft = 0f
                beds.bedRight = 0f
                beds.wetLeft = wl
                beds.wetRight = wr
                beds.rearLeft = rearWet[2 * i] * wet
                beds.rearRight = rearWet[2 * i + 1] * wet
                bus.surround(i, frame, beds, MASTER_GAIN)
            }
            limiter.processFrame(frame, 0, out, (offset + i) * channels)
        }
    }

    private fun softWarm(x: Float): Float = x / (1f + CONSOLE_WARMTH * abs(x))

    companion object {
        const val VOICE_COUNT = 24
        private const val VOICE_SEED = 0x19651225
        private const val VOICE_SEED_STRIDE = 7919
        private const val NOISE_SEED = 0x12251965
        private const val OUTPUT_MODE_SECONDS = 0.3f
        private const val MIX_SNAP = 1.0e-4f
        private const val INPUT_GAIN = 0.62f
        private const val WET_GAIN = 0.65f
        private const val MASTER_GAIN = 1.58f
        private const val NODE_TIER = 0
        private const val LEAD_TIER = 2
        private const val BED_TIER = 4
        private const val CONSOLE_WARMTH = 0.4f
        private const val MIN_RT60 = 1.6
        private const val MAX_RT60 = 3.2
        private const val NOISE_LEVEL = 0.015f
        private const val NOISE_CUTOFF_HZ = 1400.0
        private const val FILTER_Q = 0.7f
        private const val WET_LP_HZ = 2600.0
        private const val WET_LP_Q = 0.65f
        private const val NOISE_GATE = 1.0e-4f
        private const val DENORMAL_FLOOR = 1.0e-20f
    }
}
