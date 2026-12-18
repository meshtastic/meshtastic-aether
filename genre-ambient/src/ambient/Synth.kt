package org.meshtastic.aether.ambient
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.Ensemble
import org.meshtastic.aether.synth.PeakLimiter
import org.meshtastic.aether.synth.PitchShifter
import org.meshtastic.aether.synth.QueuedSynth
import org.meshtastic.aether.synth.Reverb
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SpeakerBus
import org.meshtastic.aether.synth.SpeakerPanner
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.noiseLevelFor
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.math.exp

/**
 * The ambient genre's synthesizer, timing its events sample-accurately through [QueuedSynth]. The render path
 * allocates nothing.
 */
@OptIn(ExperimentalAtomicApi::class)
class Synth(val sampleRate: Int, override val layout: ChannelLayout = ChannelLayout.Stereo) : QueuedSynth(sampleRate) {
    private val bus = SpeakerBus(sampleRate, layout, MAX_CHUNK)
    private val channels = layout.channels
    private val voices = Array(VOICE_COUNT) {
        SynthVoice(sampleRate, VOICE_SEED + it * VOICE_SEED_STRIDE, SpeakerPanner(layout))
    }

    private val limiter = PeakLimiter(sampleRate, layout.channels)
    private val reverb = Reverb(sampleRate)
    private val ensemble = Ensemble(sampleRate)
    private val shifter = PitchShifter(sampleRate)
    private val noiseRng = Rng(NOISE_SEED)
    private val noiseScale = noiseLevelFor(sampleRate)
    private val noiseFilter = Svf()
    private val airFilter1 = Svf()
    private val airFilter2 = Svf()
    private val shimmerLp = Svf()
    private val shimmerFbRing = FloatArray(SHIMMER_FB_DELAY)
    private var shimmerFbPos = 0
    private var ornamentEnv = 0f
    private val duckAttack = 1f - exp(-1f / (sampleRate * DUCK_ATTACK_SEC))
    private val duckRelease = 1f - exp(-1f / (sampleRate * DUCK_RELEASE_SEC))

    private val mono = FloatArray(MAX_CHUNK)
    private val dryL = bus.dry[0]
    private val dryR = bus.dry[1]
    private val padL = FloatArray(MAX_CHUNK)
    private val padR = FloatArray(MAX_CHUNK)
    private val sendBus = FloatArray(MAX_CHUNK)
    private val wetL = FloatArray(MAX_CHUNK)
    private val wetR = FloatArray(MAX_CHUNK)
    private val shifted = FloatArray(2)
    private val rearWet = if (bus.isSurround) FloatArray(2 * MAX_CHUNK) else null
    private val frame = FloatArray(channels)
    private val beds = SpeakerBus.Beds()
    private val earL = FloatArray(MAX_CHUNK)
    private val earR = FloatArray(MAX_CHUNK)

    /**
     * Headphones place dry voices to the side of the head instead of panning them; set from any thread, eased in over
     * the next chunks.
     */
    @kotlin.concurrent.Volatile
    override var headphones = false
    private var binauralMix = 0f

    /** Non-finite master samples replaced by silence. */
    internal val nonFiniteHits: Int get() = limiter.nonFiniteHits

    internal val activeVoices: Int get() = voices.count { it.active }

    /** Notes accepted from the rings that are still waiting for their frame. */
    internal val pendingNoteTotal: Int get() = pendingNotes

    /** Pitch of every sounding voice that is not on its way out, in voice order. */
    internal fun soundingPitches(): DoubleArray =
        voices.filter { it.active && !it.isFading }.map { it.pitchHz }.toDoubleArray()

    init {
        reverb.rear = rearWet
        noiseFilter.setFq((NOISE_CUTOFF_HZ / sampleRate).toFloat(), NOISE_Q)
        airFilter1.setFq((AIR_DEFAULT_HZ1 / sampleRate).toFloat(), AIR_Q)
        airFilter2.setFq((AIR_DEFAULT_HZ2 / sampleRate).toFloat(), AIR_Q)
        shimmerLp.setFq((SHIMMER_FB_LP_HZ / sampleRate).toFloat(), NOISE_Q)
        reverb.inputGain = INPUT_GAIN
        texture.applyNow()
    }

    override fun trigger(note: NoteEvent) {
        for (v in voices) {
            if (continues(v, note) && v.begin(note, carryOn = true)) return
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

    /**
     * Picks the voice to steal, or -1. Never a voice that is attacking or already fading. In order: the oldest
     * releasing ornament, the quietest other ornament, then (only if no ornament qualifies) the same two choices among
     * the Drone and Pad bed.
     */
    private fun pickVictim(): Int {
        var best = -1
        var bestTier = Int.MAX_VALUE
        for (i in voices.indices) {
            val v = voices[i]
            if (v.isFading || v.isAttacking) continue
            val tier = (if (v.isBed) 2 else 0) + (if (v.isReleasing) 0 else 1)
            if (tier < bestTier || (tier == bestTier && v.isBetterVictimThan(voices[best]))) {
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
        padL.fill(0f, 0, n)
        padR.fill(0f, 0, n)
        sendBus.fill(0f, 0, n)

        for (v in voices) {
            if (v.active) mixVoice(v, n)
        }
        if (texture.noise > NOISE_GATE) addNoise(n)
        mixMaster(n, out, offset)
    }

    /** Glides [binauralMix] toward the current output mode, snapping to the end once it is inaudibly close. */
    private fun easeOutputMode(n: Int) {
        val target = if (headphones) 1f else 0f
        binauralMix += (target - binauralMix) * (1f - exp(-n.toFloat() / (sampleRate * OUTPUT_MODE_SECONDS)))
        if (binauralMix < MIX_SNAP) {
            binauralMix = 0f
        } else if (binauralMix > 1f - MIX_SNAP) {
            binauralMix = 1f
        }
    }

    /** Renders [v] and adds it to the pad bus, or to the dry bus panned or placed for headphones, and to the send. */
    private fun mixVoice(v: SynthVoice, n: Int) {
        v.render(n, mono, texture.brightness, texture.detune)
        val meshBed = v.fromNode && (v.kind == Voice.Drone || v.kind == Voice.Shimmer)
        val g = if (meshBed) 1f else texture.layer(v.kind)
        val pad = v.kind == Voice.Pad || v.kind == Voice.Drone || v.kind == Voice.Shimmer || v.kind == Voice.Choir
        val gl = v.panLeft * g
        val gr = v.panRight * g
        val sg = v.send * g
        if (pad) {
            for (i in 0 until n) {
                padL[i] += mono[i] * gl
                padR[i] += mono[i] * gr
                sendBus[i] += mono[i] * sg
            }
        } else if (bus.isSurround) {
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

    private fun addNoise(n: Int) {
        val level = texture.noise * NOISE_LEVEL
        val root = texture.rootHz.toDouble().coerceIn(AIR_ROOT_MIN_HZ, AIR_ROOT_MAX_HZ)
        val f1 = (root * AIR_FIFTH_HARMONIC).coerceIn(AIR_MIN_HZ, AIR_MAX_HZ)
        val f2 = (root * AIR_OCTAVE_HARMONIC).coerceIn(AIR_MIN_HZ, AIR_MAX_HZ)
        airFilter1.setFq((f1 / sampleRate).toFloat(), AIR_Q)
        airFilter2.setFq((f2 / sampleRate).toFloat(), AIR_Q)
        for (i in 0 until n) {
            val raw = noiseRng.nextSigned() * noiseScale
            val lp = noiseFilter.lowPass(raw)
            val air = (airFilter1.bandPass(raw) + airFilter2.bandPass(raw)) * AIR_PAIR_SCALE
            val s = (lp * NOISE_LP_SHARE + air * NOISE_AIR_SHARE) * level
            dryL[i] += s
            dryR[i] += s
            sendBus[i] += s * NOISE_SEND
        }
    }

    /** Chorus on the pads, soft warmth, reverb and feedback shimmer on the send, then limiter into [out]. */
    private fun mixMaster(n: Int, out: FloatArray, offset: Int) {
        val detune = texture.detune
        ensemble.amount = detune * ENSEMBLE_AMOUNT
        ensemble.depth = ENSEMBLE_DEPTH_FLOOR + ENSEMBLE_DEPTH_RANGE * detune
        ensemble.process(padL, padR, n)

        val warmth = PAD_WARMTH_BASE + PAD_WARMTH_RANGE * detune
        val shFb = texture.shimmer * SHIMMER_FEEDBACK
        for (i in 0 until n) {
            val dryMag = maxOf(abs(dryL[i]), abs(dryR[i]))
            val coeff = if (dryMag > ornamentEnv) duckAttack else duckRelease
            ornamentEnv += (dryMag - ornamentEnv) * coeff
            val duck = (1f / (1f + DUCK_DEPTH * ornamentEnv)).coerceAtLeast(DUCK_FLOOR)
            padL[i] = softWarm(padL[i], warmth) * duck
            padR[i] = softWarm(padR[i], warmth) * duck
            if (shFb > 0f) {
                sendBus[i] += shimmerFbRing[shimmerFbPos] * shFb
            }
            shimmerFbPos = (shimmerFbPos + 1) and SHIMMER_FB_MASK
        }

        reverb.setRt60(rt60ForSize(texture.reverbSize))
        reverb.process(sendBus, wetL, wetR, n)

        val wet = texture.reverbWet * WET_GAIN
        val sh = texture.shimmer * wet
        var writePos = (shimmerFbPos - n) and SHIMMER_FB_MASK
        for (i in 0 until n) {
            shifter.process(wetL[i], wetR[i], shifted)
            val fbSample = shimmerLp.lowPass((shifted[0] + shifted[1]) * SHIMMER_FB_MONO + DENORMAL_FLOOR)
            shimmerFbRing[writePos] = fbSample.coerceIn(-1f, 1f)
            writePos = (writePos + 1) and SHIMMER_FB_MASK
            val l = dryL[i] + padL[i] + wetL[i] * wet + shifted[0] * sh
            val r = dryR[i] + padR[i] + wetR[i] * wet + shifted[1] * sh
            if (rearWet == null) {
                frame[0] = l * MASTER_GAIN
                frame[1] = r * MASTER_GAIN
            } else {
                beds.bedLeft = padL[i]
                beds.bedRight = padR[i]
                beds.wetLeft = wetL[i] * wet + shifted[0] * sh
                beds.wetRight = wetR[i] * wet + shifted[1] * sh
                beds.rearLeft = rearWet[2 * i] * wet
                beds.rearRight = rearWet[2 * i + 1] * wet
                bus.surround(i, frame, beds, MASTER_GAIN)
            }
            limiter.processFrame(frame, 0, out, (offset + i) * channels)
        }
    }

    private fun softWarm(x: Float, drive: Float): Float = x / (1f + drive * abs(x))

    companion object {
        const val VOICE_COUNT = 24

        /** Each voice's noise seed; the stride is prime so no two voices share a sequence. */
        private const val VOICE_SEED = 0x1234567
        private const val VOICE_SEED_STRIDE = 7919
        private const val NOISE_SEED = 0x5eed1234

        /** Time constant of the crossfade between stereo and headphones, so switching never clicks. */
        private const val OUTPUT_MODE_SECONDS = 0.3f

        /** Distance from either output mode at which the crossfade snaps to it. */
        private const val MIX_SNAP = 1.0e-4f
        private const val INPUT_GAIN = 0.3f
        private const val WET_GAIN = 1.0f

        /**
         * Ahead of the limiter: a busy mesh lands near -16 LUFS and a sparse one near -19 (docs/tools.md, Loudness),
         * so the limiter catches only the loudest peaks instead of holding the whole mix down.
         */
        private const val MASTER_GAIN = 0.58f

        // The noise texture: a low-passed hiss blended with harmonic air tuned to the key's fifth and octave.
        private const val NOISE_LEVEL = 0.08f
        private const val NOISE_CUTOFF_HZ = 3000.0
        private const val NOISE_Q = 0.7f
        private const val NOISE_GATE = 1.0e-4f
        private const val NOISE_SEND = 0.5f
        private const val AIR_DEFAULT_HZ1 = 392.0
        private const val AIR_DEFAULT_HZ2 = 523.0
        private const val AIR_MIN_HZ = 250.0
        private const val AIR_ROOT_MIN_HZ = 80.0
        private const val AIR_ROOT_MAX_HZ = 600.0
        private const val AIR_FIFTH_HARMONIC = 3.0
        private const val AIR_OCTAVE_HARMONIC = 4.0
        private const val AIR_MAX_HZ = 3200.0
        private const val AIR_Q = 2.0f
        private const val AIR_PAIR_SCALE = 0.65f
        private const val NOISE_LP_SHARE = 0.45f
        private const val NOISE_AIR_SHARE = 0.55f

        // Shimmer feedback: fixed-length delay ring so block size never changes the tail.
        private const val SHIMMER_FB_DELAY = 2048
        private const val SHIMMER_FB_MASK = SHIMMER_FB_DELAY - 1
        private const val SHIMMER_FEEDBACK = 0.11f
        private const val SHIMMER_FB_MONO = 0.5f
        private const val SHIMMER_FB_LP_HZ = 2600.0
        private const val DENORMAL_FLOOR = 1.0e-20f

        // Subtle pad-bus warmth and ornament-driven ducking for spectral clarity on busy meshes.
        private const val PAD_WARMTH_BASE = 0.10f
        private const val PAD_WARMTH_RANGE = 0.14f
        private const val DUCK_ATTACK_SEC = 0.02f
        private const val DUCK_RELEASE_SEC = 0.65f
        private const val DUCK_DEPTH = 1.5f
        private const val DUCK_FLOOR = 0.78f

        // The pad chorus follows the detune: wetter and deeper as it rises.
        private const val ENSEMBLE_AMOUNT = 0.6f
        private const val ENSEMBLE_DEPTH_FLOOR = 0.25f
        private const val ENSEMBLE_DEPTH_RANGE = 0.6f
    }
}

/** The voice to steal between two in the same tier: the older if releasing, otherwise the quieter. */
private fun SynthVoice.isBetterVictimThan(other: SynthVoice): Boolean =
    if (isReleasing) age > other.age else loudness < other.loudness

private const val MIN_RT60 = 10.0
private const val MAX_RT60 = 26.0

/** Reverb tail (seconds to fall 60 dB) for a `Texture.reverbSize` of 0..1. */
internal fun rt60ForSize(size: Float): Double = MIN_RT60 + (MAX_RT60 - MIN_RT60) * size.toDouble()

/** Two bed pitches this close (as a share of the pitch) are the same tone struck again. */
private const val SAME_PITCH = 1e-9

/**
 * Whether [note] is [v]'s sounding bed tone struck again: the same Pad, Drone or Shimmer, not a node's, at the same
 * pitch, pan and velocity. The voice then carries on instead of another starting, so the bed's tick never dips; a
 * note that differs in level starts its own voice rather than step this one.
 */
private fun continues(v: SynthVoice, note: NoteEvent): Boolean =
    v.active && !v.isFading && !v.fromNode && note.node == null && note.voice == v.kind &&
        (v.kind == Voice.Pad || v.kind == Voice.Drone || v.kind == Voice.Shimmer) &&
        abs(note.pitchHz - v.pitchHz) <= v.pitchHz * SAME_PITCH && note.pan.coerceIn(-1f, 1f) == v.pan &&
        note.velocity.coerceIn(0f, 1f) == v.velocity
