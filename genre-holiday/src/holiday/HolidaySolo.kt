package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng

/**
 * The pianist's solo: phrases of one to three bars of swung eighths through each chord's scale, leaning on guide
 * tones on the beat, the odd triplet run, a held guide tone to end a phrase and a breath after it, and now and then
 * a quote of the tune's theme. The busier the mesh, the more notes.
 */
internal class HolidaySolo(private val rng: Rng) {
    /** Where the line stands, in semitones above C3. */
    var pitch = START
        private set
    private var dir = 1
    private var phraseLeft = 0
    private var restLeft = 0

    fun bar(plan: BarPlan, keyPc: Int, activity: Double, theme: Theme, out: MutableList<MelNote>) {
        if (restLeft > 0) {
            restLeft--
            return
        }
        if (phraseLeft <= 0) {
            phraseLeft = 1 + rng.nextInt(MAX_PHRASE_BARS)
            if (rng.nextDouble() < QUOTE_CHANCE) {
                quote(plan, keyPc, theme, out)
                phraseLeft = 0
                restLeft = rng.nextInt(2)
                return
            }
        }
        line(plan, keyPc, activity.coerceIn(0.0, 1.0), out)
        phraseLeft--
        if (phraseLeft == 0) endPhrase(plan, keyPc, out)
    }

    private fun line(plan: BarPlan, keyPc: Int, activity: Double, out: MutableList<MelNote>) {
        val density = DENSITY_BASE + DENSITY_ACTIVITY * activity
        val triplets = rng.nextDouble() < TRIPLET_RUN_CHANCE * (HALF + activity)
        for (step in 0 until STEPS_PER_BAR) {
            val swung = step % STEPS_PER_BEAT != 1
            val play = (triplets && step >= HALF_BAR) || (swung && rng.nextDouble() < density)
            if (play) out += next(plan.chordAtStep(step), keyPc, step)
        }
    }

    private fun next(chord: JazzChord, keyPc: Int, step: Int): MelNote {
        val onBeat = step % STEPS_PER_BEAT == 0
        if (rng.nextDouble() < TURN_CHANCE) dir = -dir
        val size = if (rng.nextDouble() < SKIP_CHANCE) 2 else 1
        var p = chord.step(keyPc, pitch, dir * size)
        if (onBeat && rng.nextDouble() < SNAP_CHANCE) p = chord.nearestGuide(keyPc, p)
        if (p > HolidayMelody.SOLO_HIGH || p < HolidayMelody.SOLO_LOW) {
            dir = -dir
            p = chord.step(keyPc, pitch, dir * size)
        }
        pitch = p
        return MelNote(step, p, if (onBeat) 2 else 1, onBeat)
    }

    /** Holds the phrase's last note on a guide tone and maybe takes a bar's breath. */
    private fun endPhrase(plan: BarPlan, keyPc: Int, out: MutableList<MelNote>) {
        restLeft = if (rng.nextDouble() < HALF) 1 else 0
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
            if (i > 0) {
                p = Pitch.fold(chord.step(keyPc, p, theme.moves[i]), HolidayMelody.SOLO_LOW, HolidayMelody.SOLO_HIGH)
            }
            out += MelNote(theme.onsets[i], p, theme.lengths[i], theme.onsets[i] % STEPS_PER_BEAT == 0)
        }
        pitch = p
    }

    private companion object {
        const val START = 19
        const val HALF = 0.5
        const val HALF_BAR = STEPS_PER_BAR / 2
        const val HOLD_STEPS = 6
        const val MAX_PHRASE_BARS = 3
        const val QUOTE_CHANCE = 0.2
        const val DENSITY_BASE = 0.35
        const val DENSITY_ACTIVITY = 0.45
        const val TRIPLET_RUN_CHANCE = 0.12
        const val TURN_CHANCE = 0.28
        const val SKIP_CHANCE = 0.2
        const val SNAP_CHANCE = 0.6
    }
}
