package org.meshtastic.aether.fireplace

import org.meshtastic.aether.synth.NoiseBurst
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.Svf
import kotlin.math.exp
import kotlin.math.sqrt

private const val BURST_HZ = 9000.0

/** Rate at which the raw noise is at its tuned level. */
private const val REF_RATE = 48000.0
private const val SHAPE_Q = 0.7f
private const val DECAY_SPREAD = 0.5
private const val UNIT_HALF = 0.5f
private const val END_TAILS = 7.0

// Tick: a click a tenth of a millisecond or two long, high-passed, broad.
private const val TICK_BURST_MIN_SEC = 0.0001
private const val TICK_BURST_SPAN_SEC = 0.0003
private const val TICK_DECAY_SEC = 0.0012

// Snap: noise struck at full level through a broad band-pass (Q at most 2 so it never rings) and decaying in a few ms.
private const val SNAP_Q = 1f
private const val SNAP_DECAY_SEC = 0.008

// Pop: a snap over a low thump.
private const val POP_SNAP_SHARE = 0.5f
private const val POP_SNAP_HZ_TIMES = 5.0
private const val POP_SNAP_DECAY_SEC = 0.008
private const val POP_BODY_DECAY_SEC = 0.022
private const val POP_BODY_ATTACK_SEC = 0.0004
private const val POP_BODY_GAIN = 1.6f

/** What sort of crackle a [Snap] makes: a tiny high tick, a medium snap, or a pop with a low thump. */
internal enum class SnapKind { Tick, Snap, Pop }

/**
 * One crackle: noise struck at full level (a sub-millisecond attack) through a broad band that never rings. Ticks are
 * short high-passed clicks, snaps pass a Q 1 band for a few ms and pops add a low body. Allocates nothing; the
 * filters inject their own denormal floor.
 */
internal class Snap(private val sampleRate: Int, private val rng: Rng) {
    private val burst = NoiseBurst(sampleRate, rng)
    private val shape = Svf()
    private val body = Svf()

    // Raw white noise thins as 1/rate per Hz; this keeps its density, and the snap's level, the same at any rate.
    private val noiseLevel = sqrt(sampleRate / REF_RATE).toFloat()
    private var kind = SnapKind.Tick
    private var env = 0f
    private var decay = 1f
    private var bodyEnv = 0f
    private var bodyDecay = 1f
    private var bodyAttack = 1L
    private var age = 0L

    private fun unit(): Float = rng.nextSigned() * UNIT_HALF + UNIT_HALF

    private fun decayFor(seconds: Double): Float =
        exp(-1.0 / (sampleRate * seconds * (1.0 + DECAY_SPREAD * (unit() - UNIT_HALF) * 2.0))).toFloat()

    private fun burstFrames(minSec: Double, spanSec: Double): Int = ((minSec + spanSec * unit()) * sampleRate).toInt()

    /** Starts a [kind] snap centred on [hz]; the frames it takes to die away. */
    fun begin(kind: SnapKind, hz: Double): Long {
        this.kind = kind
        age = 0L
        shape.reset()
        body.reset()
        env = 1f
        bodyEnv = 0f
        val f = (hz / sampleRate).toFloat()
        var seconds = SNAP_DECAY_SEC
        when (kind) {
            SnapKind.Tick -> {
                burst.start(burstFrames(TICK_BURST_MIN_SEC, TICK_BURST_SPAN_SEC), BURST_HZ)
                shape.setFq(f, SHAPE_Q)
                decay = decayFor(TICK_DECAY_SEC)
                seconds = TICK_DECAY_SEC
            }
            SnapKind.Snap -> {
                shape.setFq(f, SNAP_Q)
                decay = decayFor(SNAP_DECAY_SEC)
            }
            SnapKind.Pop -> {
                shape.setFq((hz * POP_SNAP_HZ_TIMES / sampleRate).toFloat(), SNAP_Q)
                body.setFq(f, SHAPE_Q)
                decay = decayFor(POP_SNAP_DECAY_SEC)
                bodyEnv = 1f
                bodyDecay = decayFor(POP_BODY_DECAY_SEC)
                bodyAttack = (POP_BODY_ATTACK_SEC * sampleRate).toLong().coerceAtLeast(1L)
                seconds = POP_BODY_DECAY_SEC
            }
        }
        return (seconds * END_TAILS * sampleRate).toLong()
    }

    /** The next sample. */
    fun next(): Float {
        val y = when (kind) {
            SnapKind.Tick -> shape.highPass(burst.nextFading()) * env
            SnapKind.Snap -> shape.bandPass(rng.nextSigned() * noiseLevel) / SNAP_Q * env
            SnapKind.Pop -> {
                val rise = if (age < bodyAttack) (age + 1).toFloat() / bodyAttack else 1f
                val low = body.lowPass(rng.nextSigned() * noiseLevel) * bodyEnv * rise * POP_BODY_GAIN
                bodyEnv *= bodyDecay
                shape.bandPass(rng.nextSigned() * noiseLevel) / SNAP_Q * env * POP_SNAP_SHARE + low
            }
        }
        env *= decay
        age++
        return y
    }
}

private const val THUNK_STRIKE_SEC = 0.003
private const val THUNK_STRIKE_HZ = 1500.0
private const val THUNK_BARK_SEC = 0.009
private const val THUNK_BARK_HZ = 5000.0
private const val THUNK_BODY_Q = 1.2f
private const val THUNK_CLICK_Q = 0.8f
private const val THUNK_BARK_DECAY_SEC = 0.009
private const val THUNK_CLICK_SHARE = 0.9f
private const val THUNK_BARK_SHARE = 0.35f

/**
 * A wood-on-wood thunk: a short noise strike through a broad low band for the body, a click band and a brief noise
 * burst over the top. The bands are broad and noise-driven, so nothing rings as a pitch. Allocates nothing.
 */
internal class Thunk(private val sampleRate: Int, private val rng: Rng) {
    private val strike = NoiseBurst(sampleRate, rng)
    private val bark = NoiseBurst(sampleRate, rng)
    private val body = Svf()
    private val click = Svf()
    private var bodyEnv = 0f
    private var bodyDecay = 1f
    private var barkEnv = 0f
    private var barkDecay = 1f
    private var clickShare = 0f
    private var barkShare = 0f
    private var bodyShare = 1f

    private fun decayFor(seconds: Double): Float = exp(-1.0 / (sampleRate * seconds)).toFloat()

    /**
     * Starts a thunk with its body at [bodyHz] dying over [bodyDecaySec], its click band at [clickHz] and the click and
     * bark scaled by [bright] (0..1) and the body scaled by [bodyShare]; the frames it takes to die away.
     */
    fun begin(bodyHz: Double, bodyDecaySec: Double, clickHz: Double, bright: Float, bodyShare: Float): Long {
        this.bodyShare = bodyShare
        body.reset()
        click.reset()
        body.setFq((bodyHz / sampleRate).toFloat(), THUNK_BODY_Q)
        click.setFq((clickHz / sampleRate).toFloat(), THUNK_CLICK_Q)
        strike.start((THUNK_STRIKE_SEC * sampleRate).toInt(), THUNK_STRIKE_HZ)
        bark.start((THUNK_BARK_SEC * sampleRate).toInt(), THUNK_BARK_HZ)
        bodyEnv = 1f
        bodyDecay = decayFor(bodyDecaySec)
        barkEnv = 1f
        barkDecay = decayFor(THUNK_BARK_DECAY_SEC)
        clickShare = THUNK_CLICK_SHARE * bright
        barkShare = THUNK_BARK_SHARE * bright
        return (bodyDecaySec * END_TAILS * sampleRate).toLong()
    }

    /** The next sample. */
    fun next(): Float {
        val low = body.bandPass(strike.nextFading()) / THUNK_BODY_Q * bodyEnv * bodyShare
        val b = bark.nextFading()
        val high = (click.bandPass(b) / THUNK_CLICK_Q * clickShare + b * barkShare) * barkEnv
        bodyEnv *= bodyDecay
        barkEnv *= barkDecay
        return low + high
    }
}
