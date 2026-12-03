package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng
import kotlin.math.abs

/** One bass note: [pitch] in semitones above C3 at [step], held [steps] steps; [ghost] is a soft triplet skip. */
internal class BassNote(val step: Int, val pitch: Int, val steps: Double, val ghost: Boolean)

/**
 * The upright bass. It walks in swing (the root on each new chord, chord and scale tones stepping toward the next
 * root, and a chromatic approach from a half step away on the beat before the change, from the side the line is
 * already moving), plays in two over ballads and the heads' first strains, and holds a pedal (the dominant under
 * intros, the tonic under fermatas), with the odd ghosted triplet skip.
 */
internal class HolidayBass(seed: Long) {
    private val rng = Rng.stream(seed, BASS_STREAM)
    private var last = START

    fun bar(plan: BarPlan, keyPc: Int, out: MutableList<BassNote>) {
        out.clear()
        if (plan.drumBreak) return
        when (style(plan)) {
            Style.Pedal -> pedal(plan, keyPc, out)
            Style.Two -> two(plan, keyPc, out)
            Style.Walk -> walk(plan, keyPc, out)
        }
    }

    private enum class Style { Pedal, Two, Walk }

    private fun style(plan: BarPlan): Style = when {
        plan.kind == SectionKind.Intro || plan.kind == SectionKind.Fermata -> Style.Pedal
        plan.feel == Feel.Ballad -> Style.Two
        plan.kind == SectionKind.Head && (plan.part == "A1" || plan.part == "A2") -> Style.Two
        else -> Style.Walk
    }

    private fun pedal(plan: BarPlan, keyPc: Int, out: MutableList<BassNote>) {
        if (plan.kind == SectionKind.Fermata && plan.barInPhrase > 0) return
        // Intros sit on the dominant, fermatas on the tonic.
        val pedalPc = if (plan.kind == SectionKind.Intro) (keyPc + FIFTH_SEMITONES).mod(OCTAVE) else keyPc
        last = toward(pedalPc, last)
        val hold = if (plan.kind == SectionKind.Fermata) FERMATA_STEPS else BAR_STEPS
        out += BassNote(0, last, hold, ghost = false)
    }

    private fun two(plan: BarPlan, keyPc: Int, out: MutableList<BassNote>) {
        val first = plan.chord(0)
        last = toward(first.rootPc(keyPc), last)
        out += BassNote(0, last, TWO_STEPS, ghost = false)
        val third = plan.chord(2)
        val p = if (third != first) {
            toward(third.rootPc(keyPc), last)
        } else {
            val target = plan.nextDownbeat.rootPc(keyPc)
            approach(target, last, third, keyPc, chromatic = rng.nextDouble() < HALF)
        }
        if (rng.nextDouble() < SKIP_CHANCE) out += BassNote(HALF_BAR - 1, p, 1.0, ghost = true)
        last = p
        out += BassNote(HALF_BAR, p, TWO_STEPS, ghost = false)
    }

    /**
     * Walks each chord's span of beats as a line: its first beat on the root (now and then the third), its last on an
     * approach into the next chord's root, and the beats between stepping through the chord-scale from one to the
     * other.
     */
    private fun walk(plan: BarPlan, keyPc: Int, out: MutableList<BassNote>) {
        var beat = 0
        while (beat < BEATS_PER_BAR) {
            val chord = plan.chord(beat)
            var end = beat + 1
            while (end < BEATS_PER_BAR && plan.chord(end) == chord) end++
            val nextRootPc = (if (end < BEATS_PER_BAR) plan.chord(end) else plan.nextDownbeat).rootPc(keyPc)
            val line = spanLine(chord, keyPc, end - beat, nextRootPc, firstBeat = beat == 0)
            for (k in line.indices) {
                val step = (beat + k) * STEPS_PER_BEAT
                if (beat + k > 0 && rng.nextDouble() < SKIP_CHANCE) out += BassNote(step - 1, last, 1.0, ghost = true)
                last = line[k]
                out += BassNote(step, line[k], WALK_STEPS, ghost = false)
            }
            beat = end
        }
    }

    private fun spanLine(chord: JazzChord, keyPc: Int, span: Int, nextRootPc: Int, firstBeat: Boolean): IntArray {
        val line = IntArray(span)
        val firstRole = if (!firstBeat || rng.nextDouble() < ROOT_ON_ONE) Quality.ROOT else Quality.THIRD
        val drawn = toward(chord.pc(keyPc, firstRole), last)
        // Near the floor a third can only be reached by an octave leap; the root is always near the approach note.
        line[0] = if (abs(drawn - last) <= FIFTH_SEMITONES) drawn else toward(chord.pc(keyPc, Quality.ROOT), last)
        if (span >= 2) {
            line[span - 1] = approach(nextRootPc, line[0], chord, keyPc, rng.nextDouble() < CHROMATIC)
            for (k in 1 until span - 1) {
                val ideal = line[0] + (line[span - 1] - line[0]) * k / (span - 1)
                line[k] = passing(chord, keyPc, ideal, avoid = line[k - 1], also = line[0])
            }
        }
        return line
    }

    /** The chord-scale tone nearest [ideal] that is neither [avoid] nor [also], so the line keeps moving. */
    private fun passing(chord: JazzChord, keyPc: Int, ideal: Int, avoid: Int, also: Int): Int {
        for (d in 0..FAR) {
            for (p in intArrayOf(ideal + d, ideal - d)) {
                val free = p != avoid && p != also
                if (free && p in LOW..HIGH && chord.inScale(keyPc, p)) return p
            }
        }
        return Pitch.fold(ideal, LOW, HIGH)
    }

    /**
     * The note before a change: a half step from the next root on the side the line comes from ([chromatic]), or the
     * next root's dominant, a fifth above it.
     */
    private fun approach(targetPc: Int, from: Int, chord: JazzChord, keyPc: Int, chromatic: Boolean): Int {
        val target = toward(targetPc, from)
        val below = if (target - 1 >= LOW) target - 1 else target + 1
        val p = if (chromatic || target == from) {
            if (from <= target) below else target + 1
        } else {
            val fifth = Pitch.nearest((targetPc + FIFTH_SEMITONES).mod(OCTAVE), from)
            if (abs(fifth - target) <= FIFTH_SEMITONES && chord.inScale(keyPc, fifth)) fifth else below
        }
        return Pitch.fold(p, LOW, HIGH)
    }

    private fun toward(pc: Int, from: Int): Int = Pitch.fold(Pitch.nearest(pc, from), LOW, HIGH)

    companion object {
        private const val BASS_STREAM = 34
        private const val LOW = -20
        private const val HIGH = -1
        private const val START = -12
        private const val FAR = 5
        private const val FIFTH_SEMITONES = 7
        private const val OCTAVE = 12
        private const val HALF = 0.5
        private const val HALF_BAR = 6
        private const val ROOT_ON_ONE = 0.85
        private const val CHROMATIC = 0.7
        private const val SKIP_CHANCE = 0.15
        private const val WALK_STEPS = 2.8
        private const val TWO_STEPS = 5.6
        private const val BAR_STEPS = 11.5
        private const val FERMATA_STEPS = 23.0
    }
}
