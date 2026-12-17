package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Theory
import kotlin.math.abs

/** One comping hit: [pitches] (semitones above C3, low to high) struck at [step] and held [steps] steps. */
internal class CompHit(val step: Int, val pitches: IntArray, val steps: Double, val strong: Boolean)

/**
 * The pianist's left hand. Rootless voicings (A: 3-5-7-9, B: 7-9-3-5, or a lighter 3-7 shell on a short stab)
 * picked for the smallest move from the last, in the warm register under middle C. Each bar draws a comping
 * cell that differs from the last bar's; a hit on the last triplet of the bar anticipates the next bar's chord, and
 * a bar the melody rests in gets a busier cell.
 */
internal class HolidayComp(seed: Long) {
    private val rng = Rng.stream(seed, COMP_STREAM)
    private var lastCell = -1
    private var anticipated = false
    private var anticipatedKey = -1
    private var prev = intArrayOf(DEFAULT_LOW, DEFAULT_LOW + 3, DEFAULT_LOW + 7, DEFAULT_LOW + 10)

    fun bar(plan: BarPlan, keyPc: Int, melodyRests: Boolean, out: MutableList<CompHit>) {
        out.clear()
        val pushed = anticipated
        anticipated = false
        if (plan.drumBreak) return
        val ballad = plan.kind == SectionKind.Intro || plan.feel == Feel.Ballad
        when {
            plan.kind == SectionKind.Fermata -> {
                if (plan.barInPhrase == 0) out += hit(0, plan.chord(0), keyPc, FERMATA_STEPS, strong = true)
                return
            }

            ballad -> balladBar(plan, keyPc, out)

            else -> swingBar(plan, keyPc, melodyRests, out)
        }
        // A chord held from the last triplet is not struck again on the downbeat it anticipated. A short stab, a ballad
        // bar or a new key keeps the downbeat.
        if (pushed && !ballad && keyPc == anticipatedKey) out.removeAll { it.step == 0 }
        anticipated = out.any { it.step == LAST_STEP && it.steps > SHORT }
        anticipatedKey = keyPc
    }

    private fun balladBar(plan: BarPlan, keyPc: Int, out: MutableList<CompHit>) {
        val changesMidBar = plan.chord(2) != plan.chord(0)
        out += hit(0, plan.chord(0), keyPc, if (changesMidBar) HALF_BAR_STEPS else WHOLE_BAR_STEPS, strong = true)
        if (changesMidBar) out += hit(HALF_BAR, plan.chord(2), keyPc, HALF_BAR_STEPS, strong = true)
        if (rng.nextDouble() < BALLAD_ANTICIPATE) out += hit(LAST_STEP, plan.nextDownbeat, keyPc, SHORT, false)
    }

    private fun swingBar(plan: BarPlan, keyPc: Int, melodyRests: Boolean, out: MutableList<CompHit>) {
        var cell: Int
        do {
            cell = rng.nextInt(if (melodyRests) CELLS.size else QUIET_CELLS)
        } while (cell == lastCell && CELLS.size > 1)
        lastCell = cell
        for (step in CELLS[cell]) {
            val anticipates = step == LAST_STEP || (step == HALF_BAR - 1 && plan.chord(2) != plan.chord(1))
            val chord = if (anticipates) plan.chordAcross(step + 1) else plan.chordAtStep(step)
            val strong = step % STEPS_PER_BEAT == 0 || anticipates
            val length = if (strong) LONG else SHORT
            out += hit(step, chord, keyPc, length, strong)
        }
    }

    private fun hit(step: Int, chord: JazzChord, keyPc: Int, steps: Double, strong: Boolean): CompHit {
        val shell = rng.nextDouble() < SHELL_CHANCE && steps <= SHORT
        val v = voicing(chord, keyPc, prev, shell)
        prev = v
        return CompHit(step, v, steps, strong)
    }

    companion object {
        private const val COMP_STREAM = 33
        private const val DEFAULT_LOW = 4
        private const val OCTAVE = Theory.SEMITONES_PER_OCTAVE
        private const val LOW = -1
        private const val HIGH_TOP = 22
        private const val HALF_BAR = 6
        private const val LAST_STEP = 11
        private const val SHORT = 2.4
        private const val LONG = 4.5
        private const val HALF_BAR_STEPS = 5.6
        private const val WHOLE_BAR_STEPS = 11.5
        private const val FERMATA_STEPS = 23.0
        private const val BALLAD_ANTICIPATE = 0.25
        private const val SHELL_CHANCE = 0.4

        /** Comping cells as triplet steps in a bar; the first [QUIET_CELLS] leave room under a melody. */
        private val CELLS = listOf(
            intArrayOf(0, 5),
            intArrayOf(5, 11),
            intArrayOf(3, 8),
            intArrayOf(2, 6),
            intArrayOf(0, 8),
            intArrayOf(6),
            intArrayOf(11),
            intArrayOf(0, 5, 9),
            intArrayOf(2, 5, 8, 11),
            intArrayOf(3, 6, 11),
        )
        private const val QUIET_CELLS = 7

        private val VOICING_A = intArrayOf(Quality.THIRD, Quality.FIFTH, Quality.SEVENTH, Quality.NINTH)
        private val VOICING_B = intArrayOf(Quality.SEVENTH, Quality.NINTH, Quality.THIRD, Quality.FIFTH)
        private val SHELL_37 = intArrayOf(Quality.THIRD, Quality.SEVENTH, Quality.NINTH)
        private val SHELL_73 = intArrayOf(Quality.SEVENTH, Quality.THIRD, Quality.FIFTH)

        /**
         * A rootless voicing of [chord], stacked upward from a lowest note in the left hand's register, that moves
         * least from [prev]. Always holds the chord's third and seventh.
         */
        fun voicing(chord: JazzChord, keyPc: Int, prev: IntArray, shell: Boolean): IntArray {
            val shapes = if (shell) listOf(SHELL_37, SHELL_73) else listOf(VOICING_A, VOICING_B)
            var best = stack(chord, keyPc, shapes[0], LOW)
            var bestCost = Int.MAX_VALUE
            for (shape in shapes) {
                for (low in LOW until LOW + OCTAVE) {
                    val v = stack(chord, keyPc, shape, low)
                    if (v.last() > HIGH_TOP) continue
                    val cost = moveCost(v, prev)
                    if (cost < bestCost) {
                        bestCost = cost
                        best = v
                    }
                }
            }
            return best
        }

        private fun stack(chord: JazzChord, keyPc: Int, shape: IntArray, low: Int): IntArray {
            val out = IntArray(shape.size)
            var p = Pitch.fold(chord.pc(keyPc, shape[0]), low, low + OCTAVE - 1)
            out[0] = p
            for (i in 1 until shape.size) {
                val pc = chord.pc(keyPc, shape[i])
                val q = Pitch.fold(pc, p + 1, p + OCTAVE)
                out[i] = q
                p = q
            }
            return out
        }

        private fun moveCost(v: IntArray, prev: IntArray): Int {
            var cost = 0
            for (i in v.indices) {
                val target = prev[i.coerceAtMost(prev.lastIndex)]
                cost += abs(v[i] - target)
            }
            return cost
        }
    }
}
