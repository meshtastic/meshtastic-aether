package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.Adsr
import org.meshtastic.aether.synth.BinauralPanner
import org.meshtastic.aether.synth.KarplusString
import org.meshtastic.aether.synth.Listener
import org.meshtastic.aether.synth.ModalBody
import org.meshtastic.aether.synth.ModalResonator
import org.meshtastic.aether.synth.NoiseBurst
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SineOsc
import org.meshtastic.aether.synth.SpeakerPanner
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.clamp
import org.meshtastic.aether.synth.noiseLevelFor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

private const val FADE_SECONDS = 0.008
private const val LOWEST_HZ = 24.0
private const val HIGHEST_SHARE_OF_RATE = 0.45
private const val PAN_TO_ANGLE = PI.toFloat() / 4f
private const val TEX_BRIGHT_SHARE = 0.3f
private const val NOTE_BRIGHT_SHARE = 0.7f
private const val DEFAULT_BRIGHTNESS = 0.5f
private const val HALF = 0.5f
private const val HALF_D = 0.5
private const val MIN_DURATION_SEC = 0.08f
private const val MIN_BURST_FRAMES = 4
private const val MIN_CUTOFF_HZ = 80.0
private const val MAX_CUTOFF_SHARE = 0.42
private const val DENORMAL_FLOOR = 1.0e-20f

// Warm felt-hammer acoustic jazz piano (left-hand comping & right-hand singing melody).
private const val PIANO_UNISON = 1.0014
private const val PIANO_FUND_GAIN = 0.54f
private const val PIANO_H2_GAIN = 0.26f
private const val PIANO_H2_BASE = 0.35f
private const val PIANO_H2_STRIKE = 0.65f
private const val PIANO_H3_RATIO = 3.0
private const val PIANO_H3_GAIN = 0.11f
private const val PIANO_H4_RATIO = 4.0
private const val PIANO_H4_GAIN = 0.045f
private const val PIANO_HAMMER_GAIN = 0.055f
private const val PIANO_HAMMER_MS = 0.006
private const val PIANO_HAMMER_HZ = 480.0
private const val PIANO_ATTACK = 0.004f
private const val PIANO_DECAY_BASE = 1.9f
private const val PIANO_SUSTAIN = 0.03f
private const val PIANO_RELEASE = 0.38f
private const val PIANO_STRIKE_DECAY = 0.24f
private const val PIANO_STRIKE_RELEASE = 0.08f
private const val PIANO_LP_MULT_BASE = 2.4
private const val PIANO_LP_MULT_SPAN = 3.4
private const val PIANO_LP_MIN_HZ = 360.0
private const val PIANO_LP_MAX_HZ = 2700.0
private const val PIANO_LP_Q = 0.68f
private const val PIANO_GAIN = 0.78f

// Plucked upright double bass: woody fundamental + brief finger pluck overtone.
private const val BASS_FUND_GAIN = 0.68f
private const val BASS_H2_GAIN = 0.28f
private const val BASS_H3_RATIO = 3.0
private const val BASS_H3_GAIN = 0.07f
private const val BASS_PLUCK_GAIN = 0.14f
private const val BASS_PLUCK_MS = 0.008
private const val BASS_PLUCK_HZ = 280.0
private const val BASS_ATTACK = 0.007f
private const val BASS_DECAY = 0.95f
private const val BASS_SUSTAIN = 0.04f
private const val BASS_RELEASE = 0.22f
private const val BASS_STRIKE_DECAY = 0.09f
private const val BASS_STRIKE_RELEASE = 0.05f
private const val BASS_LP_BASE_HZ = 340.0
private const val BASS_LP_SPAN_HZ = 320.0
private const val BASS_GAIN = 0.95f

// Brushed jazz ride cymbal: soft bronze wash + gentle stick-tip ping.
private const val RIDE_WASH_HZ = 5200.0
private const val RIDE_WASH_Q = 1.15f
private const val RIDE_PING_HZ = 3100.0
private const val RIDE_PING_Q = 3.2f
private const val RIDE_PING_MIX = 0.22f
private const val RIDE_ATTACK = 0.004f
private const val RIDE_CLOSED_DECAY = 0.13f
private const val RIDE_OPEN_DECAY = 0.36f
private const val RIDE_RELEASE = 0.08f
private const val RIDE_GAIN = 0.24f

// Brushed snare: gentle wire sweep + soft coated-head body.
private const val SNARE_BRUSH_HZ = 1850.0
private const val SNARE_BRUSH_Q = 0.85f
private const val SNARE_BODY_HZ = 195.0
private const val SNARE_BODY_MIX = 0.14f
private const val SNARE_ATTACK = 0.012f
private const val SNARE_DECAY = 0.19f
private const val SNARE_RELEASE = 0.09f
private const val SNARE_STRIKE_DECAY = 0.025f
private const val SNARE_GAIN = 0.3f

// A snare held this long is a brush sweep: it swells over most of the note and fades, darker than a tap.
private const val SWEEP_MIN_SEC = 0.5f
private const val SWEEP_RISE = 0.6f
private const val SWEEP_HZ = 1300.0

// A dark closed hat is the hi-hat foot's short chick, not a ride skip.
private const val FOOT_BRIGHT_MAX = 0.2f
private const val FOOT_DECAY = 0.045f
private const val FOOT_HZ = 900.0
private const val FOOT_Q = 0.9f

// Feathered acoustic jazz bass drum.
private const val KICK_BASE_HZ = 52.0
private const val KICK_SWEEP_HZ = 42.0
private const val KICK_SWEEP_TAU = 0.042
private const val KICK_LP_HZ = 210.0
private const val KICK_ATTACK = 0.006f
private const val KICK_DECAY = 0.24f
private const val KICK_RELEASE = 0.08f
private const val KICK_GAIN = 0.65f

// Cool-jazz vibraphone & warm celesta bells.
private const val VIBES_FUND_GAIN = 0.78f
private const val VIBES_OCT_GAIN = 0.15f
private const val VIBES_TREM_HZ = 5.2
private const val VIBES_TREM_BASE = 0.84f
private const val VIBES_TREM_DEPTH = 0.16f
private const val VIBES_ATTACK = 0.006f
private const val VIBES_DECAY = 2.2f
private const val VIBES_RELEASE = 0.7f
private const val VIBES_LP_HZ = 2200.0
private const val VIBES_GAIN = 0.7f

private const val BELL_FUND_GAIN = 0.66f
private const val BELL_OCT_GAIN = 0.2f
private const val BELL_THIRD_GAIN = 0.06f
private const val BELL_ATTACK = 0.008f
private const val BELL_DECAY = 2.0f
private const val BELL_RELEASE = 0.8f
private const val BELL_STRIKE_DECAY = 0.08f
private const val BELL_LP_BASE_HZ = 1500.0
private const val BELL_LP_SPAN_HZ = 1500.0
private const val BELL_GAIN = 0.68f

// Plucked jazz guitar / harp, soft sleigh brush & winter wind breath.
private const val PLUCK_GAIN = 1.1f
private const val STRING_GAIN = 0.72f
private const val STRING_DAMP_BASE = 0.45f
private const val STRING_DAMP_RATE = 0.08f
private const val STRING_DAMP_MAX = 0.86f
private const val STRING_BURST_BASE_HZ = 700.0
private const val STRING_BURST_SPAN_HZ = 1200.0
private const val STRING_BRIGHT_SCALE = 0.55f
private const val STRING_LP_HZ = 2000.0
private const val STRING_ATTACK = 0.005f
private const val STRING_RELEASE = 0.6f

private const val MODAL_BURST_MS = 0.004
private const val MODAL_BURST_HZ = 1100.0
private const val MODAL_STRIKE_GAIN = 1.5f
private const val MODAL_GAIN = 0.72f
private const val MODAL_ATTACK = 0.003f
private const val MODAL_RELEASE = 0.9f
private const val MODAL_MIN_RING = 0.35f

private const val SLEIGH_HZ_1 = 3100.0
private const val SLEIGH_HZ_2 = 4400.0
private const val SLEIGH_Q = 5.0f
private const val SLEIGH_ATTACK = 0.015f
private const val SLEIGH_DECAY = 0.26f
private const val SLEIGH_RELEASE = 0.14f
private const val SLEIGH_GAIN = 0.14f

private const val BREATH_HZ = 1100.0
private const val BREATH_Q = 1.4f
private const val BREATH_ATTACK = 0.12f
private const val BREATH_DECAY = 0.45f
private const val BREATH_RELEASE = 0.3f
private const val BREATH_GAIN = 0.18f

private val KALIMBA_BODY = ModalBody(structure = 0.7f, position = 0.3f, modes = 4)
private val GONG_BODY = ModalBody(structure = 0.6f, position = 0.35f, modes = 10)

private fun randomPhase(rng: Rng): Double = (rng.nextSigned().toDouble() + 1.0) * HALF_D

private fun isPianoVoice(v: Voice): Boolean =
    v == Voice.Mallet || v == Voice.Pad || v == Voice.Stab || v == Voice.Choir || v == Voice.Bowed

private fun isBassVoice(v: Voice): Boolean = v == Voice.Sub || v == Voice.Drone

private fun isBellVoice(v: Voice): Boolean = v == Voice.Bell || v == Voice.Glass

private fun isDrumVoice(v: Voice): Boolean =
    v == Voice.HiHatClosed || v == Voice.HiHatOpen || v == Voice.Snare || v == Voice.Clap ||
        v == Voice.Kick || v == Voice.Shimmer || v == Voice.Perc || v == Voice.Breath

/**
 * One polyphonic jazz-trio voice for [HolidaySynth]: warm acoustic piano, upright walking bass, brushed ride & snare,
 * feathered jazz kick, vibraphone, celesta and plucked jazz guitar. Allocates nothing during [render].
 */
internal class HolidayVoice(private val sampleRate: Int, seed: Int, private val panner: SpeakerPanner) {
    var active = false
        private set
    var kind = Voice.Mallet
        private set
    var pitchHz = 220.0
        private set
    var velocity = 0f
        private set
    var pan = 0f
        private set
    var panLeft = 0f
        private set
    var panRight = 0f
        private set
    var send = 0f
        private set
    var fromNode = false
        private set
    var age = 0L
        private set
    val gains = FloatArray(panner.layout.channels)
    val binaural = BinauralPanner(sampleRate)
    var lateral = 0f
        private set

    val isBed: Boolean get() = isBedVoice(kind)
    val isReleasing: Boolean get() = env.isReleasing
    val isAttacking: Boolean get() = env.isAttacking
    val isFading: Boolean get() = fadeFramesLeft > 0
    val loudness: Float get() = env.level * velocity

    private val rng = Rng(seed)
    private val env = Adsr(sampleRate)
    private val strikeEnv = Adsr(sampleRate)
    private val osc1 = SineOsc()
    private val osc2 = SineOsc()
    private val osc3 = SineOsc()
    private val osc4 = SineOsc()
    private val lfo = SineOsc()
    private val filter1 = Svf()
    private val filter2 = Svf()
    private val modal = ModalResonator(sampleRate)
    private val string = KarplusString(sampleRate, rng)
    private val burst = NoiseBurst(sampleRate, rng)
    private val noise = noiseLevelFor(sampleRate)

    private var noteBrightness = DEFAULT_BRIGHTNESS
    private var framesLeft = 0L
    private var fadeFramesLeft = 0
    private var fadeTotal = 1
    private var pendingNote: NoteEvent? = null
    private var kickElapsedSec = 0.0

    /** Starts [note], or crossfades out if busy; returns false when already fading out for a steal. */
    fun begin(note: NoteEvent): Boolean = when {
        active && fadeFramesLeft > 0 -> false

        active -> {
            fadeTotal = max(1, (FADE_SECONDS * sampleRate).toInt())
            fadeFramesLeft = fadeTotal
            pendingNote = note
            true
        }

        else -> {
            start(note)
            true
        }
    }

    private fun start(note: NoteEvent) {
        active = true
        kind = note.voice
        val maxHz = sampleRate * HIGHEST_SHARE_OF_RATE
        pitchHz = if (note.pitchHz.isFinite()) note.pitchHz.coerceIn(LOWEST_HZ, maxHz) else LOWEST_HZ
        velocity = if (note.velocity.isFinite()) note.velocity.coerceIn(0f, 1f) else 0f
        pan = if (note.pan.isFinite()) note.pan.coerceIn(-1f, 1f) else 0f
        send = if (note.reverbSend.isFinite()) note.reverbSend.coerceIn(0f, 1f) else 0f
        noteBrightness = if (note.brightness.isFinite()) note.brightness.coerceIn(0f, 1f) else DEFAULT_BRIGHTNESS
        fromNode = note.node != null
        framesLeft = max(1L, note.durationFrames)
        age = 0L
        kickElapsedSec = 0.0

        val angle = (pan + 1f) * PAN_TO_ANGLE
        panLeft = cos(angle)
        panRight = sin(angle)
        lateral = if (note.azimuth.isFinite()) sin(note.azimuth - Listener.heading) else pan
        panner.gains(note.azimuth, pan, gains)
        binaural.reset()
        configureEngine(note)
    }

    private fun configureEngine(note: NoteEvent) {
        osc1.reset(randomPhase(rng))
        osc2.reset(randomPhase(rng))
        osc3.reset(randomPhase(rng))
        osc4.reset(randomPhase(rng))
        lfo.reset(randomPhase(rng))
        filter1.reset()
        filter2.reset()

        val durSec = (note.durationFrames / sampleRate.toDouble()).toFloat().coerceAtLeast(MIN_DURATION_SEC)
        when {
            isDrumVoice(kind) -> configureDrums(durSec)

            isPianoVoice(kind) -> {
                env.trigger(PIANO_ATTACK, max(durSec, PIANO_DECAY_BASE), PIANO_SUSTAIN, PIANO_RELEASE)
                strikeEnv.trigger(PIANO_ATTACK, PIANO_STRIKE_DECAY, 0f, PIANO_STRIKE_RELEASE)
                burst.start(max(MIN_BURST_FRAMES, (PIANO_HAMMER_MS * sampleRate).toInt()), PIANO_HAMMER_HZ)
            }

            isBassVoice(kind) -> {
                env.trigger(BASS_ATTACK, BASS_DECAY, BASS_SUSTAIN, BASS_RELEASE)
                strikeEnv.trigger(BASS_ATTACK, BASS_STRIKE_DECAY, 0f, BASS_STRIKE_RELEASE)
                burst.start(max(MIN_BURST_FRAMES, (BASS_PLUCK_MS * sampleRate).toInt()), BASS_PLUCK_HZ)
            }

            kind == Voice.Vibes -> {
                env.trigger(VIBES_ATTACK, VIBES_DECAY, 0f, VIBES_RELEASE)
                strikeEnv.trigger(VIBES_ATTACK, BELL_STRIKE_DECAY, 0f, BELL_STRIKE_DECAY)
                filter1.setFq((VIBES_LP_HZ / sampleRate).toFloat(), PIANO_LP_Q)
            }

            isBellVoice(kind) -> {
                env.trigger(BELL_ATTACK, BELL_DECAY, 0f, BELL_RELEASE)
                strikeEnv.trigger(BELL_ATTACK, BELL_STRIKE_DECAY, 0f, BELL_STRIKE_DECAY)
            }

            kind == Voice.Pluck || kind == Voice.Harp -> {
                val damp = (STRING_DAMP_BASE + durSec * STRING_DAMP_RATE).coerceAtMost(STRING_DAMP_MAX)
                val periodFrames = max(MIN_BURST_FRAMES, (sampleRate / pitchHz).toInt())
                val sb = noteBrightness * STRING_BRIGHT_SCALE
                string.reset()
                string.configure(pitchHz, nonLinearity = 0f, brightness0 = sb, damping = damp)
                burst.start(periodFrames, STRING_BURST_BASE_HZ + STRING_BURST_SPAN_HZ * noteBrightness)
                filter1.setFq((STRING_LP_HZ / sampleRate).toFloat(), PIANO_LP_Q)
                env.gate(STRING_ATTACK, STRING_RELEASE)
            }

            else -> {
                val body = if (kind == Voice.Gong) GONG_BODY else KALIMBA_BODY
                modal.configure(pitchHz, body, noteBrightness * STRING_BRIGHT_SCALE, max(durSec, MODAL_MIN_RING))
                burst.start(max(MIN_BURST_FRAMES, (MODAL_BURST_MS * sampleRate).toInt()), MODAL_BURST_HZ)
                env.gate(MODAL_ATTACK, MODAL_RELEASE)
            }
        }
    }

    private fun configureDrums(durSec: Float) {
        when (kind) {
            Voice.HiHatClosed if noteBrightness <= FOOT_BRIGHT_MAX -> {
                env.trigger(RIDE_ATTACK, FOOT_DECAY, 0f, RIDE_RELEASE)
                filter1.setFq((FOOT_HZ / sampleRate).toFloat(), FOOT_Q)
                filter2.setFq((FOOT_HZ * 2 / sampleRate).toFloat(), FOOT_Q)
            }

            Voice.HiHatClosed, Voice.HiHatOpen -> {
                val decay = if (kind == Voice.HiHatOpen) RIDE_OPEN_DECAY else RIDE_CLOSED_DECAY
                env.trigger(RIDE_ATTACK, decay, 0f, RIDE_RELEASE)
                filter1.setFq((RIDE_WASH_HZ / sampleRate).toFloat(), RIDE_WASH_Q)
                filter2.setFq((RIDE_PING_HZ / sampleRate).toFloat(), RIDE_PING_Q)
            }

            Voice.Snare if durSec >= SWEEP_MIN_SEC -> {
                env.trigger(durSec * SWEEP_RISE, durSec * (1f - SWEEP_RISE), 0f, SNARE_RELEASE)
                strikeEnv.trigger(RIDE_ATTACK, RIDE_ATTACK, 0f, RIDE_ATTACK)
                filter1.setFq((SWEEP_HZ / sampleRate).toFloat(), SNARE_BRUSH_Q)
            }

            Voice.Snare, Voice.Clap -> {
                env.trigger(SNARE_ATTACK, SNARE_DECAY, 0f, SNARE_RELEASE)
                strikeEnv.trigger(RIDE_ATTACK, SNARE_STRIKE_DECAY, 0f, SNARE_STRIKE_DECAY)
                filter1.setFq((SNARE_BRUSH_HZ / sampleRate).toFloat(), SNARE_BRUSH_Q)
            }

            Voice.Kick -> {
                osc1.reset(0.0)
                env.trigger(KICK_ATTACK, KICK_DECAY, 0f, KICK_RELEASE)
                filter1.setFq((KICK_LP_HZ / sampleRate).toFloat(), PIANO_LP_Q)
            }

            Voice.Shimmer, Voice.Perc -> {
                env.trigger(SLEIGH_ATTACK, SLEIGH_DECAY, 0f, SLEIGH_RELEASE)
                filter1.setFq((SLEIGH_HZ_1 / sampleRate).toFloat(), SLEIGH_Q)
                filter2.setFq((SLEIGH_HZ_2 / sampleRate).toFloat(), SLEIGH_Q)
            }

            else -> {
                env.trigger(BREATH_ATTACK, BREATH_DECAY, 0f, BREATH_RELEASE)
                filter1.setFq((BREATH_HZ / sampleRate).toFloat(), BREATH_Q)
            }
        }
    }

    private var restarted = false

    /** Renders [n] mono samples into [out]. Allocates nothing. */
    fun render(n: Int, out: FloatArray, texBrightness: Float) {
        var normFreq = pitchHz / sampleRate
        prepareFilters(clamp(texBrightness * TEX_BRIGHT_SHARE + noteBrightness * NOTE_BRIGHT_SHARE, 0f, 1f))
        for (i in 0 until n) {
            out[i] = renderOne(normFreq)
            // A fade that ends mid-block starts the next note, which renders with its own pitch and filters.
            if (restarted) {
                restarted = false
                normFreq = pitchHz / sampleRate
                prepareFilters(clamp(texBrightness * TEX_BRIGHT_SHARE + noteBrightness * NOTE_BRIGHT_SHARE, 0f, 1f))
            }
        }
    }

    private fun renderOne(normFreq: Double): Float = when {
        fadeFramesLeft > 0 -> {
            val s = nextSample(normFreq) * (fadeFramesLeft.toFloat() / fadeTotal)
            fadeFramesLeft--
            if (fadeFramesLeft == 0) {
                val next = pendingNote
                pendingNote = null
                if (next != null) {
                    start(next)
                    restarted = true
                } else {
                    active = false
                }
            }
            s
        }

        !active -> 0f

        else -> {
            val s = nextSample(normFreq)
            age++
            if (framesLeft > 0L) {
                framesLeft--
                if (framesLeft == 0L) env.release()
            }
            if (env.isIdle) active = false
            s
        }
    }

    private fun prepareFilters(bright: Float) {
        val maxHz = sampleRate * MAX_CUTOFF_SHARE
        when {
            isPianoVoice(kind) -> {
                val mult = PIANO_LP_MULT_BASE + PIANO_LP_MULT_SPAN * bright * velocity
                val cutoff = (pitchHz * mult).coerceIn(PIANO_LP_MIN_HZ, minOf(PIANO_LP_MAX_HZ, maxHz))
                filter1.setFq((cutoff / sampleRate).toFloat(), PIANO_LP_Q)
            }

            isBassVoice(kind) -> {
                val cutoff = (BASS_LP_BASE_HZ + BASS_LP_SPAN_HZ * bright).coerceIn(MIN_CUTOFF_HZ, maxHz)
                filter1.setFq((cutoff / sampleRate).toFloat(), PIANO_LP_Q)
            }

            isBellVoice(kind) -> {
                val cutoff = (BELL_LP_BASE_HZ + BELL_LP_SPAN_HZ * bright).coerceIn(MIN_CUTOFF_HZ, maxHz)
                filter1.setFq((cutoff / sampleRate).toFloat(), PIANO_LP_Q)
            }

            else -> Unit
        }
    }

    private fun nextSample(f: Double): Float {
        val e = env.next() * velocity
        if (e <= 0f) return 0f
        val raw = when {
            isDrumVoice(kind) -> sampleDrum()

            isPianoVoice(kind) -> samplePiano(f)

            isBassVoice(kind) -> {
                val st = strikeEnv.next()
                val fund = osc1.next(f) * BASS_FUND_GAIN + osc2.next(f * 2.0) * BASS_H2_GAIN * st
                val top = osc3.next(f * BASS_H3_RATIO) * BASS_H3_GAIN * st * st + burst.nextFading() * BASS_PLUCK_GAIN
                filter1.lowPass(fund + top + DENORMAL_FLOOR) * BASS_GAIN
            }

            kind == Voice.Vibes -> {
                val st = strikeEnv.next()
                val trem = VIBES_TREM_BASE + VIBES_TREM_DEPTH * lfo.next(VIBES_TREM_HZ / sampleRate)
                val body = osc1.next(f) * VIBES_FUND_GAIN + osc2.next(f * 2.0) * VIBES_OCT_GAIN * st
                filter1.lowPass(body + DENORMAL_FLOOR) * trem * VIBES_GAIN
            }

            isBellVoice(kind) -> {
                val st = strikeEnv.next()
                val mix = osc1.next(f) * BELL_FUND_GAIN +
                    osc2.next(f * 2.0) * BELL_OCT_GAIN * (HALF + HALF * st) +
                    osc3.next(f * PIANO_H3_RATIO) * BELL_THIRD_GAIN * st
                filter1.lowPass(mix + DENORMAL_FLOOR) * BELL_GAIN
            }

            kind == Voice.Pluck || kind == Voice.Harp ->
                filter1.lowPass(string.process(burst.nextFlat() * PLUCK_GAIN) * STRING_GAIN + DENORMAL_FLOOR)

            else -> modal.process(burst.nextFading() * MODAL_STRIKE_GAIN) * MODAL_GAIN
        }
        return raw * e
    }

    private fun sampleDrum(): Float {
        val n = rng.nextSigned() * noise + DENORMAL_FLOOR
        return when (kind) {
            Voice.HiHatClosed, Voice.HiHatOpen ->
                (filter1.bandPass(n) + filter2.bandPass(n) * RIDE_PING_MIX) * RIDE_GAIN

            Voice.Snare, Voice.Clap -> {
                val body = osc1.next(SNARE_BODY_HZ / sampleRate) * strikeEnv.next() * SNARE_BODY_MIX
                (filter1.bandPass(n) + body) * SNARE_GAIN
            }

            Voice.Kick -> {
                val hz = KICK_BASE_HZ + KICK_SWEEP_HZ * exp(-kickElapsedSec / KICK_SWEEP_TAU)
                kickElapsedSec += 1.0 / sampleRate
                filter1.lowPass(osc1.next(hz / sampleRate) + DENORMAL_FLOOR) * KICK_GAIN
            }

            Voice.Shimmer, Voice.Perc -> (filter1.bandPass(n) + filter2.bandPass(n)) * SLEIGH_GAIN

            else -> filter1.bandPass(n) * BREATH_GAIN
        }
    }

    private fun samplePiano(f: Double): Float {
        val st = strikeEnv.next()
        val fund = (osc1.next(f) + osc2.next(f * PIANO_UNISON)) * HALF * PIANO_FUND_GAIN
        val h2 = osc3.next(f * 2.0) * PIANO_H2_GAIN * (PIANO_H2_BASE + PIANO_H2_STRIKE * st)
        val h3 = osc4.next(f * PIANO_H3_RATIO) * PIANO_H3_GAIN * st
        val h4 = lfo.next(f * PIANO_H4_RATIO) * PIANO_H4_GAIN * st * st
        val hammer = burst.nextFading() * PIANO_HAMMER_GAIN
        return filter1.lowPass(fund + h2 + h3 + h4 + hammer + DENORMAL_FLOOR) * PIANO_GAIN
    }
}

/** Pad, comp, bass and drone voices: the band's body under the piano and kit. */
internal fun isBedVoice(voice: Voice): Boolean =
    voice == Voice.Pad || voice == Voice.Stab || voice == Voice.Sub || voice == Voice.Drone
