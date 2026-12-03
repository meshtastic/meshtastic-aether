package org.meshtastic.aether.holiday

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

/** Where the band is: the phrase, the bar within it and the chord on each beat of this bar and the next downbeat. */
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
    var nextDownbeat: JazzChord = JazzChord(0, Quality.SixNine)

    val lastBar: Boolean get() = barInPhrase == phraseBars - 1
    val drumBreak: Boolean get() = kind == SectionKind.Trades && (barInPhrase / TRADE_BARS) % 2 == 1

    fun chord(beat: Int): JazzChord = beats[beat.coerceIn(0, BEATS_PER_BAR - 1)]!!

    /** The chord sounding at [step] of the bar, or the next bar's when [step] anticipates the downbeat. */
    fun chordAtStep(step: Int): JazzChord = chord(step / STEPS_PER_BEAT)

    companion object {
        const val PHRASE_BARS = 8
        const val TRADE_BARS = 4
    }
}

/**
 * The trio's long form: tune after tune, each an intro, an AABA head, a piano solo chorus, trading fours with the
 * drums, the head out, a tag and a held fermata. Each tune draws its own strains, feel and theme; each pass through a
 * strain is reharmonized afresh (tritone substitutions, ii-V splits, altered dominants) with more color under
 * [tension]. Its own random stream keeps the mesh's traffic out of the tune.
 */
internal class HolidayForm(seed: Long, private val pinned: Boolean) {
    private val rng = Rng.stream(seed, FORM_STREAM)
    private var phrases: List<PhraseSpec> = emptyList()
    private var phraseIndex = 0
    private var barInPhrase = 0
    private var current: Array<JazzChord> = emptyArray()
    private var next: Array<JazzChord> = emptyArray()
    private var started = false

    var feel = Feel.Swing
        private set
    var minor = false
        private set
    var tunes = 0
        private set

    val phrase: PhraseSpec get() = phrases[phraseIndex]

    /** Moves to the next bar and fills [out]; [minorKey], [activity] and [tension] shape what starts now. */
    fun advance(minorKey: Boolean, activity: Double, tension: Double, out: BarPlan) {
        var tuneStart = false
        if (!started) {
            started = true
            startTune(minorKey, activity, tension)
            tuneStart = true
        } else {
            barInPhrase++
            if (barInPhrase >= phrase.bars) {
                barInPhrase = 0
                phraseIndex++
                if (phraseIndex >= phrases.size) {
                    startTune(minorKey, activity, tension)
                    tuneStart = true
                } else {
                    current = next
                    next = realize(phrases.getOrNull(phraseIndex + 1) ?: phrases[phraseIndex], tension)
                }
            }
        }
        out.kind = phrase.kind
        out.part = phrase.part
        out.feel = feel
        out.minor = minor
        out.barInPhrase = barInPhrase
        out.phraseBars = phrase.bars
        out.phraseStart = barInPhrase == 0
        out.tuneStart = tuneStart
        val base = barInPhrase * BEATS_PER_BAR
        for (b in 0 until BEATS_PER_BAR) out.beats[b] = current[base + b]
        out.nextDownbeat = if (base + BEATS_PER_BAR < current.size) current[base + BEATS_PER_BAR] else next[0]
    }

    private fun startTune(minorKey: Boolean, activity: Double, tension: Double) {
        tunes++
        minor = minorKey
        val balladChance = if (activity < QUIET_ACTIVITY) QUIET_BALLAD_CHANCE else BUSY_BALLAD_CHANCE
        feel = if (!pinned && rng.nextDouble() < balladChance) Feel.Ballad else Feel.Swing
        phrases = if (pinned) pinnedTune() else buildTune(activity)
        phraseIndex = 0
        barInPhrase = 0
        current = realize(phrases[0], tension)
        next = realize(phrases.getOrNull(1) ?: phrases[0], tension)
    }

    private fun pinnedTune(): List<PhraseSpec> {
        val a = pick(if (minor) MINOR_A else MAJOR_A)
        val b = pick(if (minor) MINOR_B else MAJOR_B)
        return head(SectionKind.Head, a, b)
    }

    private fun buildTune(activity: Double): List<PhraseSpec> {
        val a = pick(if (minor) MINOR_A else MAJOR_A)
        val b = pick(if (minor) MINOR_B else MAJOR_B)
        val out = ArrayList<PhraseSpec>()
        out += PhraseSpec(SectionKind.Intro, "intro", if (minor) MINOR_INTRO else MAJOR_INTRO)
        out += head(SectionKind.Head, a, b)
        if (feel == Feel.Ballad) {
            out += PhraseSpec(SectionKind.Solo, "A1", a)
            out += PhraseSpec(SectionKind.Solo, "A2", a)
        } else {
            out += head(SectionKind.Solo, a, b)
            if (activity >= QUIET_ACTIVITY || rng.nextDouble() < TRADE_CHANCE) {
                out += PhraseSpec(SectionKind.Trades, "A1", a)
                out += PhraseSpec(SectionKind.Trades, "A2", a)
            }
        }
        if (rng.nextDouble() < FROM_BRIDGE_CHANCE) {
            out += PhraseSpec(SectionKind.HeadOut, "B", b)
            out += PhraseSpec(SectionKind.HeadOut, "A3", a)
        } else {
            out += head(SectionKind.HeadOut, a, b)
        }
        out += PhraseSpec(SectionKind.Tag, "tag", if (minor) MINOR_TAG else MAJOR_TAG)
        out += PhraseSpec(SectionKind.Fermata, "fermata", if (minor) MINOR_FERMATA else MAJOR_FERMATA)
        return out
    }

    private fun head(kind: SectionKind, a: List<Change>, b: List<Change>) = listOf(
        PhraseSpec(kind, "A1", a),
        PhraseSpec(kind, "A2", a),
        PhraseSpec(kind, "B", b),
        PhraseSpec(kind, "A3", a),
    )

    private fun pick(bank: List<List<Change>>): List<Change> = bank[rng.nextInt(bank.size)]

    /** One beat per entry: [spec]'s chart reharmonized for this pass. Intros, tags and fermatas play as written. */
    private fun realize(spec: PhraseSpec, tension: Double): Array<JazzChord> {
        val changes = if (spec.kind == SectionKind.Intro || spec.kind == SectionKind.Fermata) {
            spec.template
        } else {
            reharmonize(spec.template, tension)
        }
        val beats = ArrayList<JazzChord>(spec.bars * BEATS_PER_BAR)
        for (c in changes) repeat(c.beats) { beats += c.chord }
        return beats.toTypedArray()
    }

    private fun reharmonize(template: List<Change>, tension: Double): List<Change> {
        val out = ArrayList<Change>(template.size + SPLIT_ROOM)
        val t = tension.coerceIn(0.0, 1.0)
        for (c in template) {
            val q = c.chord.quality
            when {
                q.dominant && c.beats >= BEATS_PER_BAR && rng.nextDouble() < SPLIT_CHANCE -> {
                    val half = c.beats / 2
                    out += Change(JazzChord((c.chord.root + FIFTH_SEMITONES).mod(OCTAVE), Quality.Min7), half)
                    out += Change(colorDominant(c.chord, t), half)
                }
                q.dominant -> out += Change(colorDominant(c.chord, t), c.beats)
                (q == Quality.Maj7 || q == Quality.SixNine) && rng.nextDouble() < TONIC_COLOR_CHANCE ->
                    out += Change(JazzChord(c.chord.root, TONIC_COLORS[rng.nextInt(TONIC_COLORS.size)]), c.beats)
                else -> out += c
            }
        }
        return out
    }

    private fun colorDominant(chord: JazzChord, tension: Double): JazzChord = when {
        chord.quality == Quality.Sus -> chord
        rng.nextDouble() < TRITONE_BASE + TRITONE_TENSION * tension ->
            JazzChord((chord.root + TRITONE_SEMITONES).mod(OCTAVE), Quality.Dom7s11)
        rng.nextDouble() < ALTER_BASE + ALTER_TENSION * tension ->
            JazzChord(chord.root, if (rng.nextDouble() < HALF) Quality.Dom7b9 else Quality.Altered)
        else -> chord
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

        val TONIC_COLORS = listOf(Quality.Maj7, Quality.SixNine, Quality.Lydian)

        // Eight-bar strains in semitones over the key: root:quality:beats.
        val MAJOR_A = listOf(
            chart("0:maj7:4 9:m7:4 2:m7:4 7:9:4 4:m7:4 9:7b9:4 2:m7:2 7:7b9:2 0:69:2 9:7b9:2"),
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
        val MAJOR_INTRO = chart("0:69:4 9:7b9:4 2:m7:4 7:sus:2 7:7b9:2")
        val MINOR_INTRO = chart("0:m6:4 8:7s11:4 0:m6:4 7:7b9:4")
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
