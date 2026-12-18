package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Sample-accurate drum-machine synthesizer implementing [MusicSynth], shared by the step-sequenced genres.
 *
 * A 24-voice pool of drums, bass, plucks, bells, stabs and supersaw pads with a hi-hat choke group, kick sidechain on
 * the pads and echo bus, a stereo ping-pong delay, a reverb, and bus limiting; [tuning] sets each genre's sound.
 * It writes [layout]'s channels through a [SpeakerBus]: in surround the voices are placed by bearing, the ping-pong
 * delay and the reverb fill the front and rear, and the bus drive saturates each speaker on its own.
 * [render] allocates nothing and injects [DENORMAL_FLOOR] into delay feedback paths.
 */
@OptIn(ExperimentalAtomicApi::class)
class StepSynth(
    val sampleRate: Int,
    private val tuning: StepTuning,
    override val layout: ChannelLayout = ChannelLayout.Stereo,
) : QueuedSynth(sampleRate) {
    private val channels = layout.channels
    private val bus = SpeakerBus(sampleRate, layout, MAX_CHUNK)
    private val panner = SpeakerPanner(layout)
    private val voices = Array(VOICE_COUNT) {
        StepVoice(sampleRate, tuning.voiceSeed + it * VOICE_SEED_STRIDE, tuning, panner)
    }
    private val limiter = PeakLimiter(sampleRate, channels)
    private val reverb = Reverb(sampleRate)

    // Stereo tempo-synced ping-pong delay with filtered feedback; slews smoothly on SetTempo.
    private val maxDelaySamples = (sampleRate * MAX_DELAY_SECONDS).toInt().coerceAtLeast(DELAY_PAD_SAMPLES)
    private val delayL = DelayLine(maxDelaySamples + DELAY_PAD_SAMPLES)
    private val delayR = DelayLine(maxDelaySamples + DELAY_PAD_SAMPLES)
    private val delayFilterL = Svf()
    private val delayFilterR = Svf()
    private val noiseRng = Rng(tuning.voiceSeed xor NOISE_SEED_MASK)
    private val noiseScale = noiseLevelFor(sampleRate)
    private val noiseFilterL = Svf()
    private val noiseFilterR = Svf()

    private val mono = FloatArray(MAX_CHUNK)
    private val dryL = bus.dry[0]
    private val dryR = bus.dry[1]

    // In surround the ducked voices keep a bus per speaker too, so the sidechain can pump them after placement.
    private val duckBus = Array(if (bus.isSurround) channels else 0) { FloatArray(MAX_CHUNK) }
    private val rearWet = if (bus.isSurround) FloatArray(2 * MAX_CHUNK) else null
    private val beds = SpeakerBus.Beds()
    private val duckL = FloatArray(MAX_CHUNK)
    private val duckR = FloatArray(MAX_CHUNK)
    private val sendBus = FloatArray(MAX_CHUNK)
    private val wetL = FloatArray(MAX_CHUNK)
    private val wetR = FloatArray(MAX_CHUNK)
    private val earL = FloatArray(MAX_CHUNK)
    private val earR = FloatArray(MAX_CHUNK)
    private val frame = FloatArray(channels)

    private var binauralMix = 0f
    private var sidechainEnv = 0f
    private val sidechainDecay = exp(-1.0 / (sampleRate * tuning.sidechainReleaseSeconds)).toFloat()
    private var targetDelayL = delaySamplesFor(tuning.neutralBpm, tuning.delayLeftBeats)
    private var targetDelayR = delaySamplesFor(tuning.neutralBpm, tuning.delayRightBeats)
    private var currentDelayL = targetDelayL
    private var currentDelayR = targetDelayR
    private val delaySlew = (1.0 - exp(-1.0 / (sampleRate * DELAY_SLEW_SECONDS))).toFloat()
    private var denormalSign = 1f

    @kotlin.concurrent.Volatile
    override var headphones = false

    val activeVoices: Int get() = voices.count { it.active }
    val nonFiniteHits: Int get() = limiter.nonFiniteHits
    val delayTargetLeftSamples: Float get() = targetDelayL
    val delayTargetRightSamples: Float get() = targetDelayR

    init {
        reverb.inputGain = tuning.reverbInputGain
        delayFilterL.setFq((tuning.delayLpHz / sampleRate).toFloat(), DELAY_LP_Q)
        delayFilterR.setFq((tuning.delayLpHz / sampleRate).toFloat(), DELAY_LP_Q)
        noiseFilterL.setFq((NOISE_LP_HZ / sampleRate).toFloat(), NOISE_LP_Q)
        noiseFilterR.setFq((NOISE_LP_HZ / sampleRate).toFloat(), NOISE_LP_Q)
        texture.applyNow()
        reverb.rear = rearWet
    }

    private fun delaySamplesFor(bpm: Double, beats: Double): Float {
        val seconds = beats * SECONDS_PER_MINUTE / bpm
        return (sampleRate * seconds).toFloat().coerceIn(DELAY_PAD_SAMPLES.toFloat(), maxDelaySamples.toFloat())
    }

    override fun onTempo(bpm: Double) {
        targetDelayL = delaySamplesFor(bpm, tuning.delayLeftBeats)
        targetDelayR = delaySamplesFor(bpm, tuning.delayRightBeats)
    }

    override fun trigger(note: NoteEvent) {
        if (note.voice == Voice.HiHatClosed) {
            for (v in voices) if (v.active && v.kind == Voice.HiHatOpen) v.choke()
        }
        if (note.voice == Voice.Kick) {
            sidechainEnv = maxOf(sidechainEnv, note.velocity.coerceIn(0f, 1f))
        }
        var pick = -1
        for (i in voices.indices) {
            if (!voices[i].active) {
                pick = i
                break
            }
        }
        if (pick < 0) pick = pickVictim()
        if (pick < 0 || !voices[pick].begin(note)) dropNote()
    }

    private fun pickVictim(): Int {
        var best = -1
        var bestTier = Int.MAX_VALUE
        for (i in voices.indices) {
            val v = voices[i]
            if (v.isFading || v.isAttacking) continue
            val tier = (if (v.kind == Voice.Kick || v.kind == Voice.Sub) 2 else 0) + (if (v.isReleasing) 0 else 1)
            val better = best < 0 || tier < bestTier || (tier == bestTier && isBetterVictim(v, voices[best]))
            if (better) {
                best = i
                bestTier = tier
            }
        }
        return best
    }

    private fun isBetterVictim(candidate: StepVoice, current: StepVoice): Boolean =
        if (candidate.isReleasing) candidate.age > current.age else candidate.loudness < current.loudness

    override fun renderChunk(n: Int, out: FloatArray, offset: Int) {
        texture.ease(n)
        easeOutputMode(n)

        bus.clear(n)
        for (d in duckBus) d.fill(0f, 0, n)
        duckL.fill(0f, 0, n)
        duckR.fill(0f, 0, n)
        sendBus.fill(0f, 0, n)

        for (v in voices) {
            if (v.active) mixVoice(v, n)
        }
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

    private fun mixVoice(v: StepVoice, n: Int) {
        v.render(n, mono, texture.brightness, texture.detune)
        val g = texture.layer(v.kind)
        val gl = v.panLeft * g
        val gr = v.panRight * g
        val sg = v.send * g
        val outL = if (v.isDuckTarget) duckL else dryL
        val outR = if (v.isDuckTarget) duckR else dryR
        if (bus.isSurround) {
            bus.addPlaced(mono, n, v.gains, g, if (v.isDuckTarget) duckBus else bus.dry)
            for (i in 0 until n) sendBus[i] += mono[i] * sg
        } else if (binauralMix > 0f && v.kind != Voice.Kick && v.kind != Voice.Sub) {
            v.binaural.process(mono, n, v.lateral, earL, earR)
            val m = binauralMix
            for (i in 0 until n) {
                outL[i] += mono[i] * gl * (1f - m) + earL[i] * g * m
                outR[i] += mono[i] * gr * (1f - m) + earR[i] * g * m
                sendBus[i] += mono[i] * sg
            }
        } else {
            for (i in 0 until n) {
                outL[i] += mono[i] * gl
                outR[i] += mono[i] * gr
                sendBus[i] += mono[i] * sg
            }
        }
    }

    private fun mixMaster(n: Int, out: FloatArray, offset: Int) {
        reverb.setRt60(tuning.minRt60 + (tuning.maxRt60 - tuning.minRt60) * texture.reverbSize.toDouble())
        reverb.process(sendBus, wetL, wetR, n)

        val wet = texture.reverbWet * tuning.wetGain
        val delayReturn = tuning.delayReturnBase + DELAY_RETURN_SPAN * texture.reverbWet
        val feedback = (tuning.delayFeedbackBase + tuning.delayFeedbackSpan * texture.brightness)
            .coerceIn(DELAY_FEEDBACK_MIN, tuning.delayFeedbackMax)
        val noiseLevel = tuning.noiseGain * texture.noise

        for (i in 0 until n) {
            // Stereo ping-pong delay with lowpass feedback, tempo slew and denormal protection.
            currentDelayL += (targetDelayL - currentDelayL) * delaySlew
            currentDelayR += (targetDelayR - currentDelayR) * delaySlew
            denormalSign = -denormalSign
            val floor = DENORMAL_FLOOR * denormalSign
            val tapL = delayFilterL.lowPass(delayL.read(currentDelayL))
            val tapR = delayFilterR.lowPass(delayR.read(currentDelayR))
            delayL.write(sendBus[i] + tapR * feedback + floor)
            delayR.write(sendBus[i] * DELAY_RIGHT_SEND_SCALE + tapL * feedback - floor)

            val hissL =
                if (noiseLevel > 0f) noiseFilterL.lowPass(noiseRng.nextSigned() * noiseScale) * noiseLevel else 0f
            val hissR =
                if (noiseLevel > 0f) noiseFilterR.lowPass(noiseRng.nextSigned() * noiseScale) * noiseLevel else 0f

            // Sidechain ducking triggered by Kick hits.
            val duckGain = 1f - tuning.sidechainDepth * sidechainEnv
            sidechainEnv *= sidechainDecay
            if (sidechainEnv < MIX_SNAP) sidechainEnv = 0f

            if (rearWet == null) {
                val l = dryL[i] + hissL + (duckL[i] + wetL[i] * wet + tapL * delayReturn) * duckGain
                val r = dryR[i] + hissR + (duckR[i] + wetR[i] * wet + tapR * delayReturn) * duckGain
                frame[0] = saturate(l)
                frame[1] = saturate(r)
            } else {
                for (c in 0 until channels) bus.dry[c][i] += duckBus[c][i] * duckGain
                beds.wetLeft = hissL + (wetL[i] * wet + tapL * delayReturn) * duckGain
                beds.wetRight = hissR + (wetR[i] * wet + tapR * delayReturn) * duckGain
                beds.rearLeft = (rearWet[2 * i] * wet + tapL * delayReturn) * duckGain
                beds.rearRight = (rearWet[2 * i + 1] * wet + tapR * delayReturn) * duckGain
                bus.surround(i, frame, beds, 1f)
                for (c in 0 until channels) frame[c] = saturate(frame[c])
            }
            limiter.processFrame(frame, 0, out, (offset + i) * channels)
        }
    }

    private fun saturate(x: Float): Float = tanh((x * tuning.busDrive).toDouble()).toFloat() * tuning.masterGain

    companion object {
        const val VOICE_COUNT = 24
        private const val SECONDS_PER_MINUTE = 60.0
        private const val MAX_DELAY_SECONDS = 1.25
        private const val DELAY_SLEW_SECONDS = 0.25
        private const val NOISE_SEED_MASK = 0x517cc1b
        private const val NOISE_LP_HZ = 2400.0
        private const val NOISE_LP_Q = 0.65f
        private const val VOICE_SEED_STRIDE = 7919
        private const val OUTPUT_MODE_SECONDS = 0.25f
        private const val MIX_SNAP = 1.0e-4f
        private const val DELAY_PAD_SAMPLES = 16
        private const val DELAY_LP_Q = 0.75f
        private const val DELAY_FEEDBACK_MIN = 0.1f
        private const val DELAY_RETURN_SPAN = 0.22f
        private const val DELAY_RIGHT_SEND_SCALE = 0.7f
    }
}
