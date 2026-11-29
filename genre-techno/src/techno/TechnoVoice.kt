package org.meshtastic.aether.techno

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.Adsr
import org.meshtastic.aether.synth.BinauralPanner
import org.meshtastic.aether.synth.FmPair
import org.meshtastic.aether.synth.PolyBlepOsc
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SineOsc
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.clamp
import org.meshtastic.aether.synth.semitonesToRatio
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tanh

private const val FADE_SECONDS = 0.004
private const val LOWEST_HZ = 20.0
private const val HIGHEST_SHARE_OF_RATE = 0.45
private const val PAN_TO_ANGLE = PI.toFloat() / 4f
private const val MIN_CUTOFF = 0.001
private const val MAX_CUTOFF = 0.44
private const val TEXTURE_BRIGHT_SHARE = 0.35f
private const val NOTE_BRIGHT_SHARE = 0.65f
private const val BASE_DETUNE_CENTS = 3.0
private const val CENTS_PER_SEMITONE = 100.0
private const val THREE_SAW_MIX = 0.33f
private const val PHASE_THIRD = 0.33
private const val PHASE_TWO_THIRDS = 0.66
private const val HALF = 0.5

// Kick.
private const val KICK_ATTACK = 0.001f
private const val KICK_DECAY_SCALE = 1.4f
private const val KICK_DECAY_MIN = 0.14f
private const val KICK_DECAY_MAX = 0.42f
private const val KICK_RELEASE = 0.04f
private const val KICK_START_MULTIPLIER = 3.6
private const val KICK_PITCH_DECAY_SEC = 0.032
private const val KICK_CLICK_DECAY_SEC = 0.0025
private const val KICK_CLICK_GAIN = 0.35f
private const val KICK_DRIVE = 1.6f
private const val KICK_OUT_GAIN = 0.92f

// Snare.
private const val SNARE_ATTACK = 0.001f
private const val SNARE_DECAY_MIN = 0.10f
private const val SNARE_DECAY_MAX = 0.28f
private const val SNARE_RELEASE = 0.03f
private const val SNARE_PITCH_MULTIPLIER = 1.8
private const val SNARE_PITCH_DECAY_SEC = 0.025
private const val SNARE_BODY_DECAY_SEC = 0.09
private const val SNARE_OVERTONE_RATIO = 1.68
private const val SNARE_OVERTONE_MIX = 0.45f
private const val SNARE_SNAP_CUTOFF_HZ = 2200.0
private const val SNARE_SNAP_BRIGHT_HZ = 2000.0
private const val SNARE_SNAP_Q = 0.85f
private const val SNARE_BODY_GAIN = 0.55f
private const val SNARE_NOISE_GAIN = 0.72f

// Clap.
private const val CLAP_ATTACK = 0.001f
private const val CLAP_DECAY_SCALE = 1.2f
private const val CLAP_DECAY_MIN = 0.12f
private const val CLAP_DECAY_MAX = 0.30f
private const val CLAP_RELEASE = 0.04f
private const val CLAP_BURST_MS = 0.010
private const val CLAP_BURST_COUNT = 3
private const val CLAP_BURST_DROP = 0.7f
private const val CLAP_FILTER_HZ = 1250.0
private const val CLAP_FILTER_BRIGHT_HZ = 500.0
private const val CLAP_FILTER_Q = 1.6f
private const val CLAP_GAIN = 0.85f

// Metallic hi-hats.
private const val HAT_ATTACK = 0.0005f
private const val HAT_RELEASE = 0.015f
private const val HAT_OPEN_SCALE = 1.3f
private const val HAT_OPEN_MIN = 0.18f
private const val HAT_OPEN_MAX = 0.55f
private const val HAT_CLOSED_SCALE = 0.7f
private const val HAT_CLOSED_MIN = 0.025f
private const val HAT_CLOSED_MAX = 0.09f
private const val HAT_BASE_HZ = 310.0
private const val HAT_HP_HZ = 6800.0
private const val HAT_HP_BRIGHT_HZ = 1800.0
private const val HAT_HP_Q = 0.9f
private const val HAT_METAL_MIX = 0.45f
private const val HAT_NOISE_MIX = 0.55f
private const val HAT_GAIN = 0.55f

// Acid 303.
private const val ACID_ATTACK = 0.002f
private const val ACID_RELEASE = 0.045f
private const val ACID_SAW_MIX = 0.72f
private const val ACID_SQUARE_MIX = 0.28f
private const val ACID_BASE_CUTOFF_HZ = 140.0
private const val ACID_ENV_SPAN_HZ = 4200.0
private const val ACID_ENV_FLOOR = 0.25f
private const val ACID_ENV_BRIGHT_SCALE = 0.75f
private const val ACID_ENV_DECAY_SEC = 0.14
private const val ACID_Q_FLOOR = 1.6f
private const val ACID_Q_RANGE = 3.2f
private const val ACID_DRIVE = 1.7f
private const val ACID_GAIN = 0.52f

// Dub chord stab.
private const val STAB_ATTACK = 0.003f
private const val STAB_RELEASE = 0.14f
private const val STAB_MINOR_THIRD_RATIO = 1.189207115002721
private const val STAB_FIFTH_RATIO = 1.4983070768766815
private const val STAB_BASE_CUTOFF_HZ = 260.0
private const val STAB_ENV_SPAN_HZ = 3600.0
private const val STAB_ENV_DECAY_SEC = 0.18
private const val STAB_Q = 1.4f
private const val STAB_GAIN = 0.42f

// Perc.
private const val PERC_ATTACK = 0.001f
private const val PERC_DECAY_MIN = 0.06f
private const val PERC_DECAY_MAX = 0.24f
private const val PERC_RELEASE = 0.02f
private const val PERC_FM_RATIO = 2.41
private const val PERC_PITCH_SWEEP = 1.4
private const val PERC_PITCH_DECAY_SEC = 0.022
private const val PERC_FM_BASE = 0.8f
private const val PERC_FM_SPAN = 3.2f
private const val PERC_GAIN = 0.55f
private const val FALLBACK_ATTACK = 0.002f
private const val FALLBACK_DECAY_MIN = 0.08f
private const val FALLBACK_DECAY_MAX = 0.5f
private const val FALLBACK_RELEASE = 0.05f
private const val FALLBACK_FM_INDEX = 1.5f

// Sub, Pad, Breath.
private const val SUB_ATTACK = 0.006f
private const val SUB_RELEASE = 0.06f
private const val SUB_FUNDAMENTAL = 0.85f
private const val SUB_OCTAVE = 0.12f
private const val SUB_GAIN = 0.72f
private const val PAD_ATTACK_SHARE = 0.25f
private const val PAD_ATTACK_MIN = 0.08f
private const val PAD_ATTACK_MAX = 1.2f
private const val PAD_RELEASE_SHARE = 0.35f
private const val PAD_RELEASE_MIN = 0.15f
private const val PAD_RELEASE_MAX = 1.8f
private const val PAD_DETUNE_CENTS = 12.0
private const val PAD_CUTOFF_HZ = 280.0
private const val PAD_CUTOFF_SPAN_HZ = 2600.0
private const val PAD_FILTER_Q = 0.85f
private const val PAD_GAIN = 0.36f
private const val BREATH_ATTACK_SHARE = 0.3f
private const val BREATH_ATTACK_MIN = 0.04f
private const val BREATH_ATTACK_MAX = 0.4f
private const val BREATH_RELEASE_SHARE = 0.4f
private const val BREATH_RELEASE_MIN = 0.08f
private const val BREATH_RELEASE_MAX = 0.6f
private const val BREATH_CUTOFF_HZ = 700.0
private const val BREATH_CUTOFF_SPAN_HZ = 4200.0
private const val BREATH_FILTER_Q = 2.2f
private const val BREATH_GAIN = 0.38f

private val HAT_RATIOS = doubleArrayOf(1.0, 1.342, 1.617, 1.926, 2.502, 2.66)

private fun normCutoff(hz: Double, sampleRate: Double): Float =
    clamp(hz / sampleRate, MIN_CUTOFF, MAX_CUTOFF).toFloat()

/** One polyphonic slot for [TechnoSynth]; allocates nothing in [render]. */
internal class TechnoVoice(private val sampleRate: Int, seed: Int) {
    private val sr = sampleRate.toDouble()
    private val rng = Rng(seed)
    private val env = Adsr(sampleRate)
    private val filter = Svf()
    private val osc1 = PolyBlepOsc()
    private val osc2 = PolyBlepOsc()
    private val osc3 = PolyBlepOsc()
    private val sine1 = SineOsc()
    private val sine2 = SineOsc()
    private val fm = FmPair()
    private val hatPhases = DoubleArray(HAT_RATIOS.size)

    val binaural = BinauralPanner(sampleRate)
    var lateral = 0f
        private set
    var active = false
        private set
    var kind = Voice.Kick
        private set
    var panLeft = 1f
        private set
    var panRight = 1f
        private set
    var send = 0f
        private set
    var age = 0L
        private set

    val loudness: Float get() = env.level * amp
    val isAttacking: Boolean get() = env.isAttacking
    val isReleasing: Boolean get() = env.isReleasing
    val isFading: Boolean get() = fading
    val isDuckTarget: Boolean get() = kind == Voice.Pad || kind == Voice.Stab || kind == Voice.Breath

    private var pending: NoteEvent? = null
    private var fading = false
    private var fadeGain = 1f
    private val fadeStep = (1.0 / (sampleRate * FADE_SECONDS)).toFloat()
    private var framesLeft = 0L
    private var freq = 50.0
    private var amp = 0f
    private var bright = 0.5f

    private var auxEnv = 0f
    private var auxDecay = 0.99f
    private var bodyEnv = 0f
    private var bodyDecay = 0.99f
    private var clickEnv = 0f
    private var clickDecay = 0.95f
    private var sampleIndex = 0
    private var blockTex = 0.5f
    private var ratioUp = 1.0
    private var ratioDown = 1.0

    /** Starts [note], fading any active note out over [FADE_SECONDS] first. */
    fun begin(note: NoteEvent): Boolean {
        if (fading) return false
        if (active) {
            pending = note
            fading = true
            fadeGain = 1f
        } else {
            start(note)
        }
        return true
    }

    /** Chokes this voice smoothly over [FADE_SECONDS] (used when a closed hi-hat cuts an open hi-hat). */
    fun choke() {
        if (!active || fading) return
        pending = null
        fading = true
        fadeGain = 1f
    }

    private fun start(note: NoteEvent) {
        kind = note.voice
        freq = clamp(note.pitchHz, LOWEST_HZ, sr * HIGHEST_SHARE_OF_RATE)
        amp = clamp(note.velocity, 0f, 1f)
        bright = clamp(note.brightness, 0f, 1f)
        framesLeft = max(note.durationFrames, 1L)
        val durSec = (framesLeft / sr).toFloat()
        val pan = clamp(note.pan, -1f, 1f)
        val angle = (pan + 1f) * PAN_TO_ANGLE
        panLeft = cos(angle)
        panRight = sin(angle)
        lateral = (pan / Ornaments.MAX_PAN).coerceIn(-1f, 1f)
        binaural.reset()
        send = clamp(note.reverbSend, 0f, 1f)
        filter.reset()
        sampleIndex = 0
        if (kind.isPercussion) configurePercussion(durSec) else configureSynth(durSec)
        active = true
        age = 0L
    }

    private fun configurePercussion(durSec: Float) {
        when (kind) {
            Voice.Kick -> {
                val decay = clamp(durSec * KICK_DECAY_SCALE, KICK_DECAY_MIN, KICK_DECAY_MAX)
                env.trigger(KICK_ATTACK, decay, 0f, KICK_RELEASE)
                sine1.reset(0.0)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * KICK_PITCH_DECAY_SEC)).toFloat()
                clickEnv = 1f
                clickDecay = exp(-1.0 / (sr * KICK_CLICK_DECAY_SEC)).toFloat()
            }
            Voice.Snare -> {
                env.trigger(SNARE_ATTACK, clamp(durSec, SNARE_DECAY_MIN, SNARE_DECAY_MAX), 0f, SNARE_RELEASE)
                sine1.reset(0.0)
                sine2.reset(0.0)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * SNARE_PITCH_DECAY_SEC)).toFloat()
                bodyEnv = 1f
                bodyDecay = exp(-1.0 / (sr * SNARE_BODY_DECAY_SEC)).toFloat()
                filter.setFq(normCutoff(SNARE_SNAP_CUTOFF_HZ + SNARE_SNAP_BRIGHT_HZ * bright, sr), SNARE_SNAP_Q)
            }
            Voice.Clap -> {
                val decay = clamp(durSec * CLAP_DECAY_SCALE, CLAP_DECAY_MIN, CLAP_DECAY_MAX)
                env.trigger(CLAP_ATTACK, decay, 0f, CLAP_RELEASE)
                filter.setFq(normCutoff(CLAP_FILTER_HZ + CLAP_FILTER_BRIGHT_HZ * bright, sr), CLAP_FILTER_Q)
            }
            Voice.HiHatClosed, Voice.HiHatOpen -> {
                val decay = if (kind == Voice.HiHatOpen) {
                    clamp(durSec * HAT_OPEN_SCALE, HAT_OPEN_MIN, HAT_OPEN_MAX)
                } else {
                    clamp(durSec * HAT_CLOSED_SCALE, HAT_CLOSED_MIN, HAT_CLOSED_MAX)
                }
                env.trigger(HAT_ATTACK, decay, 0f, HAT_RELEASE)
                for (i in hatPhases.indices) hatPhases[i] = 0.0
                filter.setFq(normCutoff(HAT_HP_HZ + HAT_HP_BRIGHT_HZ * bright, sr), HAT_HP_Q)
            }
            else -> {
                env.trigger(PERC_ATTACK, clamp(durSec, PERC_DECAY_MIN, PERC_DECAY_MAX), 0f, PERC_RELEASE)
                fm.reset()
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * PERC_PITCH_DECAY_SEC)).toFloat()
            }
        }
    }

    private fun configureSynth(durSec: Float) {
        when (kind) {
            Voice.Acid -> {
                env.gate(ACID_ATTACK, ACID_RELEASE)
                osc1.reset(0.0)
                osc2.reset(0.0)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * ACID_ENV_DECAY_SEC)).toFloat()
            }
            Voice.Stab -> {
                env.gate(STAB_ATTACK, STAB_RELEASE)
                osc1.reset(0.0)
                osc2.reset(PHASE_THIRD)
                osc3.reset(PHASE_TWO_THIRDS)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * STAB_ENV_DECAY_SEC)).toFloat()
            }
            Voice.Sub -> {
                env.gate(SUB_ATTACK, SUB_RELEASE)
                sine1.reset(0.0)
                sine2.reset(0.0)
            }
            Voice.Pad -> {
                val att = clamp(durSec * PAD_ATTACK_SHARE, PAD_ATTACK_MIN, PAD_ATTACK_MAX)
                val rel = clamp(durSec * PAD_RELEASE_SHARE, PAD_RELEASE_MIN, PAD_RELEASE_MAX)
                env.gate(att, rel)
                osc1.reset(0.0)
                osc2.reset(PHASE_THIRD)
                osc3.reset(PHASE_TWO_THIRDS)
            }
            Voice.Breath -> {
                val att = clamp(durSec * BREATH_ATTACK_SHARE, BREATH_ATTACK_MIN, BREATH_ATTACK_MAX)
                val rel = clamp(durSec * BREATH_RELEASE_SHARE, BREATH_RELEASE_MIN, BREATH_RELEASE_MAX)
                env.gate(att, rel)
                filter.setFq(normCutoff(BREATH_CUTOFF_HZ + BREATH_CUTOFF_SPAN_HZ * bright, sr), BREATH_FILTER_Q)
            }
            else -> {
                val decay = clamp(durSec, FALLBACK_DECAY_MIN, FALLBACK_DECAY_MAX)
                env.trigger(FALLBACK_ATTACK, decay, 0f, FALLBACK_RELEASE)
                fm.reset()
            }
        }
    }

    /** Renders [n] mono samples into [out]; allocates nothing. */
    fun render(n: Int, out: FloatArray, texBrightness: Float, texDetune: Float) {
        if (!active) {
            out.fill(0f, 0, n)
            return
        }
        blockTex = clamp(TEXTURE_BRIGHT_SHARE * texBrightness + NOTE_BRIGHT_SHARE * bright, 0f, 1f)
        val detuneCents = BASE_DETUNE_CENTS + PAD_DETUNE_CENTS * texDetune
        ratioUp = semitonesToRatio(detuneCents / CENTS_PER_SEMITONE)
        ratioDown = 1.0 / ratioUp
        if (kind == Voice.Pad) {
            filter.setFq(normCutoff(PAD_CUTOFF_HZ + PAD_CUTOFF_SPAN_HZ * blockTex * blockTex, sr), PAD_FILTER_Q)
        }

        var fadeDone = false
        for (i in 0 until n) {
            if (framesLeft > 0L) {
                framesLeft--
                if (framesLeft == 0L) env.release()
            }
            var s = if (kind.isPercussion) nextPercussionSample(env.next()) else nextSynthSample(env.next())
            if (fading) {
                fadeGain -= fadeStep
                if (fadeGain <= 0f) {
                    fadeGain = 0f
                    fadeDone = true
                }
                s *= fadeGain
            }
            out[i] = s * amp
            sampleIndex++
        }
        age += n
        endBlock(fadeDone)
    }

    private fun nextPercussionSample(e: Float): Float = when (kind) {
        Voice.Kick -> {
            val instHz = freq * (1.0 + (KICK_START_MULTIPLIER - 1.0) * auxEnv.toDouble())
            auxEnv *= auxDecay
            val click = rng.nextSigned() * clickEnv * KICK_CLICK_GAIN
            clickEnv *= clickDecay
            tanh(((sine1.next(instHz / sr) + click) * KICK_DRIVE).toDouble()).toFloat() * e * KICK_OUT_GAIN
        }
        Voice.Snare -> {
            val bodyHz = freq * (1.0 + (SNARE_PITCH_MULTIPLIER - 1.0) * auxEnv.toDouble())
            auxEnv *= auxDecay
            val tone = sine1.next(bodyHz / sr) + SNARE_OVERTONE_MIX * sine2.next(bodyHz * SNARE_OVERTONE_RATIO / sr)
            val body = tone * bodyEnv * SNARE_BODY_GAIN
            bodyEnv *= bodyDecay
            body + filter.highPass(rng.nextSigned()) * e * SNARE_NOISE_GAIN
        }
        Voice.Clap -> {
            val burstPeriod = (sr * CLAP_BURST_MS).toInt().coerceAtLeast(1)
            val burstIndex = sampleIndex / burstPeriod
            val burstEnv = if (burstIndex < CLAP_BURST_COUNT) {
                1f - (sampleIndex % burstPeriod).toFloat() / burstPeriod * CLAP_BURST_DROP
            } else {
                e
            }
            filter.bandPass(rng.nextSigned()) * burstEnv * CLAP_GAIN
        }
        Voice.HiHatClosed, Voice.HiHatOpen -> {
            var metal = 0f
            for (i in hatPhases.indices) {
                val p = hatPhases[i] + (HAT_BASE_HZ * HAT_RATIOS[i]) / sr
                hatPhases[i] = if (p >= 1.0) p - 1.0 else p
                metal += if (hatPhases[i] < HALF) 1f else -1f
            }
            val raw = (metal / hatPhases.size) * HAT_METAL_MIX + rng.nextSigned() * HAT_NOISE_MIX
            filter.highPass(raw) * e * HAT_GAIN
        }
        else -> {
            val f = (freq * (1.0 + PERC_PITCH_SWEEP * auxEnv.toDouble())) / sr
            auxEnv *= auxDecay
            fm.next(f, PERC_FM_RATIO, (PERC_FM_BASE + PERC_FM_SPAN * blockTex) * e) * e * PERC_GAIN
        }
    }

    private fun nextSynthSample(e: Float): Float = when (kind) {
        Voice.Acid -> {
            val f = freq / sr
            val raw = osc1.saw(f) * ACID_SAW_MIX + osc2.square(f * HALF, HALF) * ACID_SQUARE_MIX
            val cutoffHz = ACID_BASE_CUTOFF_HZ +
                ACID_ENV_SPAN_HZ * (ACID_ENV_FLOOR + ACID_ENV_BRIGHT_SCALE * blockTex) * auxEnv
            auxEnv *= auxDecay
            filter.setFq(normCutoff(cutoffHz, sr), ACID_Q_FLOOR + ACID_Q_RANGE * blockTex)
            tanh((filter.lowPass(raw) * ACID_DRIVE).toDouble()).toFloat() * e * ACID_GAIN
        }
        Voice.Stab -> {
            val f = freq / sr
            val raw = (osc1.saw(f) + osc2.saw(f * STAB_MINOR_THIRD_RATIO) + osc3.saw(f * STAB_FIFTH_RATIO)) *
                THREE_SAW_MIX
            val cutoffHz = STAB_BASE_CUTOFF_HZ + STAB_ENV_SPAN_HZ * blockTex * auxEnv
            auxEnv *= auxDecay
            filter.setFq(normCutoff(cutoffHz, sr), STAB_Q)
            filter.lowPass(raw) * e * STAB_GAIN
        }
        Voice.Sub -> (sine1.next(freq / sr) * SUB_FUNDAMENTAL + sine2.next(2.0 * freq / sr) * SUB_OCTAVE) * e * SUB_GAIN
        Voice.Pad -> {
            val f = freq / sr
            val raw = (osc1.saw(f) + osc2.saw(f * ratioUp) + osc3.saw(f * ratioDown)) * THREE_SAW_MIX
            filter.lowPass(raw) * e * PAD_GAIN
        }
        Voice.Breath -> filter.bandPass(rng.nextSigned()) * e * BREATH_GAIN
        else -> fm.next(freq / sr, PERC_FM_RATIO, FALLBACK_FM_INDEX * e) * e * PERC_GAIN
    }

    private fun endBlock(fadeDone: Boolean) {
        if (fading) {
            if (fadeDone) {
                fading = false
                active = false
                val p = pending
                pending = null
                if (p != null) start(p)
            }
        } else if (env.isIdle) {
            active = false
        }
    }
}
