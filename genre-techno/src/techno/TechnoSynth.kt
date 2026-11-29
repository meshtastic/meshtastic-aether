package org.meshtastic.aether.techno

import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.DENORMAL_FLOOR
import org.meshtastic.aether.synth.DelayLine
import org.meshtastic.aether.synth.NoteQueue
import org.meshtastic.aether.synth.PeakLimiter
import org.meshtastic.aether.synth.Reverb
import org.meshtastic.aether.synth.SmoothedTexture
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.TextureQueue
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Sample-accurate analog-modeled techno synthesizer implementing [MusicSynth].
 *
 * Features a 24-voice drum and acid/stab pool with hi-hat choke groups, kick-driven sidechain ducking on the pad and
 * dub bus, a stereo ping-pong tape dub delay, a short dark Clouds warehouse reverb, and warm bus limiting.
 * [render] allocates nothing and injects [DENORMAL_FLOOR] into delay feedback paths.
 */
@OptIn(ExperimentalAtomicApi::class)
class TechnoSynth(val sampleRate: Int) : MusicSynth {
    private val voices = Array(VOICE_COUNT) { TechnoVoice(sampleRate, VOICE_SEED + it * VOICE_SEED_STRIDE) }
    private val notes = NoteQueue(NOTE_RING, PENDING_NOTES)
    private val controls = TextureQueue(CONTROL_RING, PENDING_CONTROLS)
    private val texture = SmoothedTexture(sampleRate)
    private val limiter = PeakLimiter(sampleRate)
    private val reverb = Reverb(sampleRate)

    // Stereo dotted-8th / quarter-note ping-pong dub delay with warm filtered feedback.
    private val delaySamplesL = (sampleRate * DELAY_LEFT_SECONDS).toInt().coerceAtLeast(DELAY_PAD_SAMPLES)
    private val delaySamplesR = (sampleRate * DELAY_RIGHT_SECONDS).toInt().coerceAtLeast(DELAY_PAD_SAMPLES)
    private val delayL = DelayLine(delaySamplesL + DELAY_PAD_SAMPLES)
    private val delayR = DelayLine(delaySamplesR + DELAY_PAD_SAMPLES)
    private val delayFilterL = Svf()
    private val delayFilterR = Svf()

    private val mono = FloatArray(MAX_CHUNK)
    private val dryL = FloatArray(MAX_CHUNK)
    private val dryR = FloatArray(MAX_CHUNK)
    private val duckL = FloatArray(MAX_CHUNK)
    private val duckR = FloatArray(MAX_CHUNK)
    private val sendBus = FloatArray(MAX_CHUNK)
    private val wetL = FloatArray(MAX_CHUNK)
    private val wetR = FloatArray(MAX_CHUNK)
    private val earL = FloatArray(MAX_CHUNK)
    private val earR = FloatArray(MAX_CHUNK)
    private val limited = FloatArray(2)

    private var nowFrame = 0L
    private val dropped = AtomicInt(0)
    private var binauralMix = 0f
    private var sidechainEnv = 0f
    private val sidechainDecay = exp(-1.0 / (sampleRate * SIDECHAIN_RELEASE_SECONDS)).toFloat()
    private var denormalSign = 1f

    override val droppedNotes: Int get() = dropped.load()

    @kotlin.concurrent.Volatile
    override var headphones = false

    internal val activeVoices: Int get() = voices.count { it.active }
    internal val nonFiniteHits: Int get() = limiter.nonFiniteHits

    init {
        reverb.inputGain = REVERB_INPUT_GAIN
        delayFilterL.setFq((DELAY_LP_HZ / sampleRate).toFloat(), DELAY_LP_Q)
        delayFilterR.setFq((DELAY_LP_HZ / sampleRate).toFloat(), DELAY_LP_Q)
        texture.applyNow()
    }

    override fun schedule(output: ComposerOutput) {
        for (n in output.notes) {
            if (!notes.offer(n)) dropped.addAndFetch(1)
        }
        for (c in output.controls) {
            if (c is ControlEvent.SetTexture) controls.offer(c)
        }
    }

    override fun render(out: FloatArray, frames: Int) {
        dropped.addAndFetch(notes.drain())
        controls.drain()
        var done = 0
        while (done < frames) {
            while (notes.isDue(nowFrame)) trigger(notes.pop())
            while (controls.isDue(nowFrame)) texture.setTargets(controls.pop().texture)
            var chunk = minOf(frames - done, MAX_CHUNK)
            chunk = notes.clampChunk(chunk, nowFrame)
            chunk = controls.clampChunk(chunk, nowFrame)
            renderChunk(chunk, out, done)
            nowFrame += chunk
            done += chunk
        }
    }

    private fun trigger(note: NoteEvent) {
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
        if (pick < 0 || !voices[pick].begin(note)) dropped.addAndFetch(1)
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

    private fun isBetterVictim(candidate: TechnoVoice, current: TechnoVoice): Boolean =
        if (candidate.isReleasing) candidate.age > current.age else candidate.loudness < current.loudness

    private fun renderChunk(n: Int, out: FloatArray, offset: Int) {
        texture.ease(n)
        easeOutputMode(n)

        dryL.fill(0f, 0, n)
        dryR.fill(0f, 0, n)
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
        if (binauralMix < MIX_SNAP) binauralMix = 0f else if (binauralMix > 1f - MIX_SNAP) binauralMix = 1f
    }

    private fun mixVoice(v: TechnoVoice, n: Int) {
        v.render(n, mono, texture.brightness, texture.detune)
        val g = texture.layer(v.kind)
        val gl = v.panLeft * g
        val gr = v.panRight * g
        val sg = v.send * g
        val outL = if (v.isDuckTarget) duckL else dryL
        val outR = if (v.isDuckTarget) duckR else dryR
        if (binauralMix > 0f && v.kind != Voice.Kick && v.kind != Voice.Sub) {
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
        reverb.setRt60(MIN_RT60 + (MAX_RT60 - MIN_RT60) * texture.reverbSize.toDouble())
        reverb.process(sendBus, wetL, wetR, n)

        val wet = texture.reverbWet * WET_GAIN
        val delayReturn = DELAY_RETURN_BASE + DELAY_RETURN_SPAN * texture.reverbWet
        val feedback = (DELAY_FEEDBACK_BASE + DELAY_FEEDBACK_SPAN * texture.brightness)
            .coerceIn(DELAY_FEEDBACK_MIN, DELAY_FEEDBACK_MAX)
        val dL = delaySamplesL.toFloat()
        val dR = delaySamplesR.toFloat()

        for (i in 0 until n) {
            // Stereo ping-pong dub delay with warm lowpass feedback and denormal protection.
            denormalSign = -denormalSign
            val floor = DENORMAL_FLOOR * denormalSign
            val tapL = delayFilterL.lowPass(delayL.read(dL))
            val tapR = delayFilterR.lowPass(delayR.read(dR))
            delayL.write(sendBus[i] + tapR * feedback + floor)
            delayR.write(sendBus[i] * DELAY_RIGHT_SEND_SCALE + tapL * feedback - floor)

            // Sidechain ducking triggered by Kick hits.
            val duckGain = 1f - SIDECHAIN_DEPTH * sidechainEnv
            sidechainEnv *= sidechainDecay
            if (sidechainEnv < MIX_SNAP) sidechainEnv = 0f

            val l = dryL[i] + (duckL[i] + wetL[i] * wet + tapL * delayReturn) * duckGain
            val r = dryR[i] + (duckR[i] + wetR[i] * wet + tapR * delayReturn) * duckGain
            val satL = tanh((l * BUS_DRIVE).toDouble()).toFloat() * MASTER_GAIN
            val satR = tanh((r * BUS_DRIVE).toDouble()).toFloat() * MASTER_GAIN
            limiter.process(satL, satR, limited)
            val o = (offset + i) * 2
            out[o] = limited[0]
            out[o + 1] = limited[1]
        }
    }

    companion object {
        const val VOICE_COUNT = 24
        private const val MAX_CHUNK = 64
        private const val NOTE_RING = 4096
        private const val CONTROL_RING = 256
        private const val PENDING_NOTES = 2048
        private const val PENDING_CONTROLS = 128

        private const val VOICE_SEED = 0x7ec0123
        private const val VOICE_SEED_STRIDE = 7919
        private const val OUTPUT_MODE_SECONDS = 0.25f
        private const val MIX_SNAP = 1.0e-4f

        private const val MIN_RT60 = 1.4
        private const val MAX_RT60 = 3.8
        private const val REVERB_INPUT_GAIN = 0.28f
        private const val WET_GAIN = 0.72f

        // Dotted 8th (~357 ms) left and 8th (~238 ms) right at the neutral 126 BPM. The times are fixed, so the echo
        // drifts against the beat when the mood moves the tempo.
        private const val DELAY_PAD_SAMPLES = 16
        private const val DELAY_LEFT_SECONDS = 0.357
        private const val DELAY_RIGHT_SECONDS = 0.238
        private const val DELAY_LP_HZ = 2600.0
        private const val DELAY_LP_Q = 0.75f
        private const val DELAY_FEEDBACK_BASE = 0.28f
        private const val DELAY_FEEDBACK_SPAN = 0.22f
        private const val DELAY_FEEDBACK_MIN = 0.1f
        private const val DELAY_FEEDBACK_MAX = 0.58f
        private const val DELAY_RETURN_BASE = 0.28f
        private const val DELAY_RETURN_SPAN = 0.22f
        private const val DELAY_RIGHT_SEND_SCALE = 0.5f

        private const val SIDECHAIN_DEPTH = 0.42f
        private const val SIDECHAIN_RELEASE_SECONDS = 0.22
        private const val BUS_DRIVE = 1.15f
        private const val MASTER_GAIN = 0.78f
    }
}
