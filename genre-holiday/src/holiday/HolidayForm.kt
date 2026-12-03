package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.Rng

/** What a phrase of the tune is: the band plays each differently. */
internal enum class SectionKind(val label: String) {
    Intro("intro"),
    Head("head"),
    Solo("piano solo"),
    Trades("trading fours"),
    HeadOut("head out"),
    Tag("tag"),
    Fermata("fermata"),
}

/** How the trio feels the time over a whole tune. */
internal enum class Feel { Ballad, Swing }

/** One phrase of a tune: its section, which strain of the AABA form it plays ("A1", "B", ...) and its chart. */
internal class PhraseSpec(val kind: SectionKind, val part: String, val template: List<Change>) {
    val bars: Int = template.sumOf { it.beats } / BEATS_PER_BAR
}

/** Where the band is: the phrase, the bar within it and the chord on each beat of this bar and of the next. */
internal class BarPlan {
    var kind = SectionKind.Head
    var part = "A1"
    var feel = Feel.Swing
    var barInPhrase = 0
    var phraseBars = PHRASE_BARS
    var phraseStart = false
    var tuneStart = false
    var minor = false
    val beats = arrayOfNulls<JazzChord>(BEATS_PER_BAR)
    val nextBeats = arrayOfNulls<JazzChord>(BEATS_PER_BAR)

    val lastBar: Boolean get() = barInPhrase == phraseBars - 1
    val drumBreak: Boolean get() = kind == SectionKind.Trades && (barInPhrase / TRADE_BARS) % 2 == 1
    val nextDownbeat: JazzChord get() = nextBeats[0]!!

    fun chord(beat: Int): JazzChord = beats[beat.coerceIn(0, BEATS_PER_BAR - 1)]!!

    /** The chord sounding at [step] of this bar. */
    fun chordAtStep(step: Int): JazzChord = chord(step / STEPS_PER_BEAT)

    /** The chord at [step] counted from this bar's downbeat into the next bar. */
    fun chordAcross(step: Int): JazzChord {
        if (step < STEPS_PER_BAR) return chordAtStep(step)
        val beat = ((step - STEPS_PER_BAR) / STEPS_PER_BEAT).coerceIn(0, BEATS_PER_BAR - 1)
        return nextBeats[beat]!!
    }

    /** The next chord after the one on [beat] that differs from it, looking into the next bar. */
    fun nextChange(beat: Int): JazzChord {
        val now = chord(beat)
        for (b in beat + 1 until BEATS_PER_BAR) if (chord(b) != now) return chord(b)
        return nextDownbeat
    }

    companion object {
        const val PHRASE_BARS = 8
        const val TRADE_BARS = 4
    }
}

/** One tune: its phrases, feel and key family, with the [mode] that colors its tonic chords. */
private class TunePlan(
    val phrases: List<PhraseSpec>,
    val feel: Feel,
    val minor: Boolean,
    val mode: Mode,
)

/**
 * The trio's long form: tune after tune, each an intro, an AABA head, a piano solo chorus, trading fours with the
 * drums, the head out, a tag and a held fermata. Each tune draws its own strains (never the last tune's A), intro, feel
 * and theme, and the day's mode colors its tonic chords. Each pass through a strain is reharmonized afresh: dominants
 * that resolve down a fifth may take a tritone substitution, four-beat dominants split into a ii-V, and altered
 * dominants come more often under [tension]. The next tune is planned a phrase early, so the bass and comping see its
 * first chord coming.
 */
internal class HolidayForm(seed: Long, private val pinned: Boolean) {
    private val rng = Rng.stream(seed, FORM_STREAM)
    private var tune: TunePlan? = null
    private var queued: TunePlan? = null
    private var phraseIndex = 0
    private var barInPhrase = 0
    private var current: Array<JazzChord> = emptyArray()
    private var next: Array<JazzChord> = emptyArray()
    private var lastA: List<Change>? = null

    val feel: Feel get() = tune?.feel ?: Feel.Swing
    val minor: Boolean get() = tune?.minor ?: false
    var tunes = 0
        private set

    private val phrase: PhraseSpec get() = tune!!.phrases[phraseIndex]

    /** Moves to the next bar and fills [out]; [mode], [activity] and [tension] shape what starts now. */
    fun advance(mode: Mode, activity: Double, tension: Double, out: BarPlan) {
        var tuneStart = false
        if (tune == null) {
            tune = plan(mode, activity)
            tunes++
            tuneStart = true
            current = realize(phrase, tune!!, tension)
            next = realizeNext(mode, activity, tension)
        } else {
            barInPhrase++
            if (barInPhrase >= phrase.bars) {
                barInPhrase = 0
                phraseIndex++
                if (phraseIndex >= tune!!.phrases.size) {
                    tune = queued
                    queued = null
                    phraseIndex = 0
                    tunes++
                    tuneStart = true
                }
                current = next
                next = realizeNext(mode, activity, tension)
            }
        }
        fill(out, tuneStart)
    }

    private fun fill(out: BarPlan, tuneStart: Boolean) {
        out.kind = phrase.kind
        out.part = phrase.part
        out.feel = feel
        out.minor = minor
        out.barInPhrase = barInPhrase
        out.phraseBars = phrase.bars
        out.phraseStart = barInPhrase == 0
        out.tuneStart = tuneStart
        val base = barInPhrase * BEATS_PER_BAR
        for (b in 0 until BEATS_PER_BAR) {
            out.beats[b] = current[base + b]
            val ahead = base + BEATS_PER_BAR + b
            out.nextBeats[b] = if (ahead < current.size) current[ahead] else next[ahead - current.size]
        }
    }

    private fun realizeNext(mode: Mode, activity: Double, tension: Double): Array<JazzChord> {
        val t = tune!!
        val i = phraseIndex + 1
        if (i < t.phrases.size) return realize(t.phrases[i], t, tension)
        val q = queued ?: plan(mode, activity).also { queued = it }
        return realize(q.phrases[0], q, tension)
    }

    private fun plan(mode: Mode, activity: Double): TunePlan {
        val minorKey = HolidayModes.isMinor(mode)
        val balladChance = if (activity < QUIET_ACTIVITY) QUIET_BALLAD_CHANCE else BUSY_BALLAD_CHANCE
        val ballad = rng.nextDouble() < balladChance
        val feel = if (!pinned && ballad) Feel.Ballad else Feel.Swing
        val a = rng.pickExcept(if (minorKey) MINOR_A else MAJOR_A, lastA)
        val b = rng.pick(if (minorKey) MINOR_B else MAJOR_B)
        lastA = a
        val phrases = if (pinned) head(SectionKind.Head, a, b) else buildTune(minorKey, feel, a, b, activity)
        return TunePlan(phrases, feel, minorKey, mode)
    }

    private fun buildTune(
        minorKey: Boolean,
        feel: Feel,
        a: List<Change>,
        b: List<Change>,
        activity: Double,
    ): List<PhraseSpec> {
        val trade = rng.nextDouble() < TRADE_CHANCE || activity >= QUIET_ACTIVITY
        val fromBridge = rng.nextDouble() < FROM_BRIDGE_CHANCE
        val out = ArrayList<PhraseSpec>()
        out += PhraseSpec(SectionKind.Intro, "intro", intro(minorKey, a))
        out += head(SectionKind.Head, a, b)
        if (feel == Feel.Ballad) {
            out += PhraseSpec(SectionKind.Solo, "A1", a)
            out += PhraseSpec(SectionKind.Solo, "A2", a)
        } else {
            out += head(SectionKind.Solo, a, b)
            if (trade) {
                out += PhraseSpec(SectionKind.Trades, "A1", a)
                out += PhraseSpec(SectionKind.Trades, "A2", a)
            }
        }
        if (fromBridge) {
            out += PhraseSpec(SectionKind.HeadOut, "B", b)
            out += PhraseSpec(SectionKind.HeadOut, "A3", a)
        } else {
            out += head(SectionKind.HeadOut, a, b)
        }
        out += PhraseSpec(SectionKind.Tag, "tag", if (minorKey) MINOR_TAG else MAJOR_TAG)
        out += PhraseSpec(SectionKind.Fermata, "fermata", if (minorKey) MINOR_FERMATA else MAJOR_FERMATA)
        return out
    }

    /** Either the strain's own last four bars, as a band often vamps in, or one of the written intros. */
    private fun intro(minorKey: Boolean, a: List<Change>): List<Change> =
        if (rng.nextDouble() < HALF) {
            lastBars(a, INTRO_BARS)
        } else {
            rng.pick(if (minorKey) MINOR_INTROS else MAJOR_INTROS)
        }

    /** One beat per entry: [spec]'s chart for this pass, colored by [tune]'s mode. Intros and endings as written. */
    private fun realize(spec: PhraseSpec, tune: TunePlan, tension: Double): Array<JazzChord> {
        val asWritten = spec.kind == SectionKind.Intro || spec.kind == SectionKind.Tag ||
            spec.kind == SectionKind.Fermata
        // The strain after this one, so a turnaround knows where it resolves; a tune's last strain leads to a tonic.
        val after = tune.phrases.getOrNull(tune.phrases.indexOf(spec) + 1)?.template?.first()?.chord?.root ?: 0
        val changes = if (asWritten) {
            spec.template
        } else {
            reharmonize(spec.template, after, tune.minor, tune.mode, tension)
        }
        val beats = ArrayList<JazzChord>(spec.bars * BEATS_PER_BAR)
        for (c in changes) {
            val chord = colorTonic(c.chord, tune.mode)
            repeat(c.beats) { beats += chord }
        }
        return beats.toTypedArray()
    }

    /**
     * [template] as played this pass: dominants that resolve down a fifth may take a tritone sub or an altered color,
     * and one held a bar may split into its ii. [after] is the root the strain resolves to.
     */
    internal fun reharmonize(
        template: List<Change>,
        after: Int,
        minor: Boolean,
        mode: Mode,
        tension: Double,
    ): List<Change> {
        val out = ArrayList<Change>(template.size + SPLIT_ROOM)
        val plain = mode == Mode.MajorPentatonic || mode == Mode.MinorPentatonic
        val t = tension.coerceIn(0.0, 1.0) * if (plain) HALF else 1.0
        for ((i, c) in template.withIndex()) {
            val q = c.chord.quality
            val nextRoot = template.getOrNull(i + 1)?.chord?.root ?: after
            val resolves = (c.chord.root - nextRoot).mod(OCTAVE) == FIFTH_SEMITONES
            val prev = out.lastOrNull()?.chord
            val iiRoot = (c.chord.root + FIFTH_SEMITONES).mod(OCTAVE)
            when {
                q.dominant -> {
                    val colored = colorDominant(c.chord, t, resolves)
                    dominant(c, colored, splitOk = prev?.root != iiRoot, minor, out)
                }
                (q == Quality.Maj7 || q == Quality.SixNine) && rng.nextDouble() < TONIC_COLOR_CHANCE ->
                    out += Change(JazzChord(c.chord.root, TONIC_COLORS[rng.nextInt(TONIC_COLORS.size)]), c.beats)
                else -> out += c
            }
        }
        return out
    }

    /** A dominant held a bar may split into its ii (half-diminished when dark) unless a ii already leads into it. */
    private fun dominant(c: Change, colored: JazzChord, splitOk: Boolean, minor: Boolean, out: MutableList<Change>) {
        val whole = c.beats >= BEATS_PER_BAR && colored.root == c.chord.root
        val split = splitOk && whole && rng.nextDouble() < SPLIT_CHANCE
        if (!split) {
            out += Change(colored, c.beats)
            return
        }
        val iiRoot = (c.chord.root + FIFTH_SEMITONES).mod(OCTAVE)
        val dark = minor || colored.quality == Quality.Dom7b9 || colored.quality == Quality.Altered
        out += Change(JazzChord(iiRoot, if (dark) Quality.HalfDim else Quality.Min7), c.beats / 2)
        out += Change(colored, c.beats / 2)
    }

    /** A tritone substitution only where the dominant resolves down a fifth, else maybe an altered color. */
    private fun colorDominant(chord: JazzChord, tension: Double, resolves: Boolean): JazzChord {
        val sub = rng.nextDouble() < TRITONE_BASE + TRITONE_TENSION * tension
        val alter = rng.nextDouble() < ALTER_BASE + ALTER_TENSION * tension
        val flat9 = rng.nextDouble() < HALF
        return when {
            chord.quality == Quality.Sus -> chord
            sub && resolves -> JazzChord((chord.root + TRITONE_SEMITONES).mod(OCTAVE), Quality.Dom7s11)
            alter && resolves -> JazzChord(chord.root, if (flat9) Quality.Dom7b9 else Quality.Altered)
            else -> chord
        }
    }

    private companion object {
        const val FORM_STREAM = 31
        const val QUIET_ACTIVITY = 0.3
        const val QUIET_BALLAD_CHANCE = 0.55
        const val BUSY_BALLAD_CHANCE = 0.2
        const val TRADE_CHANCE = 0.5
        const val FROM_BRIDGE_CHANCE = 0.4
        const val SPLIT_CHANCE = 0.3
        const val SPLIT_ROOM = 4
        const val TONIC_COLOR_CHANCE = 0.25
        const val TRITONE_BASE = 0.12
        const val TRITONE_TENSION = 0.25
        const val ALTER_BASE = 0.15
        const val ALTER_TENSION = 0.35
        const val HALF = 0.5
        const val FIFTH_SEMITONES = 7
        const val TRITONE_SEMITONES = 6
        const val OCTAVE = 12
        const val INTRO_BARS = 4

        val TONIC_COLORS = listOf(Quality.Maj7, Quality.SixNine, Quality.Lydian)

        // Eight-bar strains in semitones over the key: root:quality:beats.
        val MAJOR_A = listOf(
            chart("0:maj7:4 9:m7:4 2:m7:4 7:9:4 4:m7:2 9:7b9:2 2:m7:2 7:7b9:2 0:69:2 9:7b9:2 2:m7:2 7:7b9:2"),
            chart("0:maj7:4 10:7s11:4 0:maj7:4 10:7s11:4 6:hd:4 5:m6:4 4:m7:2 3:dim:2 2:m7:2 7:7b9:2"),
            chart("0:maj7:4 0:9:4 5:maj7:4 5:m6:4 4:m7:4 9:13:4 2:m7:4 7:alt:4"),
            chart("0:maj7:4 4:m7:2 3:dim:2 2:m7:4 7:sus:2 7:7b9:2 0:69:4 2:m7:2 1:7s11:2 0:maj7:4 2:m7:2 7:9:2"),
            chart("5:maj7:4 5:m6:2 10:9:2 0:maj7:4 0:69:4 2:m7:4 10:9:4 0:maj7:2 9:7b9:2 2:m7:2 7:7b9:2"),
            chart("0:69:4 9:7b9:4 2:m7:4 7:13:4 4:9:4 9:13:4 2:9:4 7:7b9:4"),
            chart("0:lyd:4 2:m7:4 0:lyd:4 2:m7:4 4:m7:4 3:m7:4 2:m7:4 7:alt:4"),
        )
        val MAJOR_B = listOf(
            chart("7:m7:4 0:9:4 5:maj7:4 5:69:4 5:m7:4 10:9:4 4:m7:2 9:7b9:2 2:m7:2 7:7b9:2"),
            chart("10:m7:2 3:9:2 8:maj7:4 8:69:4 2:hd:4 7:7b9:4 4:m7:4 4:m7:2 9:7b9:2 2:m7:2 7:alt:2"),
            chart("2:m7:4 7:9:4 0:maj7:4 0:69:4 2:9:4 2:9:4 2:m7:4 7:7b9:4"),
        )
        val MINOR_A = listOf(
            chart("0:m6:4 2:hd:2 7:7b9:2 0:m6:4 0:m7:2 5:9:2 8:maj7:4 7:alt:4 0:m6:2 8:7s11:2 2:hd:2 7:7b9:2"),
            chart("0:m7:4 10:9:4 8:maj7:4 7:7b9:4 0:m7:4 5:m7:2 10:9:2 3:maj7:4 2:hd:2 7:alt:2"),
            chart("0:m7:4 5:9:4 0:m7:4 5:9:4 8:maj7:4 7:7b9:4 0:m6:2 8:7s11:2 2:hd:2 7:7b9:2"),
        )
        val MINOR_B = listOf(
            chart("5:m7:2 10:9:2 3:maj7:4 3:69:4 8:maj7:4 2:hd:4 7:7b9:4 0:m6:4 7:alt:4"),
            chart("8:maj7:4 8:69:4 1:7s11:4 1:7s11:4 0:m6:4 9:hd:4 2:hd:4 7:7b9:4"),
        )
        val MAJOR_INTROS = listOf(
            chart("0:69:4 9:7b9:4 2:m7:4 7:sus:2 7:7b9:2"),
            chart("4:m7:2 3:dim:2 2:m7:2 1:7s11:2 4:m7:2 3:dim:2 2:m7:2 7:7b9:2"),
            chart("5:maj7:4 5:m6:4 0:69:4 2:m7:2 7:7b9:2"),
        )
        val MINOR_INTROS = listOf(
            chart("0:m6:4 8:7s11:4 0:m6:4 7:7b9:4"),
            chart("8:maj7:4 7:alt:4 8:maj7:4 7:7b9:4"),
        )
        val MAJOR_TAG = chart(
            "4:m7:2 9:7b9:2 2:m7:2 7:7b9:2 4:m7:2 9:7b9:2 2:m7:2 7:7b9:2 4:m7:2 9:7b9:2 2:m7:2 7:7b9:2 0:69:8",
        )
        val MINOR_TAG = chart(
            "3:maj7:2 8:7s11:2 2:hd:2 7:7b9:2 3:maj7:2 8:7s11:2 2:hd:2 7:7b9:2 3:maj7:2 8:7s11:2 2:hd:2 7:alt:2 0:m6:8",
        )
        val MAJOR_FERMATA = chart("0:69:8")
        val MINOR_FERMATA = chart("0:m6:8")
    }
}

/** The last [bars] bars of [template], cutting a change that straddles the boundary. */
private fun lastBars(template: List<Change>, bars: Int): List<Change> {
    var skip = template.sumOf { it.beats } - bars * BEATS_PER_BAR
    val out = ArrayList<Change>()
    for (c in template) {
        when {
            skip >= c.beats -> skip -= c.beats
            skip > 0 -> {
                out += Change(c.chord, c.beats - skip)
                skip = 0
            }
            else -> out += c
        }
    }
    return out
}

private fun head(kind: SectionKind, a: List<Change>, b: List<Change>) = listOf(
    PhraseSpec(kind, "A1", a),
    PhraseSpec(kind, "A2", a),
    PhraseSpec(kind, "B", b),
    PhraseSpec(kind, "A3", a),
)

private fun Rng.pick(bank: List<List<Change>>): List<Change> = bank[nextInt(bank.size)]

private fun Rng.pickExcept(bank: List<List<Change>>, last: List<Change>?): List<Change> {
    val choices = bank.filter { it !== last }
    return choices[nextInt(choices.size)]
}

/** The day's mode on the tonic: Lydian lifts the fourth, Mixolydian lowers the seventh, Dorian keeps the sixth. */
private fun colorTonic(chord: JazzChord, mode: Mode): JazzChord {
    if (chord.root != 0) return chord
    val q = chord.quality
    val colored = when {
        mode == Mode.Lydian && (q == Quality.Maj7 || q == Quality.SixNine) -> Quality.Lydian
        mode == Mode.Mixolydian && q == Quality.Maj7 -> Quality.Dom13
        mode == Mode.Dorian && q == Quality.Min7 -> Quality.Min6
        mode == Mode.Aeolian && q == Quality.Min6 -> Quality.Min7
        else -> q
    }
    return if (colored == q) chord else JazzChord(0, colored)
}
