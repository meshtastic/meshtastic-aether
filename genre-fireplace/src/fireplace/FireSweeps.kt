package org.meshtastic.aether.fireplace

import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.Svf
import org.meshtastic.aether.synth.noiseLevelFor
import kotlin.math.exp
import kotlin.math.pow

// Sap hiss.
private const val HISS_Q = 1.5f
private const val HISS_MIN_SEC = 0.3
private const val HISS_SPAN_SEC = 0.6
private const val HISS_ATTACK_SEC = 0.003
private const val HISS_SWEEP_END_SHARE = 0.5
private const val HISS_GATE_MIN_SEC = 0.003
private const val HISS_GATE_RANGE = 30.0
private const val HISS_GATE_SILENT_CHANCE = 0.3f
private const val HISS_GATE_SILENT = 0.02f
private const val HISS_GATE_SMOOTH_SEC = 0.001
private const val HISS_TAILS = 3.0
private const val SWEEP_UPDATE = 32

// Draught.
private const val DRAUGHT_FROM_HZ = 250.0
private const val DRAUGHT_TO_HZ = 600.0
private const val DRAUGHT_Q = 0.9f
private const val DRAUGHT_ATTACK_SEC = 0.3
private const val DRAUGHT_TAIL_SEC = 0.5
private const val DRAUGHT_END_SEC = 2.0
private const val UNIT_HALF = 0.5f

/**
 * The sap hiss of one voice: noise through a band-pass that sweeps down an octave over 0.3 to 0.9 s, chopped by a gate
 * that redraws at random every 3 to 90 ms, a third of the draws silent, so it sputters.
 */
internal class SapHiss(private val sampleRate: Int, private val rng: Rng) {
    private val filter = Svf()
    private val noiseLevel = noiseLevelFor(sampleRate)
    private val gateSmooth = (1.0 - exp(-1.0 / (sampleRate * HISS_GATE_SMOOTH_SEC))).toFloat()
    private var sweepFrom = 0.0
    private var sweepTo = 0.0
    private var sweepFrames = 1L
    private var attackFrames = 0L
    private var env = 1f
    private var decay = 1f
    private var gate = 1f
    private var gateTarget = 1f
    private var gateLeft = 0

    private fun unit(): Float = rng.nextSigned() * UNIT_HALF + UNIT_HALF

    /** Starts a hiss sweeping from [hz]; the frame count it runs for. */
    fun begin(hz: Double): Long {
        filter.reset()
        val seconds = HISS_MIN_SEC + HISS_SPAN_SEC * unit()
        sweepFrames = (seconds * sampleRate).toLong()
        sweepFrom = hz
        sweepTo = hz * HISS_SWEEP_END_SHARE
        filter.setFq((hz / sampleRate).toFloat(), HISS_Q)
        attackFrames = (HISS_ATTACK_SEC * sampleRate).toLong()
        decay = exp(-HISS_TAILS / sweepFrames).toFloat()
        env = 1f
        gate = 1f
        gateTarget = 1f
        gateLeft = 0
        return sweepFrames
    }

    /** The sample [age] frames in. */
    fun next(age: Long): Float {
        if (age % SWEEP_UPDATE == 0L) {
            val t = age.toDouble() / sweepFrames
            filter.setFq((sweepFrom * (sweepTo / sweepFrom).pow(t) / sampleRate).toFloat(), HISS_Q)
        }
        if (gateLeft <= 0) {
            val u = unit()
            gateTarget = if (unit() < HISS_GATE_SILENT_CHANCE) HISS_GATE_SILENT else u * u
            gateLeft = (HISS_GATE_MIN_SEC * HISS_GATE_RANGE.pow(unit().toDouble()) * sampleRate).toInt()
        }
        gateLeft--
        gate += (gateTarget - gate) * gateSmooth
        val rise = if (age < attackFrames) (age + 1).toFloat() / attackFrames else 1f
        val y = filter.bandPass(rng.nextSigned() * noiseLevel) * gate * rise * env
        env *= decay
        return y
    }
}

/** The draught for an encrypted packet: low-passed noise rising from 250 to 600 Hz in a slow swell and fade. */
internal class Draught(private val sampleRate: Int, private val rng: Rng) {
    private val filter = Svf()
    private val noiseLevel = noiseLevelFor(sampleRate)

    /** Starts a draught; the frame count it runs for. */
    fun begin(): Long {
        filter.reset()
        filter.setFq((DRAUGHT_FROM_HZ / sampleRate).toFloat(), DRAUGHT_Q)
        return (DRAUGHT_END_SEC * sampleRate).toLong()
    }

    /** The sample [age] frames in. */
    fun next(age: Long): Float {
        val t = age.toDouble() / sampleRate
        if (age % SWEEP_UPDATE == 0L) {
            val f = DRAUGHT_FROM_HZ + (DRAUGHT_TO_HZ - DRAUGHT_FROM_HZ) * (t / DRAUGHT_END_SEC)
            filter.setFq((f / sampleRate).toFloat(), DRAUGHT_Q)
        }
        val shape = if (t < DRAUGHT_ATTACK_SEC) {
            t / DRAUGHT_ATTACK_SEC
        } else {
            exp(-(t - DRAUGHT_ATTACK_SEC) / DRAUGHT_TAIL_SEC)
        }
        return filter.lowPass(rng.nextSigned() * noiseLevel) * shape.toFloat()
    }
}
