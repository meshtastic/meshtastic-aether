package org.meshtastic.aether.fireplace

import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SmoothedTexture
import org.meshtastic.aether.synth.Svf
import kotlin.math.TAU
import kotlin.math.exp
import kotlin.math.sqrt

// Roar: brown-ish noise, flat below its corner and 6 dB an octave down above it, high-passed so no low rumble, then
// low-passed so the bed carries almost nothing above 3 kHz. Kept quiet: the crackles carry a fire.
private const val ROAR_CORNER_HZ = 250.0
private const val ROAR_HIGH_PASS_HZ = 250.0
private const val ROAR_LOW_PASS_HZ = 2000.0
private const val ROAR_FILTER_Q = 0.7f
private const val ROAR_GAIN = 0.05f

// Flame: a quiet broad mid band that flickers.
private const val FLAME_HZ = 700.0
private const val FLAME_HZ_SPAN = 500.0
private const val FLAME_Q = 0.6f
private const val FLAME_GAIN = 0.08f
private const val FLUTTER_HZ = 9.0
private const val FLUTTER_DEPTH = 0.5f
private const val FLUTTER_NORM = 30f

// Rare sporadic hiss, dark and gated: nothing steady above 3 kHz.
private const val HISS_LOW_HZ = 1200.0
private const val HISS_HIGH_HZ = 3000.0
private const val HISS_Q = 0.7f
private const val HISS_BASE = 0.006f
private const val HISS_SPAN = 0.01f

private const val GUST_FLOOR = 0.3f
private const val GUST_SPAN = 0.7f
private const val GUST_DETUNE = 0.2f
private const val GUST_MIN_SEC = 0.4
private const val GUST_SPAN_SEC = 1.6
private const val GUST_SMOOTH_SEC = 0.3
private const val NOISE_FLOOR = 0.55f
private const val NOISE_SPAN = 0.45f
private const val UNIT_HALF = 0.5f
private const val FILTER_UPDATE = 64
private const val GUST_BRIGHT_FLOOR = 0.5

// Lapping (Farnell, Designing Sound, Practical 11): slow 30 Hz pressure wander clipped into soft irregular whumphs.
private const val LAP_BAND_HZ = 30.0
private const val LAP_BAND_Q = 5f
private const val LAP_PRE_GAIN = 100f
private const val LAP_HIGH_PASS_HZ = 25.0
private const val LAP_CLIP = 0.9f
private const val LAP_POST_GAIN = 0.6f
private const val LAP_MIX = 0.07f

// Sporadic hiss: the high-passed noise gated by (lowpassed noise)^4, normalized to a mean gain of one.
private const val BURST_HZ = 1.0
private const val BURST_NORM = 214f
private const val BURST_MEAN = 3f
private const val BURST_MAX = 3f

// The constants above were tuned at this rate.
private const val REF_RATE = 48000.0

/**
 * One decorrelated chain of the fire's bed: a brownish roar with a quiet flicker and lapping under a rare dark hiss,
 * all riding a gust that redraws every 0.4 to 2 s. Allocates nothing; each [Svf] injects its own denormal
 * floor.
 */
internal class BedChain(private val sampleRate: Int, seed: Int) {
    private val rng = Rng(seed)
    private val roarHigh = Svf()
    private val roarLow = Svf()
    private val flame = Svf()
    private val flutter = Svf()
    private val hissHigh = Svf()
    private val hissLow = Svf()
    private val lapBand = Svf()
    private val lapHighA = Svf()
    private val lapHighB = Svf()
    private var brown = 0f
    private val brownLeakExact = exp(-TAU * ROAR_CORNER_HZ / sampleRate)

    // The bed's level does not depend on the sample rate: white is scaled to a rate-free spectral density, and the
    // roar's integrator input is scaled so its variance matches the reference rate's.
    private val whiteScale = sqrt(sampleRate / REF_RATE).toFloat()
    private val brownScale = run {
        val ref = exp(-TAU * ROAR_CORNER_HZ / REF_RATE)
        sqrt((1.0 - brownLeakExact * brownLeakExact) / (1.0 - ref * ref)).toFloat()
    }
    private val brownLeak = brownLeakExact.toFloat()
    private var burstState = 0f
    private val burstSmooth = (1.0 - exp(-TAU * BURST_HZ / sampleRate)).toFloat()
    private var gust = 1f
    private var gustTarget = 1f
    private var gustLeft = 0
    private val gustSmooth = (1.0 - exp(-1.0 / (sampleRate * GUST_SMOOTH_SEC))).toFloat()

    init {
        roarHigh.setFq((ROAR_HIGH_PASS_HZ / sampleRate).toFloat(), ROAR_FILTER_Q)
        roarLow.setFq((ROAR_LOW_PASS_HZ / sampleRate).toFloat(), ROAR_FILTER_Q)
        flutter.setFq((FLUTTER_HZ / sampleRate).toFloat(), ROAR_FILTER_Q)
        hissHigh.setFq((HISS_LOW_HZ / sampleRate).toFloat(), HISS_Q)
        hissLow.setFq((HISS_HIGH_HZ / sampleRate).toFloat(), HISS_Q)
        lapBand.setFq((LAP_BAND_HZ / sampleRate).toFloat(), LAP_BAND_Q)
        lapHighA.setFq((LAP_HIGH_PASS_HZ / sampleRate).toFloat(), ROAR_FILTER_Q)
        lapHighB.setFq((LAP_HIGH_PASS_HZ / sampleRate).toFloat(), ROAR_FILTER_Q)
    }

    private fun white(): Float = rng.nextSigned() * whiteScale

    /** The flame's flicker multiplier, 0.5 to 1.5. */
    internal fun wobble(): Float = 1f + FLUTTER_DEPTH * (flutter.lowPass(white()) * FLUTTER_NORM).coerceIn(-1f, 1f)

    /** The hiss gate, mean about one, at most [BURST_MAX]. */
    internal fun burst(): Float {
        burstState += (white() - burstState) * burstSmooth
        val x = burstState * BURST_NORM
        return (x * x * x * x / BURST_MEAN).coerceAtMost(BURST_MAX)
    }

    private fun lap(): Float = lapHighB.highPass(
        (lapHighA.highPass(lapBand.bandPass(white()) * LAP_PRE_GAIN)).coerceIn(-LAP_CLIP, LAP_CLIP),
    ) * LAP_POST_GAIN * LAP_MIX

    private fun unit(): Float = rng.nextSigned() * UNIT_HALF + UNIT_HALF

    /** Writes [n] samples shaped by [texture]'s brightness, noise and detune, times [level], into [out]. */
    fun render(n: Int, out: FloatArray, texture: SmoothedTexture, level: Float) {
        val brightness = texture.brightness
        val noise = texture.noise
        val detune = texture.detune
        flame.setFq(((FLAME_HZ + FLAME_HZ_SPAN * brightness) / sampleRate).toFloat(), FLAME_Q)
        val hissGain = HISS_BASE + HISS_SPAN * brightness
        val noiseGain = NOISE_FLOOR + NOISE_SPAN * noise
        for (i in 0 until n) {
            if (gustLeft <= 0) {
                gustTarget = GUST_FLOOR + GUST_SPAN * unit() + GUST_DETUNE * detune
                gustLeft = ((GUST_MIN_SEC + GUST_SPAN_SEC * unit()) * sampleRate).toInt()
            }
            gustLeft--
            gust += (gustTarget - gust) * gustSmooth
            if (i % FILTER_UPDATE == 0) {
                val open = GUST_BRIGHT_FLOOR + (1.0 - GUST_BRIGHT_FLOOR) * gust.coerceIn(0f, 1f)
                roarLow.setFq((ROAR_LOW_PASS_HZ * open / sampleRate).toFloat(), ROAR_FILTER_Q)
            }
            val wobble = wobble()
            val burst = burst()
            val lap = lap()
            brown = brown * brownLeak + rng.nextSigned() * brownScale
            val roar = roarLow.lowPass(roarHigh.highPass(brown)) * ROAR_GAIN
            val flicker = flame.bandPass(white()) * FLAME_GAIN * wobble
            val hiss = hissLow.lowPass(hissHigh.highPass(white())) * hissGain * burst
            out[i] = ((roar + flicker) * gust * noiseGain + lap * gust + hiss) * level
        }
    }
}
