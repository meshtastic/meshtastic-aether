package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Voice

/** One drum stroke at [step]: [voice] at [velocity], held [steps] steps (a long snare is a brush sweep). */
internal class DrumHit(val step: Int, val voice: Voice, val velocity: Float, val steps: Double, val bright: Float)

/**
 * The drummer, on brushes. Swing is the ride's ding, ding-a with its skips varied bar to bar, the hi-hat foot on two
 * and four and a feathered kick; under a melody the snare sweeps with taps on two and four, under a solo it comps as
 * busy as the mesh. Ballads are brush sweeps with taps. The intro keeps the foot on two and four under its sleigh
 * bells, the last bar of a strain gets a fill into the next, a drum break in trading fours is a solo, and sleigh bells
 * ring only in the intro and on the head's downbeats.
 */
internal class HolidayDrums(seed: Long) {
    private val rng = Rng.stream(seed, DRUM_STREAM)

    fun bar(plan: BarPlan, activity: Double, out: MutableList<DrumHit>) {
        out.clear()
        val busy = activity.coerceIn(0.0, 1.0)
        when {
            plan.kind == SectionKind.Intro -> intro(plan, out)
            plan.kind == SectionKind.Fermata -> fermata(plan, out)
            plan.drumBreak -> drumBreak(plan, busy, out)
            plan.feel == Feel.Ballad -> ballad(plan, out)
            else -> swing(plan, busy, out)
        }
        if (plan.phraseStart && plan.kind == SectionKind.Head && plan.part != "B") {
            out += DrumHit(0, Voice.Shimmer, SLEIGH_VEL, 2.0, SLEIGH_BRIGHT)
        }
    }

    private fun intro(plan: BarPlan, out: MutableList<DrumHit>) {
        if (plan.barInPhrase == 0) out += DrumHit(0, Voice.Shimmer, SLEIGH_VEL, 2.0, SLEIGH_BRIGHT)
        out += DrumHit(BEAT_2, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        out += DrumHit(BEAT_4, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        if (plan.lastBar) {
            out += DrumHit(HALF_BAR, Voice.Snare, SWEEP_VEL, HALF_BAR.toDouble(), SNARE_BRIGHT)
        }
    }

    private fun fermata(plan: BarPlan, out: MutableList<DrumHit>) {
        if (plan.barInPhrase == 0) {
            out += DrumHit(0, Voice.HiHatOpen, RIDE_RING_VEL, FERMATA_STEPS, RIDE_BRIGHT)
            out += DrumHit(0, Voice.Kick, KICK_VEL, 2.0, KICK_BRIGHT)
        }
    }

    private fun ballad(plan: BarPlan, out: MutableList<DrumHit>) {
        if (rng.nextDouble() < LONG_SWEEP) {
            out += DrumHit(0, Voice.Snare, rng.jitter(SWEEP_VEL), LONG_SWEEP_STEPS, SNARE_BRIGHT)
        } else {
            out += DrumHit(0, Voice.Snare, rng.jitter(SWEEP_VEL), SWEEP_STEPS, SNARE_BRIGHT)
            out += DrumHit(HALF_BAR, Voice.Snare, rng.jitter(SWEEP_VEL), SWEEP_STEPS, SNARE_BRIGHT)
        }
        for (beat in intArrayOf(BEAT_2, BEAT_4)) {
            if (rng.nextDouble() < TAP_KEEP) out += DrumHit(beat, Voice.Snare, rng.jitter(TAP_VEL), 1.0, SNARE_BRIGHT)
        }
        if (rng.nextDouble() < BALLAD_PICKUP) {
            val step = BALLAD_PICKUPS[rng.nextInt(BALLAD_PICKUPS.size)]
            out += DrumHit(step, Voice.Snare, rng.jitter(GHOST_VEL), 1.0, SNARE_BRIGHT)
        }
        out += DrumHit(0, Voice.Kick, rng.jitter(FEATHER_VEL), 2.0, KICK_BRIGHT)
        out += DrumHit(BEAT_2, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        out += DrumHit(BEAT_4, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        if (plan.lastBar && rng.nextDouble() < BALLAD_FILL) {
            out += DrumHit(BEAT_4 + 1, Voice.Snare, GHOST_VEL, 1.0, SNARE_BRIGHT)
            out += DrumHit(LAST_STEP, Voice.Snare, GHOST_VEL * FILL_LIFT, 1.0, SNARE_BRIGHT)
        }
    }

    private fun swing(plan: BarPlan, busy: Double, out: MutableList<DrumHit>) {
        ride(out)
        out += DrumHit(BEAT_2, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        out += DrumHit(BEAT_4, Voice.HiHatClosed, FOOT_VEL, 1.0, FOOT_BRIGHT)
        for (beat in 0 until BEATS_PER_BAR) {
            out += DrumHit(beat * STEPS_PER_BEAT, Voice.Kick, rng.jitter(FEATHER_VEL), 2.0, KICK_BRIGHT)
        }
        val fill = plan.lastBar && rng.nextDouble() < FILL_CHANCE
        val melodySection = plan.kind == SectionKind.Head || plan.kind == SectionKind.HeadOut ||
            plan.kind == SectionKind.Tag
        if (melodySection) sweeps(fill, out)
        when {
            fill -> fillFrom(HALF_BAR, out)
            !melodySection -> soloComping(plan, busy, out)
        }
    }

    /** Brushes under a melody: a sweep each half bar and a tap on two and four. */
    private fun sweeps(fill: Boolean, out: MutableList<DrumHit>) {
        out += DrumHit(0, Voice.Snare, SWEEP_VEL * SWING_SWEEP, SWEEP_STEPS, SNARE_BRIGHT)
        if (!fill) out += DrumHit(HALF_BAR, Voice.Snare, SWEEP_VEL * SWING_SWEEP, SWEEP_STEPS, SNARE_BRIGHT)
        for (beat in intArrayOf(BEAT_2, BEAT_4)) {
            out += DrumHit(beat, Voice.Snare, rng.jitter(TAP_VEL), 1.0, SNARE_BRIGHT)
        }
    }

    /** Snare ghosts on the triplet partials and the odd kick bomb under a solo, busier with the mesh. */
    private fun soloComping(plan: BarPlan, busy: Double, out: MutableList<DrumHit>) {
        val ghost = GHOST_BASE + GHOST_BUSY * busy
        for (step in COMP_STEPS) {
            if (rng.nextDouble() < ghost) out += DrumHit(step, Voice.Snare, rng.jitter(GHOST_VEL), 1.0, SNARE_BRIGHT)
        }
        if (plan.kind == SectionKind.Solo && rng.nextDouble() < BOMB_BUSY * busy) {
            out += DrumHit(BOMB_STEPS[rng.nextInt(BOMB_STEPS.size)], Voice.Kick, BOMB_VEL, 2.0, KICK_BRIGHT)
        }
    }

    /** Ding on every beat, the skip notes that swing it, each bar a little different. */
    private fun ride(out: MutableList<DrumHit>) {
        for (beat in 0 until BEATS_PER_BAR) {
            val accent = beat % 2 == 1
            val vel = if (accent) RIDE_ACCENT_VEL else RIDE_VEL
            out += DrumHit(beat * STEPS_PER_BEAT, Voice.HiHatOpen, rng.jitter(vel), 2.0, RIDE_BRIGHT)
        }
        for (step in SKIP_STEPS) {
            if (rng.nextDouble() < SKIP_KEEP) {
                out += DrumHit(step, Voice.HiHatClosed, rng.jitter(SKIP_VEL), 1.0, RIDE_BRIGHT)
            }
        }
        if (rng.nextDouble() < EXTRA_SKIP) {
            val step = EXTRA_SKIP_STEPS[rng.nextInt(EXTRA_SKIP_STEPS.size)]
            out += DrumHit(step, Voice.HiHatClosed, SKIP_VEL, 1.0, RIDE_BRIGHT)
        }
    }

    /** Snare triplets rising from [from] to the bar line, with a kick to set up the downbeat. */
    private fun fillFrom(from: Int, out: MutableList<DrumHit>) {
        for (step in from until STEPS_PER_BAR) {
            if (step != from && rng.nextDouble() < FILL_REST) continue
            val rise = (step - from).toFloat() / (STEPS_PER_BAR - from)
            out += DrumHit(step, Voice.Snare, FILL_START + (FILL_PEAK - FILL_START) * rise, 1.0, SNARE_BRIGHT)
        }
        out += DrumHit(LAST_STEP, Voice.Kick, BOMB_VEL, 2.0, KICK_BRIGHT)
    }

    /** Four bars of brushes alone: the ride keeps time under snare and kick talk that builds to the bar line. */
    private fun drumBreak(plan: BarPlan, busy: Double, out: MutableList<DrumHit>) {
        ride(out)
        val lastOfFour = plan.barInPhrase % BarPlan.TRADE_BARS == BarPlan.TRADE_BARS - 1
        if (lastOfFour) {
            fillFrom(0, out)
            return
        }
        for (step in 0 until STEPS_PER_BAR) {
            if (rng.nextDouble() < BREAK_SNARE + BREAK_BUSY * busy) {
                out += DrumHit(step, Voice.Snare, rng.jitter(BREAK_SNARE_VEL), 1.0, SNARE_BRIGHT)
            } else if (rng.nextDouble() < BREAK_KICK) {
                out += DrumHit(step, Voice.Kick, rng.jitter(BOMB_VEL), 2.0, KICK_BRIGHT)
            }
        }
    }

    private companion object {
        const val DRUM_STREAM = 35
        const val HALF_BAR = 6
        const val BEAT_2 = 3
        const val BEAT_4 = 9
        const val LAST_STEP = 11
        const val RIDE_VEL = 0.2f
        const val RIDE_ACCENT_VEL = 0.24f
        const val SKIP_VEL = 0.14f
        const val RIDE_RING_VEL = 0.16f
        const val RIDE_BRIGHT = 0.5f
        const val SKIP_KEEP = 0.85
        const val EXTRA_SKIP = 0.18
        const val FOOT_VEL = 0.12f
        const val FOOT_BRIGHT = 0.1f
        const val FEATHER_VEL = 0.07f
        const val KICK_VEL = 0.2f
        const val BOMB_VEL = 0.22f
        const val BOMB_BUSY = 0.25
        const val KICK_BRIGHT = 0.3f
        const val SNARE_BRIGHT = 0.48f
        const val GHOST_VEL = 0.1f
        const val GHOST_BASE = 0.06
        const val GHOST_BUSY = 0.16
        const val TAP_VEL = 0.09f
        const val SWEEP_VEL = 0.2f
        const val SWEEP_STEPS = 5.6
        const val SWING_SWEEP = 0.7f
        const val LONG_SWEEP = 0.3
        const val LONG_SWEEP_STEPS = 11.0
        const val TAP_KEEP = 0.8
        const val BALLAD_PICKUP = 0.35
        const val FERMATA_STEPS = 23.0
        const val FILL_CHANCE = 0.6
        const val FILL_REST = 0.3
        const val FILL_START = 0.1f
        const val FILL_PEAK = 0.26f
        const val FILL_LIFT = 1.6f
        const val BALLAD_FILL = 0.5
        const val BREAK_SNARE = 0.3
        const val BREAK_BUSY = 0.25
        const val BREAK_SNARE_VEL = 0.18f
        const val BREAK_KICK = 0.12
        const val SLEIGH_VEL = 0.16f
        const val SLEIGH_BRIGHT = 0.5f

        /** The ride's triplet skips on the "a" of two and four. */
        val SKIP_STEPS = intArrayOf(5, 11)
        val EXTRA_SKIP_STEPS = intArrayOf(2, 8)

        /** Triplet partials where the snare comps. */
        val COMP_STEPS = intArrayOf(2, 4, 5, 8, 10, 11)
        val BOMB_STEPS = intArrayOf(8, 11)
        val BALLAD_PICKUPS = intArrayOf(5, 8, 11)
    }
}

private const val JITTER = 0.12f

/** [v] within 12% either way, so no two strokes land at quite the same weight. */
private fun Rng.jitter(v: Float): Float = v * (1f - JITTER + 2f * JITTER * nextDouble().toFloat())
