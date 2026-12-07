package org.meshtastic.aether.synth

import kotlin.math.TAU
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Port of the Clouds reverb (Emilie Gillet, MIT): the Griesinger topology from the Dattorro paper, four input
 * allpasses then two loops of two allpasses and a delay, with a smeared first allpass and two slowly modulated delays.
 * The LFOs run 0..1 like the original's cosine oscillator, so the modulated read offsets stay inside their delay lines.
 * Delay lengths scale from the original 32 kHz to [sampleRate]; the buffer is float instead of 12-bit.
 */
class Reverb(private val sampleRate: Int) {
    private val scale = sampleRate / REF_RATE
    private val len = IntArray(LENGTHS.size)
    private val base = IntArray(LENGTHS.size)
    private val buf: FloatArray
    private val mask: Int
    private var wp = 0

    private var acc = 0f
    private var prev = 0f

    private var lfo1 = 0f
    private var lfo2 = 0f
    private var lfo1Phase = 0.0
    private var lfo2Phase = 0.0

    private var lp1 = 0f
    private var lp2 = 0f
    private var floor = DENORMAL_FLOOR

    private var kap = DIFFUSION
    private var klp: Float
    private var krt = 0f

    /** Level of the mono input into the tank. */
    var inputGain = DEFAULT_INPUT_GAIN

    private val offAp1Read = AP1_SMEAR_READ * scale.toFloat()
    private val modAp1 = AP1_SMEAR_DEPTH * scale.toFloat()
    private val offAp1Write: Int
    private val offDel2 = DEL2_TAP * scale.toFloat()
    private val modDel2 = DEL2_DEPTH * scale.toFloat()

    // The rear pair's taps, as offsets into the buffer from the write head, read after each pass through the tank.
    private val rearAt = IntArray(REAR_LINES.size)

    init {
        var total = 0
        for (i in LENGTHS.indices) {
            len[i] = max(2, (LENGTHS[i] * scale).roundToInt())
            base[i] = total
            total += len[i] + 1
        }
        var size = 1
        while (size < total + 2) size = size shl 1
        buf = FloatArray(size)
        mask = size - 1
        // The original's one-pole coefficient is for 32 kHz; keep the cutoff when the rate changes.
        klp = (1.0 - (1.0 - LP).pow(REF_RATE / sampleRate)).toFloat()
        offAp1Write = (AP1_SMEAR_WRITE * scale).roundToInt().coerceAtMost(len[AP1] - 1)
        setRt60(START_RT60)
        for (t in REAR_LINES.indices) {
            val line = REAR_LINES[t]
            rearAt[t] = base[line] + (REAR_TAP_SHARE[t] * len[line]).roundToInt().coerceIn(1, len[line] - 1)
        }
    }

    /** Sets the feedback so the tail falls 60 dB in about [seconds] (the loop gain applies twice per round trip). */
    fun setRt60(seconds: Double) {
        krt = DECADE.pow(DECADES_PER_PASS * LOOP_SECONDS / max(seconds, MIN_RT60)).toFloat()
    }

    fun clear() {
        buf.fill(0f)
        lp1 = 0f
        lp2 = 0f
    }

    /** Largest absolute value held in any delay or filter, and whether any of it is subnormal. */
    fun stateStats(): FloatArray {
        var peak = max(kotlin.math.abs(lp1), kotlin.math.abs(lp2))
        var denormals = 0f
        for (v in buf) {
            val a = kotlin.math.abs(v)
            if (a > peak) peak = a
            if (a != 0f && a < SMALLEST_NORMAL) denormals += 1f
        }
        return floatArrayOf(peak, denormals)
    }

    private fun tail(i: Int): Float = buf[(wp + base[i] + len[i] - 1) and mask]

    private fun readTail(i: Int, s: Float) {
        val r = tail(i)
        prev = r
        acc += r * s
    }

    private fun write(i: Int, offset: Int, s: Float) {
        buf[(wp + base[i] + offset) and mask] = acc
        acc *= s
    }

    private fun writeAllPass(i: Int, s: Float) {
        write(i, 0, s)
        acc += prev
    }

    private fun interpolate(i: Int, offset: Float, s: Float) {
        val oi = offset.toInt()
        val frac = offset - oi
        val a = buf[(wp + oi + base[i]) and mask]
        val b = buf[(wp + oi + base[i] + 1) and mask]
        val x = a + (b - a) * frac
        prev = x
        acc += x * s
    }

    private fun lowPass(state: Float): Float {
        val s = state + klp * (acc - state)
        acc = s
        return s
    }

    /**
     * Where [process] also writes a second wet pair, interleaved left and right, for the surround speakers behind the
     * listener, or null for stereo: Dattorro-style output taps (three per side, alternating signs) read from points
     * inside both loops that the front pair does not, so the rear tail has the same decay and color but is decorrelated
     * from the front. The taps only read the tank, so the front pair is the same with or without them. It must hold
     * two samples per frame of a whole [process] block.
     */
    var rear: FloatArray? = null

    /** Reads [n] mono input samples and writes the stereo wet signal (no dry) to [outL] and [outR], and [rear]. */
    fun process(input: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        val rearOut = rear
        val lfoInc1 = TAU * LFO_1_HZ * LFO_PERIOD / sampleRate
        val lfoInc2 = TAU * LFO_2_HZ * LFO_PERIOD / sampleRate
        for (k in 0 until n) {
            wp = (wp - 1) and mask
            if ((wp and LFO_PERIOD_MASK) == 0) {
                lfo1Phase += lfoInc1
                lfo2Phase += lfoInc2
                if (lfo1Phase > TAU) lfo1Phase -= TAU
                if (lfo2Phase > TAU) lfo2Phase -= TAU
                lfo1 = ((1.0 + sin(lfo1Phase)) / 2).toFloat()
                lfo2 = ((1.0 + sin(lfo2Phase)) / 2).toFloat()
            }
            floor = -floor
            acc = 0f
            prev = 0f

            // Smear the first allpass inside its own loop.
            interpolate(AP1, offAp1Read + modAp1 * lfo1, 1.0f)
            write(AP1, offAp1Write, 0.0f)

            acc += input[k] * inputGain + floor

            readTail(AP1, kap)
            writeAllPass(AP1, -kap)
            readTail(AP2, kap)
            writeAllPass(AP2, -kap)
            readTail(AP3, kap)
            writeAllPass(AP3, -kap)
            readTail(AP4, kap)
            writeAllPass(AP4, -kap)
            val apout = acc

            // Main loop, first half.
            acc = apout + floor
            interpolate(DEL2, offDel2 + modDel2 * lfo2, krt)
            lp1 = lowPass(lp1)
            readTail(DAP1A, -kap)
            writeAllPass(DAP1A, kap)
            readTail(DAP1B, kap)
            writeAllPass(DAP1B, -kap)
            write(DEL1, 0, 2.0f)
            outL[k] = acc

            // Second half.
            acc = apout + floor
            readTail(DEL1, krt)
            lp2 = lowPass(lp2)
            readTail(DAP2A, kap)
            writeAllPass(DAP2A, -kap)
            readTail(DAP2B, -kap)
            writeAllPass(DAP2B, kap)
            write(DEL2, 0, 2.0f)
            outR[k] = acc

            if (rearOut != null) {
                val l = buf[(wp + rearAt[REAR_L0]) and mask] - buf[(wp + rearAt[REAR_L1]) and mask]
                rearOut[k + k] = (l + buf[(wp + rearAt[REAR_L2]) and mask]) * REAR_GAIN
                val r = buf[(wp + rearAt[REAR_R0]) and mask] - buf[(wp + rearAt[REAR_R1]) and mask]
                rearOut[k + k + 1] = (r + buf[(wp + rearAt[REAR_R2]) and mask]) * REAR_GAIN
            }
        }
    }

    private companion object {
        const val REF_RATE = 32000.0
        const val LP = 0.7
        const val LFO_1_HZ = 0.5
        const val LFO_2_HZ = 0.3

        /** The LFOs advance once every this many samples, as in the original. */
        const val LFO_PERIOD = 32
        const val LFO_PERIOD_MASK = LFO_PERIOD - 1
        const val DIFFUSION = 0.625f
        const val DEFAULT_INPUT_GAIN = 0.3f
        const val START_RT60 = 20.0
        const val MIN_RT60 = 0.1

        // krt = 10^(-1.5 L / T): -60 dB is three decades of amplitude, spread over the loop's two passes.
        const val DECADE = 10.0
        const val DECADES_PER_PASS = -1.5

        /** Smallest normal Float; anything nonzero below it is subnormal. */
        const val SMALLEST_NORMAL = 1.17549435e-38f

        // Delay lines in buffer order: four input allpasses, then each loop's two allpasses and its delay.
        const val AP1 = 0
        const val AP2 = 1
        const val AP3 = 2
        const val AP4 = 3
        const val DAP1A = 4
        const val DAP1B = 5
        const val DEL1 = 6
        const val DAP2A = 7
        const val DAP2B = 8
        const val DEL2 = 9
        val LENGTHS = intArrayOf(113, 162, 241, 399, 1653, 2038, 3411, 1913, 1663, 4782)

        // Offsets and modulation depths in samples at 32 kHz: the smeared first allpass and the second loop's tap.
        const val AP1_SMEAR_READ = 10.0f
        const val AP1_SMEAR_DEPTH = 60.0f
        const val AP1_SMEAR_WRITE = 100.0
        const val DEL2_TAP = 4680.0f
        const val DEL2_DEPTH = 100.0f

        // Rear taps: left reads DEL2, DAP1B, DEL1 and right DEL1, DAP2B, DEL2, at these shares of each line.
        val REAR_LINES = intArrayOf(DEL2, DAP1B, DEL1, DEL1, DAP2B, DEL2)
        val REAR_TAP_SHARE = doubleArrayOf(0.31, 0.47, 0.83, 0.29, 0.53, 0.77)
        const val REAR_L0 = 0
        const val REAR_L1 = 1
        const val REAR_L2 = 2
        const val REAR_R0 = 3
        const val REAR_R1 = 4
        const val REAR_R2 = 5

        /**
         * The lines hold half the level the front pair reads (each loop's output doubles after it is written), and
         * three taps of about equal level and unrelated phase sum sqrt(3) louder than one: 2 / sqrt(3) matches the
         * front.
         */
        val REAR_GAIN = (2.0 / kotlin.math.sqrt(3.0)).toFloat()

        /** Samples around one trip of the main loop at the original rate, over 32 kHz. */
        const val LOOP_SECONDS = (4680 + 1653 + 2038 + 3411 + 1913 + 1663) / 32000.0
    }
}
