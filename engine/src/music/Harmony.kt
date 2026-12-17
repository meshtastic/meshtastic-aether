package org.meshtastic.aether.music

import kotlin.math.exp

/** A seventh chord stacked in thirds on a scale step of [mode]; [voicing] holds absolute scale steps, one per voice. */
class Chord(val mode: Mode, val rootStep: Int, val voicing: List<Int>) {
    val voiceSemitones: List<Int> get() = voicing.map(mode::semitoneOfStep)

    val rootSemitone: Int get() = mode.semitoneOfStep(rootStep)

    /**
     * Pitch class (0..11) of chord role 0 root, 1 third, 2 fifth, 3 seventh, 4 ninth. Where the ninth would be a minor
     * ninth (the chord on the mode's Phrygian degree), role 4 doubles the fifth: a semitone over the root is the one
     * tension a node's hash should never land on.
     */
    fun roleSemitone(role: Int): Int {
        val step = if (role == NINTH && minorNinth()) rootStep + 2 * FIFTH else rootStep + 2 * role
        return mode.semitoneOfStep(step).mod(Theory.SEMITONES_PER_OCTAVE)
    }

    private fun minorNinth(): Boolean =
        (mode.semitoneOfStep(rootStep + 2 * NINTH) - rootSemitone).mod(Theory.SEMITONES_PER_OCTAVE) == 1

    /**
     * Ratio factor per pitch class 0..11: a comma shift for this chord's tones (see [Tuning]), 1 elsewhere. The voices,
     * which the bed sustains for minutes, are tuned first; the ninth role's tone, an ornament, is tuned against them
     * at a quarter weight so it never out-votes the bed.
     */
    private val factors: DoubleArray by lazy {
        val voices = voiceSemitones.map { it.mod(Theory.SEMITONES_PER_OCTAVE) }.distinct()
        val ninth = roleSemitone(NINTH)
        val tones = if (ninth in voices) voices else voices + ninth
        val f = DoubleArray(Theory.SEMITONES_PER_OCTAVE) { 1.0 }
        Tuning.shifts(tones, lightFrom = voices.size).forEachIndexed { i, shift -> f[tones[i]] = Tuning.factor(shift) }
        f
    }

    /** Just ratio of [semitone] above the key, tuned for this chord: pure intervals between its tones. */
    fun ratio(semitone: Int): Double = Theory.justRatio(semitone) * factors[semitone.mod(Theory.SEMITONES_PER_OCTAVE)]

    companion object {
        /** Chord roles a node can play: root, third, fifth, seventh and ninth. */
        const val ROLES = 5
        private const val FIFTH = 2
        private const val NINTH = 4
    }
}

class Harmony(seed: Long, initialMode: Mode = Mode.Ionian) {
    private val rng = Rng.stream(seed, 1)

    /** A placeholder until the first [next]; it never sounds. */
    var current: Chord = Chord(initialMode, 0, INITIAL_VOICING)
        private set

    private var started = false

    /** Chords since the tonic last sounded; the home pull on the tonic grows with it. */
    private var sinceTonic = 0

    /**
     * The next chord in [mode]: a new root that is never diminished, voices led by the smallest total step motion.
     * Leaving a scale of another size (7 notes to a pentatonic or back) first rescales the previous voicing to the new
     * size.
     */
    fun next(mode: Mode): Chord {
        val n = mode.size
        val prev = rescaled(current, n)
        if (!started) {
            started = true
            current = Chord(mode, 0, lead(prev.voicing, 0, n))
            return current
        }
        val scale = n / DIATONIC_NOTES.toDouble()
        val allCandidates = (0 until n).filter { it != prev.rootStep && (n != DIATONIC_NOTES || !diminished(mode, it)) }
        val stepwiseCandidates = allCandidates.filter { root ->
            val res = leadResult(prev.voicing, IntArray(VOICES) { (root + 2 * it).mod(n) }, n)
            res.stepwise && res.held
        }
        val candidates = if (stepwiseCandidates.isNotEmpty()) stepwiseCandidates else allCandidates
        val weights = candidates.map { root ->
            val mean = lead(prev.voicing, root, n).average()
            val drift = maxOf(0.0, kotlin.math.abs(mean - CENTRE * scale) - 2.0 * scale)
            val home = if (root == 0) 1.0 + HOME_PULL * minOf(sinceTonic, HOME_CAP) else 1.0
            WEIGHTS[(root - prev.rootStep).mod(n)] * exp(-RECENTRE * drift) * home
        }
        var pick = rng.nextDouble() * weights.sum()
        var root = candidates.last()
        for (i in candidates.indices) {
            pick -= weights[i]
            if (pick < 0) {
                root = candidates[i]
                break
            }
        }
        val baseTargets = IntArray(VOICES) { (root + 2 * it).mod(n) }
        val voicing = pickVoicing(prev.voicing, mode, root, n, baseTargets)
        current = Chord(mode, root, voicing)
        sinceTonic = if (root == 0) 0 else sinceTonic + 1
        return current
    }

    /**
     * Picks the voicing for [root] in [mode]: usually a stacked seventh, and occasionally a suspended (sus2 or sus4)
     * voicing in 7-note modes when that voicing still satisfies strict stepwise motion with a held common tone and
     * avoids minor-second or tritone rubs against the root.
     */
    private fun pickVoicing(prev: List<Int>, mode: Mode, root: Int, n: Int, seventhTargets: IntArray): List<Int> {
        val base = leadResult(prev, seventhTargets, n).voicing
        val suspend = n == DIATONIC_NOTES && rng.nextDouble() < SUSPENDED_CHANCE
        val colors = if (suspend) suspensions(mode, root, n) else emptyList()
        val alt = if (colors.isEmpty()) null else leadResult(prev, colors[rng.nextInt(colors.size)], n)
        return if (alt != null && suspensionFits(alt) && wolfFree(Chord(mode, root, alt.voicing))) alt.voicing else base
    }

    /** The sus2 and sus4 targets [mode] allows on [root]: a whole-tone second, a perfect fourth. */
    private fun suspensions(mode: Mode, root: Int, n: Int): List<IntArray> {
        val colors = ArrayList<IntArray>(2)
        val base = mode.semitoneOfStep(root)
        val second = (mode.semitoneOfStep(root + 1) - base).mod(Theory.SEMITONES_PER_OCTAVE)
        val fourth = (mode.semitoneOfStep(root + FOURTH_STEP) - base).mod(Theory.SEMITONES_PER_OCTAVE)
        if (second == MAJOR_SECOND_SEMITONES) colors += susTargets(root, 1, n)
        if (fourth == PERFECT_FOURTH_SEMITONES) colors += susTargets(root, FOURTH_STEP, n)
        return colors
    }

    private fun susTargets(root: Int, suspended: Int, n: Int): IntArray =
        intArrayOf(root.mod(n), (root + suspended).mod(n), (root + FIFTH_STEPS).mod(n), (root + SEVENTH_STEP).mod(n))

    private fun suspensionFits(alt: LeadResult): Boolean =
        alt.stepwise && alt.held && alt.voicing.all { it in MIN_SUS_STEP..MAX_SUS_STEP }

    /** True when no pair of chord tones sits a syntonic comma off a simple interval. */
    private fun wolfFree(chord: Chord): Boolean {
        val ratios = chord.voiceSemitones.map { chord.ratio(it) }
        for (i in ratios.indices) {
            for (j in i + 1 until ratios.size) {
                var interval = maxOf(ratios[i], ratios[j]) / minOf(ratios[i], ratios[j])
                while (interval >= 2.0) interval /= 2.0
                for (wolf in WOLVES) if (kotlin.math.abs(interval - wolf) < WOLF_EPS) return false
            }
        }
        return true
    }

    private fun rescaled(chord: Chord, n: Int): Chord {
        val old = chord.mode.size
        if (old == n) return chord
        fun step(s: Int): Int = kotlin.math.round(s * n / old.toDouble()).toInt()
        return Chord(chord.mode, step(chord.rootStep).mod(n), chord.voicing.map(::step))
    }

    /** A root whose fifth (four scale steps up) is not a perfect fifth. */
    private fun diminished(mode: Mode, root: Int): Boolean {
        val fifth = mode.semitoneOfStep(root + FIFTH_STEPS) - mode.semitoneOfStep(root)
        return fifth.mod(Theory.SEMITONES_PER_OCTAVE) != PERFECT_FIFTH_SEMITONES
    }

    private class LeadResult(val voicing: List<Int>, val stepwise: Boolean, val held: Boolean)

    /**
     * Each voice holds or moves one scale step, at least one holds, and the voicing is kept near [CENTRE] (scaled to
     * [n] notes per octave).
     */
    private fun lead(prev: List<Int>, root: Int, n: Int): List<Int> =
        leadResult(prev, IntArray(VOICES) { (root + 2 * it).mod(n) }, n).voicing

    private fun leadResult(prev: List<Int>, targets: IntArray, n: Int): LeadResult {
        val scale = n / DIATONIC_NOTES.toDouble()
        val reach = n / 2
        var best: List<Int> = prev
        var bestCost = Double.MAX_VALUE
        var bestRank = -1
        var bestStepwise = false
        var bestHeld = false
        for (perm in PERMUTATIONS) {
            var cost = 0.0
            var held = false
            var stepwise = true
            val out = ArrayList<Int>(VOICES)
            for (i in 0 until VOICES) {
                val t = targets[perm[i]]
                val step = (-reach..reach).map { prev[i] + it }.first { it.mod(n) == t }
                val move = kotlin.math.abs(step - prev[i])
                if (move > 1) stepwise = false
                cost += move
                if (move == 0) held = true
                cost += WANDER * maxOf(0.0, kotlin.math.abs(step - CENTRE * scale) - BAND * scale)
                out += step
            }
            val rank = (if (stepwise) 2 else 0) + (if (held) 1 else 0)
            if (rank > bestRank || (rank == bestRank && cost < bestCost)) {
                bestCost = cost
                bestRank = rank
                bestStepwise = stepwise
                bestHeld = held
                best = out
            }
        }
        return LeadResult(best, bestStepwise, bestHeld)
    }

    private companion object {
        /** Voices in a chord: the four notes of a seventh or suspended chord. */
        const val VOICES = 4
        const val DIATONIC_NOTES = 7
        const val FOURTH_STEP = 3
        const val FIFTH_STEPS = 4
        const val SEVENTH_STEP = 6
        const val MAJOR_SECOND_SEMITONES = 2
        const val PERFECT_FOURTH_SEMITONES = 5
        const val PERFECT_FIFTH_SEMITONES = 7
        const val SUSPENDED_CHANCE = 0.35
        const val MIN_SUS_STEP = 3
        const val MAX_SUS_STEP = 17
        const val WOLF_EPS = 1e-6
        val WOLVES = doubleArrayOf(40.0 / 27.0, 27.0 / 20.0, 32.0 / 27.0, 27.0 / 16.0)

        /** The first chord: the tonic seventh an octave above the key root, scale steps 7, 9, 11 and 13. */
        val INITIAL_VOICING = listOf(7, 9, 11, 13)

        /** Preference for the root moving by interval 0..6 steps: fourths and fifths over seconds and sevenths. */
        val WEIGHTS = doubleArrayOf(0.0, 2.0, 2.0, 3.0, 3.0, 2.0, 1.0)
        const val CENTRE = 10.0
        const val BAND = 5.0
        const val WANDER = 2.0

        /**
         * Each chord away from the tonic adds this much to its weight, so the key is confirmed by a home chord every
         * few changes instead of only implied by the pitch set.
         */
        const val HOME_PULL = 1.0

        /** The pull stops growing here, so it never outweighs [RECENTRE]'s hold on the register. */
        const val HOME_CAP = 6

        /** Strictly stepwise leading can only drift, so roots whose voicing moves toward [CENTRE] are favoured. */
        const val RECENTRE = 0.7
        val PERMUTATIONS: List<IntArray> = buildList {
            fun go(prefix: List<Int>) {
                if (prefix.size == VOICES) {
                    add(prefix.toIntArray())
                } else {
                    for (i in 0 until VOICES) if (i !in prefix) go(prefix + i)
                }
            }
            go(emptyList())
        }
    }
}
