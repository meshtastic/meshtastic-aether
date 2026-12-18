package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice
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
private const val FIVE_SAW_MIX = 0.22f
private const val OUTER_DETUNE = 2.0
private const val PHASE_THIRD = 0.33
private const val PHASE_TWO_THIRDS = 0.66
private const val PHASE_FIFTH = 0.2
private const val PHASE_FOUR_FIFTHS = 0.8
private const val HALF = 0.5

// Kick.
private const val KICK_ATTACK = 0.001f
private const val KICK_DECAY_SCALE = 1.4f
private const val KICK_DECAY_MIN = 0.14f
private const val KICK_RELEASE = 0.04f
private const val KICK_PITCH_DECAY_SEC = 0.032
private const val KICK_CLICK_DECAY_SEC = 0.0025
private const val KICK_OUT_GAIN = 0.92f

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

// Acid: the offbeat bass, a short filtered saw.
private const val ACID_ATTACK = 0.002f
private const val ACID_RELEASE = 0.045f
private const val ACID_SAW_MIX = 0.72f
private const val ACID_SQUARE_MIX = 0.28f
private const val ACID_BASE_CUTOFF_HZ = 140.0
private const val ACID_ENV_FLOOR = 0.25f
private const val ACID_ENV_BRIGHT_SCALE = 0.75f
private const val ACID_GAIN = 0.52f

// Chord stab: root, fifth and octave, so it sits in any mode the harmony picks.
private const val STAB_ATTACK = 0.003f
private const val STAB_RELEASE = 0.3f
private const val STAB_OCTAVE_RATIO = 2.0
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
private const val PAD_FILTER_Q = 0.85f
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

// Snare (the build roll) and clap.
private const val SNARE_ATTACK = 0.001f
private const val SNARE_DECAY_MIN = 0.06f
private const val SNARE_DECAY_MAX = 0.16f
private const val SNARE_RELEASE = 0.02f
private const val SNARE_TONE_MIX = 0.35f
private const val SNARE_NOISE_MIX = 0.65f
private const val SNARE_HP_HZ = 1400.0
private const val SNARE_HP_Q = 0.7f
private const val SNARE_GAIN = 0.6f
private const val CLAP_ATTACK = 0.001f
private const val CLAP_DECAY_MIN = 0.08f
private const val CLAP_DECAY_MAX = 0.2f
private const val CLAP_RELEASE = 0.03f
private const val CLAP_BURST_SEC = 0.011
private const val CLAP_BURSTS = 3
private const val CLAP_Q = 1.6f
private const val CLAP_GAIN = 0.7f

// Pluck: the arp's saw pluck.
private const val PLUCK_ATTACK = 0.001f
private const val PLUCK_DECAY_MIN = 0.12f
private const val PLUCK_DECAY_MAX = 0.35f
private const val PLUCK_RELEASE = 0.05f
private const val PLUCK_CUTOFF_HZ = 400.0
private const val PLUCK_ENV_SPAN_HZ = 6000.0
private const val PLUCK_ENV_DECAY_SEC = 0.09
private const val PLUCK_Q = 1.2f
private const val PLUCK_GAIN = 0.4f

// Bell and glass: FM tones with long tails.
private const val BELL_ATTACK = 0.002f
private const val BELL_DECAY_MIN = 0.4f
private const val BELL_DECAY_MAX = 1.6f
private const val BELL_RELEASE = 0.2f
private const val BELL_RATIO = 3.5
private const val BELL_INDEX = 2.4f
private const val GLASS_RATIO = 7.0
private const val GLASS_INDEX = 1.2f
private const val BELL_GAIN = 0.4f

private val HAT_RATIOS = doubleArrayOf(1.0, 1.342, 1.617, 1.926, 2.502, 2.66)

private fun normCutoff(hz: Double, sampleRate: Double): Float = clamp(hz / sampleRate, MIN_CUTOFF, MAX_CUTOFF).toFloat()

/** One polyphonic slot for [StepSynth]; allocates nothing in [render]. */
internal class StepVoice(
    private val sampleRate: Int,
    seed: Int,
    private val tuning: StepTuning,
    private val panner: SpeakerPanner = SpeakerPanner(ChannelLayout.Stereo),
) {
    private val sr = sampleRate.toDouble()
    private val rng = Rng(seed)
    private val noise = noiseLevelFor(sampleRate)
    private val env = Adsr(sampleRate)
    private val filter = Svf()
    private val osc1 = PolyBlepOsc()
    private val osc2 = PolyBlepOsc()
    private val osc3 = PolyBlepOsc()
    private val osc4 = PolyBlepOsc()
    private val osc5 = PolyBlepOsc()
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

    /** The note's gain on each speaker of the synth's layout, from its azimuth or pan. */
    val gains = FloatArray(panner.layout.channels)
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
    private var clickEnv = 0f
    private var clickDecay = 0.95f
    private var blockTex = 0.5f
    private var ratioUp = 1.0
    private var ratioDown = 1.0
    private var ratioWide = 1.0
    private var burstFrames = 0.0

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
        val heading = Listener.heading
        val pan = clamp(Listener.turnedPan(note.pan, note.azimuth, heading), -1f, 1f)
        val angle = (pan + 1f) * PAN_TO_ANGLE
        panLeft = cos(angle)
        panRight = sin(angle)
        lateral = (pan / Ornaments.MAX_PAN).coerceIn(-1f, 1f)
        panner.gains(Listener.turnedAzimuth(note.azimuth, heading), pan, gains)
        binaural.reset()
        send = clamp(note.reverbSend, 0f, 1f)
        filter.reset()
        if (kind.isPercussion) configurePercussion(durSec) else configureSynth(durSec)
        active = true
        age = 0L
    }

    private fun configurePercussion(durSec: Float) {
        when (kind) {
            Voice.Kick -> {
                val decay = clamp(durSec * KICK_DECAY_SCALE, KICK_DECAY_MIN, tuning.kickDecayMax)
                env.trigger(KICK_ATTACK, decay, 0f, KICK_RELEASE)
                sine1.reset(0.0)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * KICK_PITCH_DECAY_SEC)).toFloat()
                clickEnv = 1f
                clickDecay = exp(-1.0 / (sr * KICK_CLICK_DECAY_SEC)).toFloat()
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

            Voice.Snare -> {
                env.trigger(SNARE_ATTACK, clamp(durSec, SNARE_DECAY_MIN, SNARE_DECAY_MAX), 0f, SNARE_RELEASE)
                sine1.reset(0.0)
                filter.setFq(normCutoff(SNARE_HP_HZ, sr), SNARE_HP_Q)
            }

            Voice.Clap -> {
                env.trigger(CLAP_ATTACK, clamp(durSec, CLAP_DECAY_MIN, CLAP_DECAY_MAX), 0f, CLAP_RELEASE)
                filter.setFq(normCutoff(freq, sr), CLAP_Q)
                burstFrames = 0.0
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
                auxDecay = exp(-1.0 / (sr * tuning.acidEnvDecaySec)).toFloat()
            }

            Voice.Stab -> {
                env.gate(STAB_ATTACK, STAB_RELEASE)
                osc1.reset(0.0)
                osc2.reset(PHASE_THIRD)
                osc3.reset(PHASE_TWO_THIRDS)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * STAB_ENV_DECAY_SEC)).toFloat()
            }

            Voice.Pluck -> {
                env.trigger(PLUCK_ATTACK, clamp(durSec, PLUCK_DECAY_MIN, PLUCK_DECAY_MAX), 0f, PLUCK_RELEASE)
                osc1.reset(0.0)
                osc2.reset(PHASE_THIRD)
                auxEnv = 1f
                auxDecay = exp(-1.0 / (sr * PLUCK_ENV_DECAY_SEC)).toFloat()
            }

            Voice.Bell, Voice.Glass -> {
                env.trigger(BELL_ATTACK, clamp(durSec, BELL_DECAY_MIN, BELL_DECAY_MAX), 0f, BELL_RELEASE)
                fm.reset()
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
                osc4.reset(PHASE_FIFTH)
                osc5.reset(PHASE_FOUR_FIFTHS)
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
        val detuneCents = BASE_DETUNE_CENTS + tuning.padDetuneCents * texDetune
        ratioUp = semitonesToRatio(detuneCents / CENTS_PER_SEMITONE)
        ratioDown = 1.0 / ratioUp
        ratioWide = semitonesToRatio(OUTER_DETUNE * detuneCents / CENTS_PER_SEMITONE)
        if (kind == Voice.Pad) {
            val cutoffHz = tuning.padCutoffHz + tuning.padCutoffSpanHz * blockTex * blockTex
            filter.setFq(normCutoff(cutoffHz, sr), PAD_FILTER_Q)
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
        }
        age += n
        endBlock(fadeDone)
    }

    private fun nextPercussionSample(e: Float): Float = when (kind) {
        Voice.Kick -> {
            val instHz = freq * (1.0 + (tuning.kickStartMultiplier - 1.0) * auxEnv.toDouble())
            auxEnv *= auxDecay
            val click = rng.nextSigned() * noise * clickEnv * tuning.kickClickGain
            clickEnv *= clickDecay
            tanh(((sine1.next(instHz / sr) + click) * tuning.kickDrive).toDouble()).toFloat() * e * KICK_OUT_GAIN
        }

        Voice.HiHatClosed, Voice.HiHatOpen -> {
            var metal = 0f
            for (i in hatPhases.indices) {
                val p = hatPhases[i] + (HAT_BASE_HZ * HAT_RATIOS[i]) / sr
                hatPhases[i] = if (p >= 1.0) p - 1.0 else p
                metal += if (hatPhases[i] < HALF) 1f else -1f
            }
            val raw = (metal / hatPhases.size) * HAT_METAL_MIX + rng.nextSigned() * noise * HAT_NOISE_MIX
            filter.highPass(raw) * e * HAT_GAIN
        }

        Voice.Snare -> {
            val tone = sine1.next(freq / sr) * SNARE_TONE_MIX
            (tone + filter.highPass(rng.nextSigned() * noise) * SNARE_NOISE_MIX) * e * SNARE_GAIN
        }

        Voice.Clap -> {
            // A few quick bursts before the tail, the way hands never quite land together.
            val burst = burstFrames / (sr * CLAP_BURST_SEC)
            burstFrames += 1.0
            val open = burst >= CLAP_BURSTS || burst - burst.toInt() < HALF
            if (open) filter.bandPass(rng.nextSigned() * noise) * e * CLAP_GAIN else 0f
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
                tuning.acidEnvSpanHz * (ACID_ENV_FLOOR + ACID_ENV_BRIGHT_SCALE * blockTex) * auxEnv
            auxEnv *= auxDecay
            filter.setFq(normCutoff(cutoffHz, sr), tuning.acidQFloor + tuning.acidQRange * blockTex)
            tanh((filter.lowPass(raw) * tuning.acidDrive).toDouble()).toFloat() * e * ACID_GAIN
        }

        Voice.Stab -> {
            val f = freq / sr
            val raw = (osc1.saw(f) + osc2.saw(f * STAB_FIFTH_RATIO) + osc3.saw(f * STAB_OCTAVE_RATIO)) *
                THREE_SAW_MIX
            val cutoffHz = STAB_BASE_CUTOFF_HZ + STAB_ENV_SPAN_HZ * blockTex * auxEnv
            auxEnv *= auxDecay
            filter.setFq(normCutoff(cutoffHz, sr), STAB_Q)
            filter.lowPass(raw) * e * STAB_GAIN
        }

        Voice.Pluck -> {
            val f = freq / sr
            val raw = (osc1.saw(f * ratioUp) + osc2.saw(f * ratioDown)) * HALF.toFloat()
            val cutoffHz = PLUCK_CUTOFF_HZ + PLUCK_ENV_SPAN_HZ * blockTex * auxEnv
            auxEnv *= auxDecay
            filter.setFq(normCutoff(cutoffHz, sr), PLUCK_Q)
            filter.lowPass(raw) * e * PLUCK_GAIN
        }

        Voice.Bell -> fm.next(freq / sr, BELL_RATIO, BELL_INDEX * e * blockTex) * e * BELL_GAIN

        Voice.Glass -> fm.next(freq / sr, GLASS_RATIO, GLASS_INDEX * e * blockTex) * e * BELL_GAIN

        Voice.Sub -> (sine1.next(freq / sr) * SUB_FUNDAMENTAL + sine2.next(2.0 * freq / sr) * SUB_OCTAVE) * e * SUB_GAIN

        Voice.Pad -> {
            val f = freq / sr
            val raw = (
                osc1.saw(f) + osc2.saw(f * ratioUp) + osc3.saw(f * ratioDown) + osc4.saw(f * ratioWide) +
                    osc5.saw(f / ratioWide)
                ) * FIVE_SAW_MIX
            filter.lowPass(raw) * e * tuning.padGain
        }

        Voice.Breath -> filter.bandPass(rng.nextSigned() * noise) * e * BREATH_GAIN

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
