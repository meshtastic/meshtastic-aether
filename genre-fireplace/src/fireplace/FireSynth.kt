package org.meshtastic.aether.fireplace

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.synth.PeakLimiter
import org.meshtastic.aether.synth.QueuedSynth
import org.meshtastic.aether.synth.Reverb
import org.meshtastic.aether.synth.SpeakerBus
import org.meshtastic.aether.synth.SpeakerPanner
import kotlin.math.exp

private const val VOICE_COUNT = 16
private const val VOICE_SEED = 0xF12E9
private const val VOICE_SEED_STRIDE = 7919
private const val BED_SEED = 0x5EED5
private const val BED_SEED_STRIDE = 104729
private const val REAR_LEFT_CHAIN = 2
private const val REAR_RIGHT_CHAIN = 3
private const val STEREO_CHAINS = 2
private const val SURROUND_CHAINS = 4
private const val REAR_BED_GAIN = 0.6309573f
private const val MIN_RT60 = 0.1
private const val RT60_SPAN = 0.3
private const val WET_BASE = 0.04f
private const val WET_SPAN = 0.06f
private const val BED_GAIN = 0.8f
private const val MASTER_GAIN = 1.8f
private const val OUTPUT_MODE_SECONDS = 0.25f

/** The rear reverb's samples are interleaved left, right. */
private const val REAR_RIGHT_STRIDE = 2
private const val MIX_SNAP = 1.0e-4f

/**
 * The fire as a synth: a continuous bed (a brownish roar, a quiet flicker, lapping and a rare dark hiss) under sixteen
 * percussive voices (crackle ticks, snaps and pops, cracks, knocks, settle thumps, sap hiss and draught), with a small
 * dry room (the Clouds reverb at a low wet level) and a look-ahead limiter. The bed stays dry; the texture's Drone
 * layer is the bed's level (night dims it) and its noise is how lively the fire burns. Surround runs four decorrelated
 * bed chains, the rears 4 dB down. [render] allocates nothing.
 */
class FireSynth(
    val sampleRate: Int,
    override val layout: ChannelLayout = ChannelLayout.Stereo,
) : QueuedSynth(sampleRate) {
    private val channels = layout.channels
    private val bus = SpeakerBus(sampleRate, layout, MAX_CHUNK)
    private val panner = SpeakerPanner(layout)
    private val voices = Array(VOICE_COUNT) { FireVoice(sampleRate, VOICE_SEED + it * VOICE_SEED_STRIDE, panner) }
    private val chains = Array(if (bus.isSurround) SURROUND_CHAINS else STEREO_CHAINS) {
        BedChain(sampleRate, BED_SEED + it * BED_SEED_STRIDE)
    }
    private val chainOut = Array(chains.size) { FloatArray(MAX_CHUNK) }
    private val limiter = PeakLimiter(sampleRate, channels)
    private val reverb = Reverb(sampleRate)
    private val beds = SpeakerBus.Beds()
    private val rearWet = if (bus.isSurround) FloatArray(REAR_RIGHT_STRIDE * MAX_CHUNK) else null
    private val mono = FloatArray(MAX_CHUNK)
    private val sendBus = FloatArray(MAX_CHUNK)
    private val wetL = FloatArray(MAX_CHUNK)
    private val wetR = FloatArray(MAX_CHUNK)
    private val earL = FloatArray(MAX_CHUNK)
    private val earR = FloatArray(MAX_CHUNK)
    private val frame = FloatArray(channels)
    private var binauralMix = 0f

    @kotlin.concurrent.Volatile
    override var headphones = false

    /** Non-finite samples the limiter replaced; a test asserts it stays zero. */
    val nonFiniteHits: Int get() = limiter.nonFiniteHits

    val activeVoices: Int get() = voices.count { it.active }

    init {
        texture.applyNow()
        reverb.rear = rearWet
    }

    override fun trigger(note: NoteEvent) {
        var pick = voices.indexOfFirst { !it.active }
        if (pick < 0) pick = quietest()
        if (!voices[pick].begin(note)) dropNote()
    }

    private fun quietest(): Int {
        var best = 0
        for (i in 1 until voices.size) if (voices[i].loudness < voices[best].loudness) best = i
        return best
    }

    override fun renderChunk(n: Int, out: FloatArray, offset: Int) {
        texture.ease(n)
        val target = if (headphones) 1f else 0f
        binauralMix += (target - binauralMix) * (1f - exp(-n.toFloat() / (sampleRate * OUTPUT_MODE_SECONDS)))
        if (binauralMix < MIX_SNAP) binauralMix = 0f else if (binauralMix > 1f - MIX_SNAP) binauralMix = 1f

        bus.clear(n)
        sendBus.fill(0f, 0, n)
        val level = texture.layer(BED_LEVEL_VOICE) * BED_GAIN
        for (c in chains.indices) {
            chains[c].render(n, chainOut[c], texture, level)
        }
        for (v in voices) if (v.active) mixVoice(v, n)
        mixMaster(n, out, offset)
    }

    private fun mixVoice(v: FireVoice, n: Int) {
        v.render(n, mono)
        val dryL = bus.dry[0]
        val dryR = bus.dry[1]
        val g = texture.layer(v.kind)
        val sg = v.send * g
        if (bus.isSurround) {
            bus.addPlaced(mono, n, v.gains, g)
            for (i in 0 until n) sendBus[i] += mono[i] * sg
        } else if (binauralMix > 0f && v.kind != org.meshtastic.aether.music.Voice.Kick) {
            v.binaural.process(mono, n, v.lateral, earL, earR)
            val m = binauralMix
            for (i in 0 until n) {
                dryL[i] += mono[i] * v.panLeft * g * (1f - m) + earL[i] * g * m
                dryR[i] += mono[i] * v.panRight * g * (1f - m) + earR[i] * g * m
                sendBus[i] += mono[i] * sg
            }
        } else {
            for (i in 0 until n) {
                dryL[i] += mono[i] * v.panLeft * g
                dryR[i] += mono[i] * v.panRight * g
                sendBus[i] += mono[i] * sg
            }
        }
    }

    private fun mixMaster(n: Int, out: FloatArray, offset: Int) {
        reverb.setRt60(MIN_RT60 + RT60_SPAN * texture.reverbSize.toDouble())
        reverb.process(sendBus, wetL, wetR, n)
        val wet = WET_BASE + WET_SPAN * texture.reverbWet
        val rear = rearWet
        for (i in 0 until n) {
            if (rear == null) {
                frame[0] = (bus.dry[0][i] + chainOut[0][i] + wetL[i] * wet) * MASTER_GAIN
                frame[1] = (bus.dry[1][i] + chainOut[1][i] + wetR[i] * wet) * MASTER_GAIN
            } else {
                beds.bedLeft = chainOut[0][i]
                beds.bedRight = chainOut[1][i]
                beds.wetLeft = wetL[i] * wet
                beds.wetRight = wetR[i] * wet
                beds.rearLeft = rear[REAR_RIGHT_STRIDE * i] * wet + chainOut[REAR_LEFT_CHAIN][i] * REAR_BED_GAIN
                beds.rearRight = rear[REAR_RIGHT_STRIDE * i + 1] * wet + chainOut[REAR_RIGHT_CHAIN][i] * REAR_BED_GAIN
                bus.surround(i, frame, beds, MASTER_GAIN)
            }
            limiter.processFrame(frame, 0, out, (offset + i) * channels)
        }
    }
}
