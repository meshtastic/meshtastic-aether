package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng

/** One right-hand note: [step] in the bar, [pitch] in semitones above C3 and an optional [dyad] below it. */
internal class MelNote(
    val step: Int,
    val pitch: Int,
    val steps: Int,
    val accent: Boolean,
    val dyad: Int = NO_DYAD,
) {
    companion object {
        const val NO_DYAD = Int.MIN_VALUE
    }
}

/** A tune's two-bar theme: its onsets on the 24-step grid, how long each note lasts and the scale steps between. */
internal class Theme(val onsets: IntArray, val lengths: IntArray, val moves: IntArray, val startRole: Int)

/**
 * The pianist's right hand. Each tune draws a two-bar theme; an A strain states it, sequences it a step away, varies
 * it (displaced by a triplet or turned upside down) and lands a cadence on a guide tone, and the bridge develops a
 * second theme. Strong beats snap to the chord's third, seventh, ninth or fifth; pickups approach their target from
 * a half step below. Solos are [HolidaySolo]'s. Lines keep absolute pitch, so a contour sounds as written.
 */
internal class HolidayMelody(seed: Long) {
    private val rng = Rng.stream(seed, MELODY_STREAM)
    private var themeA = newTheme()
    private var themeB = newTheme()
    private val solo = HolidaySolo(rng)
    private val pendingBar = ArrayList<MelNote>()
    private var lastHeadEnd = HEAD_START

    /** Steps into this bar that a note from the last bar still sounds. */
    var heldInto = 0
        private set

    val theme: Theme get() = themeA

    fun newTune() {
        themeA = newTheme()
        themeB = newTheme(invertOf = themeA)
        lastHeadEnd = HEAD_START
    }

    /** The notes for the bar [plan] describes, chosen by its section. [keyPc] is the key root's pitch class. */
    fun bar(plan: BarPlan, keyPc: Int, activity: Double, out: MutableList<MelNote>) {
        heldInto = out.maxOfOrNull { it.step + it.steps - STEPS_PER_BAR }?.coerceAtLeast(0) ?: 0
        out.clear()
        when (plan.kind) {
            SectionKind.Head, SectionKind.HeadOut -> headBar(plan, keyPc, out)
            SectionKind.Solo -> solo.bar(plan, keyPc, activity, themeA, out)
            SectionKind.Trades -> if (!plan.drumBreak) solo.bar(plan, keyPc, (activity + 1.0) / 2, themeA, out)
            SectionKind.Tag -> if (plan.barInPhrase % 2 == 0) {
                cadenceBar(plan, keyPc, out, final = plan.barInPhrase == plan.phraseBars - 2, pickupsInto = out)
            }
            SectionKind.Intro, SectionKind.Fermata -> Unit
        }
    }

    // --- head ---

    private fun headBar(plan: BarPlan, keyPc: Int, out: MutableList<MelNote>) {
        val unit = plan.barInPhrase / 2
        val secondBar = plan.barInPhrase % 2 == 1
        if (!secondBar) {
            pendingBar.clear()
            val bridge = plan.part == "B"
            val theme = if (bridge) themeB else themeA
            val shift = if (bridge) SEQUENCE_UP else SEQUENCE_STEP
            when (unit) {
                0 -> realize(theme, plan, keyPc, 0, invert = false, displace = 0, out)
                1 -> realize(theme, plan, keyPc, shift, invert = false, displace = 0, out)
                2 -> realize(theme, plan, keyPc, 0, invert = bridge, displace = if (bridge) 0 else STEPS_PER_BEAT, out)
                else -> {
                    cadenceBar(plan, keyPc, out, final = false, pickupsInto = pendingBar)
                    return
                }
            }
            val firstBar = out.filter { it.step < STEPS_PER_BAR }
            for (n in out) {
                if (n.step >= STEPS_PER_BAR) {
                    pendingBar += MelNote(n.step - STEPS_PER_BAR, n.pitch, n.steps, n.accent, n.dyad)
                }
            }
            out.clear()
            out += firstBar
        } else {
            out += pendingBar
            pendingBar.clear()
        }
    }

    /**
     * Writes two bars of [theme] into [out] (steps 0..23) against [plan]'s chords, [shift] scale steps from its home,
     * optionally upside down or [displace]d steps late.
     */
    @Suppress("LongParameterList")
    private fun realize(
        theme: Theme,
        plan: BarPlan,
        keyPc: Int,
        shift: Int,
        invert: Boolean,
        displace: Int,
        out: MutableList<MelNote>,
    ) {
        out.clear()
        val first = plan.chord(0)
        val home = first.guideTone(keyPc, theme.startRole, lastHeadEnd)
        val onsets = theme.onsets.map { it + displace }.filter { it < TWO_BARS }
        val strong = BooleanArray(onsets.size) { onsets[it] % HALF_BAR == 0 || theme.lengths[it] >= LONG_NOTE }
        val pitches = IntArray(onsets.size)
        var p = first.step(keyPc, home, shift)
        for (i in onsets.indices) {
            val chord = plan.chordAcross(onsets[i])
            if (i > 0) p = chord.step(keyPc, p, if (invert) -theme.moves[i] else theme.moves[i])
            if (strong[i]) p = chord.nearestGuide(keyPc, p)
            pitches[i] = p
        }
        fitRange(pitches)
        for (i in pitches.indices) {
            pitches[i] = plan.chordAcross(onsets[i]).walkInto(keyPc, pitches[i], HEAD_LOW..HEAD_HIGH, strong[i])
        }
        out += decorate(theme, plan, keyPc, onsets, pitches)
        lastHeadEnd = pitches.last()
    }

    /** Half-step approaches into beats and the odd dyad under accented long notes. */
    private fun decorate(theme: Theme, plan: BarPlan, keyPc: Int, onsets: List<Int>, pitches: IntArray): List<MelNote> {
        for (i in 0 until pitches.size - 1) {
            val approach = theme.lengths[i] <= 1 && onsets[i] % HALF_BAR != 0 && onsets[i + 1] % STEPS_PER_BEAT == 0
            val near = kotlin.math.abs(pitches[i + 1] - 1 - pitches[i]) <= APPROACH_REACH
            if (approach && near && rng.nextDouble() < APPROACH_CHANCE) pitches[i] = pitches[i + 1] - 1
        }
        return pitches.indices.map { i ->
            val accent = onsets[i] % STEPS_PER_BEAT == 0
            val chord = plan.chordAcross(onsets[i])
            val dyad = if (accent && theme.lengths[i] >= DYAD_MIN_STEPS && rng.nextDouble() < DYAD_CHANCE) {
                dyadBelow(chord, keyPc, pitches[i], rng.nextDouble() < HALF)
            } else {
                MelNote.NO_DYAD
            }
            MelNote(onsets[i], pitches[i], theme.lengths[i], accent, dyad)
        }
    }

    /**
     * Moves the whole phrase by octaves to sit best in the head's range, so its contour survives intact; a note still
     * outside is then walked back in by scale steps.
     */
    private fun fitRange(pitches: IntArray) {
        var bestShift = 0
        var bestCost = Int.MAX_VALUE
        for (k in -MAX_OCTAVE_SHIFT..MAX_OCTAVE_SHIFT) {
            val shift = k * OCTAVE
            val outside = pitches.count { it + shift !in HEAD_LOW..HEAD_HIGH }
            val drift = kotlin.math.abs(pitches.average().toInt() + shift - lastHeadEnd)
            val cost = outside * OUTSIDE_COST + drift
            if (cost < bestCost) {
                bestCost = cost
                bestShift = shift
            }
        }
        for (i in pitches.indices) pitches[i] += bestShift
    }

    /** A cadence: an enclosure or a scale run into a long guide tone (the root when [final]) on the downbeat. */
    @Suppress("LongParameterList")
    private fun cadenceBar(
        plan: BarPlan,
        keyPc: Int,
        out: MutableList<MelNote>,
        final: Boolean,
        pickupsInto: MutableList<MelNote>,
    ) {
        val chord = plan.chord(0)
        val role = if (final) Quality.ROOT else CADENCE_ROLES[rng.nextInt(CADENCE_ROLES.size)]
        val guide = chord.guideTone(keyPc, role, lastHeadEnd)
        // The tune's last note must stay the root, so only it moves by octave.
        val target = if (final) {
            Pitch.fold(guide, HEAD_LOW, HEAD_HIGH)
        } else {
            chord.walkInto(keyPc, guide, HEAD_LOW..HEAD_HIGH, strong = true)
        }
        val dyad = dyadBelow(chord, keyPc, target, sixth = true)
        // Held until the chord under it changes, so it never sustains through the next harmony; the last note of a
        // tune rings over the final chord.
        val sameBeats = (1 until BEATS_PER_BAR).firstOrNull { plan.chord(it) != chord } ?: BEATS_PER_BAR
        val hold = if (final) FINAL_HOLD else minOf(CADENCE_HOLD, sameBeats * STEPS_PER_BEAT)
        out += MelNote(0, target, hold, accent = true, dyad = dyad)
        // A tag's odd bars rest, so its cadences lead nowhere.
        if (!final && plan.kind != SectionKind.Tag && rng.nextDouble() < HALF) {
            val next = plan.chordAcross(STEPS_PER_BAR + PICKUP_A)
            val above = next.step(keyPc, target, 1)
            val from = if (above <= HEAD_HIGH) above else next.step(keyPc, target, THIRD_DOWN)
            pickupsInto += MelNote(PICKUP_A, from, 1, accent = false)
            pickupsInto += MelNote(PICKUP_B, target - 1, 1, accent = false)
        }
        lastHeadEnd = target
    }

    /** Puts a mesh node's three-note [cell] (scale steps from its chord tone [role]) into the longest rest of [out]. */
    fun insertCell(plan: BarPlan, keyPc: Int, role: Int, cell: IntArray, out: MutableList<MelNote>): Boolean {
        val start = longestRest(out, cell.size * 2) ?: return false
        var p = Pitch.fold(plan.chordAtStep(start).guideTone(keyPc, role, solo.pitch), SOLO_LOW, SOLO_HIGH)
        for (i in cell.indices) {
            val step = start + i * 2
            if (step >= STEPS_PER_BAR) break
            val chord = plan.chordAtStep(step)
            if (i > 0) p = Pitch.fold(chord.step(keyPc, p, cell[i]), SOLO_LOW, SOLO_HIGH)
            out += MelNote(step, p, 2, accent = i == 0)
        }
        out.sortBy { it.step }
        return true
    }

    /** First step of a gap of at least [span] silent steps in [notes], or null. */
    fun longestRest(notes: List<MelNote>, span: Int): Int? {
        var busyUntil = heldInto
        var best: Int? = null
        var bestLen = 0
        for (n in notes.sortedBy { it.step }) {
            val gap = n.step - busyUntil
            if (gap > bestLen) {
                bestLen = gap
                best = busyUntil
            }
            busyUntil = maxOf(busyUntil, n.step + n.steps)
        }
        if (STEPS_PER_BAR - busyUntil > bestLen) {
            bestLen = STEPS_PER_BAR - busyUntil
            best = busyUntil
        }
        return if (bestLen >= span) best else null
    }

    // --- shared ---

    private fun newTheme(invertOf: Theme? = null): Theme {
        val r = RHYTHMS[rng.nextInt(RHYTHMS.size)]
        val onsets = IntArray(r.size / 2) { r[2 * it] }
        val lengths = IntArray(r.size / 2) { r[2 * it + 1] }
        val moves = IntArray(onsets.size) { i ->
            if (i == 0) 0 else invertOf?.moves?.getOrNull(i)?.let { -it } ?: MOVES[rng.nextInt(MOVES.size)]
        }
        return Theme(onsets, lengths, moves, THEME_ROLES[rng.nextInt(THEME_ROLES.size)])
    }

    companion object {
        private const val MELODY_STREAM = 32
        private const val TWO_BARS = 2 * STEPS_PER_BAR
        private const val HALF_BAR = STEPS_PER_BAR / 2
        private const val LONG_NOTE = 5
        private const val HEAD_LOW = 12
        private const val HEAD_HIGH = 31
        private const val HEAD_START = 19
        const val SOLO_LOW = 12
        const val SOLO_HIGH = 33
        private const val SEQUENCE_STEP = 2
        private const val SEQUENCE_UP = 1
        private const val APPROACH_CHANCE = 0.5
        private const val APPROACH_REACH = 3
        private const val MAX_OCTAVE_SHIFT = 2
        private const val THIRD_DOWN = -2
        private const val DYAD_CHANCE = 0.5
        private const val DYAD_MIN_STEPS = 3
        private const val HALF = 0.5
        private const val CADENCE_HOLD = 9
        private const val FINAL_HOLD = 21
        private const val OCTAVE = 12
        private const val OUTSIDE_COST = 100
        private const val THIRD_STEPS = 2
        private const val SIXTH_STEPS = 5
        private const val PICKUP_A = 10
        private const val PICKUP_B = 11

        private val CADENCE_ROLES = intArrayOf(Quality.THIRD, Quality.NINTH, Quality.THIRD)
        private val THEME_ROLES = intArrayOf(Quality.THIRD, Quality.FIFTH, Quality.NINTH, Quality.SEVENTH)

        /** Scale-step moves a theme draws from, weighted toward steps with the odd leap. */
        private val MOVES = intArrayOf(-1, -1, -1, 1, 1, 1, -2, -2, 2, 2, 3, -3)

        /** Two-bar theme rhythms as onset, length pairs on the 24-step triplet grid. */
        private val RHYTHMS = listOf(
            intArrayOf(0, 2, 2, 1, 3, 3, 6, 6, 14, 1, 15, 3, 18, 6),
            intArrayOf(2, 1, 3, 2, 5, 1, 6, 5, 11, 1, 12, 2, 14, 4),
            intArrayOf(0, 3, 3, 3, 6, 2, 8, 4, 12, 6, 18, 3, 21, 3),
            intArrayOf(5, 1, 6, 2, 8, 1, 9, 3, 12, 8, 20, 1, 21, 3),
            intArrayOf(0, 1, 2, 1, 3, 1, 5, 1, 6, 6, 15, 2, 17, 1, 18, 6),
            intArrayOf(3, 2, 5, 4, 9, 2, 11, 4, 17, 1, 18, 6),
            intArrayOf(0, 5, 5, 1, 6, 3, 9, 3, 12, 3, 15, 3, 18, 6),
        )

        /**
         * The chord-scale third (or, when [sixth], the sixth) below [pitch] over [chord]: a parallel third or sixth.
         * Falls back to the other interval when the scale gives neither a minor nor a major one.
         */
        fun dyadBelow(chord: JazzChord, keyPc: Int, pitch: Int, sixth: Boolean): Int {
            val third = chord.step(keyPc, pitch, -THIRD_STEPS)
            val sixthBelow = chord.step(keyPc, pitch, -SIXTH_STEPS)
            val firstChoice = if (sixth) sixthBelow else third
            val second = if (sixth) third else sixthBelow
            return when {
                pitch - firstChoice in DYAD_INTERVALS -> firstChoice
                pitch - second in DYAD_INTERVALS -> second
                else -> MelNote.NO_DYAD
            }
        }

        /** Minor and major thirds and sixths. */
        val DYAD_INTERVALS = setOf(3, 4, 8, 9)
    }
}

/**
 * [p] walked into [range] by scale steps rather than folded an octave, so the line never jumps; a [strong] note that
 * had to move lands on a guide tone.
 */
private fun JazzChord.walkInto(keyPc: Int, p: Int, range: IntRange, strong: Boolean): Int {
    var q = p
    while (q > range.last) q = step(keyPc, q, -1)
    while (q < range.first) q = step(keyPc, q, 1)
    val guide = if (strong && p !in range) nearestGuide(keyPc, q) else q
    return if (guide in range) guide else nearestGuide(keyPc, q - (guide - q))
}
