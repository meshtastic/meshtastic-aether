package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng

/**
 * The pianist's solo, built a beat at a time from jazz cells: a quarter, a pair of swung eighths, a triplet run, a
 * chromatic approach into the next beat's guide tone, or an enclosure (a scale tone above, a half step below, then the
 * target). Each phrase of one to three bars repeats its own rhythm of cells with new pitches, varying a beat now and
 * then, so the line has motifs rather than coin-flip notes; it ends on a held guide tone and breathes. Now and then it
 * quotes the tune's theme. The busier the mesh, the fewer rests and the more runs.
 */
internal class HolidaySolo(private val rng: Rng) {
    /** Where the line stands, in semitones above C3. */
    var pitch = START
        private set
    private var dir = 1
    private var phraseLeft = 0
    private var restLeft = 0
    private val motif = IntArray(BEATS_PER_BAR)

    /** A guide tone the next beat must land on, set by an approach or enclosure, or [NONE]. */
    private var target = NONE

    fun bar(plan: BarPlan, keyPc: Int, activity: Double, theme: Theme, out: MutableList<MelNote>) {
        if (restLeft > 0) {
            restLeft--
            target = NONE
            return
        }
        val busy = activity.coerceIn(0.0, 1.0)
        if (phraseLeft <= 0) {
            phraseLeft = 1 + rng.nextInt(MAX_PHRASE_BARS)
            if (rng.nextDouble() < QUOTE_CHANCE) {
                quote(plan, keyPc, theme, out)
                phraseLeft = 0
                restLeft = rng.nextInt(2)
                return
            }
            for (b in motif.indices) motif[b] = drawCell(busy)
        } else if (rng.nextDouble() < VARY_CHANCE) {
            motif[rng.nextInt(BEATS_PER_BAR)] = drawCell(busy)
        }
        for (beat in 0 until BEATS_PER_BAR) playCell(motif[beat], plan, keyPc, beat, out)
        phraseLeft--
        if (phraseLeft == 0) endPhrase(plan, keyPc, out)
    }

    private fun drawCell(busy: Double): Int {
        // A busy mesh fills the air with node notes, so the solo keeps half its rests and only half again its runs.
        val restWeight = REST_WEIGHT * (1.0 - HALF * busy)
        val runWeight = RUN_WEIGHT * (1.0 + HALF * busy)
        val roll = rng.nextDouble() * (restWeight + runWeight + OTHER_WEIGHTS)
        return when {
            roll < restWeight -> REST
            roll < restWeight + runWeight -> TRIPLET
            else -> OTHER_CELLS[rng.nextInt(OTHER_CELLS.size)]
        }
    }

    private fun playCell(cell: Int, plan: BarPlan, keyPc: Int, beat: Int, out: MutableList<MelNote>) {
        val base = beat * STEPS_PER_BEAT
        val chord = plan.chordAtStep(base)
        val landing = target
        target = NONE
        // A rest never swallows the guide tone a lead just set up.
        if (cell == REST && landing == NONE) return
        val first = if (landing != NONE) landing else move(chord, keyPc, snap = true)
        pitch = first
        // An enclosure would start on its upper neighbor; after a lead the landing note comes first.
        val play = if (landing != NONE && cell == ENCLOSURE) APPROACH else cell
        when (play) {
            REST,
            QUARTER,
            -> out += MelNote(base, first, STEPS_PER_BEAT, accent = true)

            EIGHTHS -> {
                out += MelNote(base, first, 2, accent = true)
                out += MelNote(base + 2, move(chord, keyPc, snap = false), 1, accent = false)
            }

            TRIPLET -> {
                out += MelNote(base, first, 1, accent = true)
                out += MelNote(base + 1, move(chord, keyPc, snap = false), 1, accent = false)
                out += MelNote(base + 2, move(chord, keyPc, snap = false), 1, accent = false)
            }

            APPROACH, ENCLOSURE -> lead(play, plan, keyPc, base, out)
        }
    }

    /** An approach or enclosure from this beat into the next beat's guide tone, which the next cell then plays. */
    private fun lead(cell: Int, plan: BarPlan, keyPc: Int, base: Int, out: MutableList<MelNote>) {
        val first = pitch
        val nextChord = plan.chordAcross(base + STEPS_PER_BEAT)
        val goal = clamp(nextChord.nearestGuide(keyPc, first + dir * 2))
        val chord = plan.chordAtStep(base)
        if (cell == ENCLOSURE) {
            out += MelNote(base, clamp(nextChord.step(keyPc, goal, 1)), 2, accent = true)
        } else {
            out += MelNote(base, first, 2, accent = true)
        }
        val from = if (cell == ENCLOSURE || first < goal) goal - 1 else goal + 1
        out += MelNote(base + 2, from, 1, accent = false)
        pitch = from
        target = goal
        if (chord != nextChord) dir = if (goal >= first) 1 else -1
    }

    private fun move(chord: JazzChord, keyPc: Int, snap: Boolean): Int {
        if (rng.nextDouble() < TURN_CHANCE) dir = -dir
        val size = if (rng.nextDouble() < SKIP_CHANCE) 2 else 1
        var p = chord.step(keyPc, pitch, dir * size)
        if (snap && rng.nextDouble() < SNAP_CHANCE) p = chord.nearestGuide(keyPc, p)
        if (p > HolidayMelody.SOLO_HIGH || p < HolidayMelody.SOLO_LOW) {
            dir = -dir
            p = chord.step(keyPc, pitch, dir * size)
        }
        pitch = clamp(p)
        return pitch
    }

    private fun clamp(p: Int): Int = Pitch.fold(p, HolidayMelody.SOLO_LOW, HolidayMelody.SOLO_HIGH)

    /** Holds the phrase's last note on a guide tone and maybe takes a bar's breath. */
    private fun endPhrase(plan: BarPlan, keyPc: Int, out: MutableList<MelNote>) {
        restLeft = if (rng.nextDouble() < HALF) 1 else 0
        target = NONE
        if (out.isEmpty()) return
        val last = out.removeAt(out.lastIndex)
        val held = plan.chordAtStep(last.step).nearestGuide(keyPc, last.pitch)
        pitch = held
        out += MelNote(last.step, held, HOLD_STEPS, true)
    }

    /** The theme's opening bar played from where the line stands. */
    private fun quote(plan: BarPlan, keyPc: Int, theme: Theme, out: MutableList<MelNote>) {
        var p = plan.chord(0).nearestGuide(keyPc, pitch)
        for (i in theme.onsets.indices) {
            if (theme.onsets[i] >= STEPS_PER_BAR) break
            val chord = plan.chordAtStep(theme.onsets[i])
            if (i > 0) p = clamp(chord.step(keyPc, p, theme.moves[i]))
            out += MelNote(theme.onsets[i], p, theme.lengths[i], theme.onsets[i] % STEPS_PER_BEAT == 0)
        }
        pitch = p
    }

    private companion object {
        const val START = 19
        const val NONE = Int.MIN_VALUE
        const val HALF = 0.5
        const val HOLD_STEPS = 6
        const val MAX_PHRASE_BARS = 3
        const val QUOTE_CHANCE = 0.15
        const val VARY_CHANCE = 0.35
        const val TURN_CHANCE = 0.25
        const val SKIP_CHANCE = 0.2
        const val SNAP_CHANCE = 0.7
        const val REST_WEIGHT = 1.2
        const val RUN_WEIGHT = 0.8
        const val OTHER_WEIGHTS = 3.0

        const val REST = 0
        const val QUARTER = 1
        const val EIGHTHS = 2
        const val TRIPLET = 3
        const val APPROACH = 4
        const val ENCLOSURE = 5
        val OTHER_CELLS = intArrayOf(QUARTER, EIGHTHS, EIGHTHS, APPROACH, ENCLOSURE)
    }
}
