package org.meshtastic.aether.holiday

import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import kotlin.math.roundToInt

internal const val STEPS_PER_BEAT = 3
internal const val BEATS_PER_BAR = 4
internal const val STEPS_PER_BAR = STEPS_PER_BEAT * BEATS_PER_BAR
internal const val MIN_BPM = 84.0
internal const val MAX_BPM = 104.0
internal const val NEUTRAL_BPM = 94.0

private const val SECONDS_PER_MINUTE = 60.0
private const val BALLAD_TOP_BPM = 92.0
private const val SWING_BOTTOM_BPM = 92.0

private const val BASS_VEL = 0.5f
private const val BASS_GHOST_VEL = 0.22f
private const val BASS_PAN = -0.08f
private const val BASS_SEND = 0.18f
private const val BASS_BRIGHT = 0.45f

private const val COMP_VEL_STRONG = 0.3f
private const val COMP_VEL_SOFT = 0.22f
private const val COMP_ROLL_SECONDS = 0.018
private const val COMP_SEND = 0.36f
private const val COMP_BRIGHT_BASE = 0.38f
private const val COMP_BRIGHT_DAY = 0.22f

private const val MELODY_VEL_ACCENT = 0.4f
private const val MELODY_VEL_SOFT = 0.3f
private const val MELODY_DYAD_SCALE = 0.68f
private const val MELODY_PAN = 0.18f
private const val MELODY_SEND = 0.42f
private const val MELODY_BRIGHT_BASE = 0.48f
private const val MELODY_BRIGHT_DAY = 0.24f
private const val MELODY_LEGATO = 1.2

private const val RIDE_PAN = 0.22f
private const val RIDE_SEND = 0.26f
private const val SNARE_PAN = -0.16f
private const val SNARE_SEND = 0.3f
private const val KICK_SEND = 0.14f
private const val SLEIGH_PAN = 0.28f
private const val SLEIGH_SEND = 0.42f
private const val SLEIGH_HZ = 3600.0
private const val RIDE_HZ = 5200.0
private const val SNARE_HZ = 1850.0
private const val KICK_HZ = 52.0

private const val TEX_BRIGHT_BASE = 0.36
private const val TEX_BRIGHT_DAY = 0.24
private const val TEX_SIZE_BASE = 0.36
private const val TEX_SIZE_NIGHT = 0.28
private const val TEX_WET_BASE = 0.32
private const val TEX_WET_TENSION = 0.1
private const val TEX_DETUNE_BASE = 0.15f
private const val TEX_NOISE_BASE = 0.12f
private const val TEX_NOISE_NIGHT = 0.1f

internal data class JazzStep(
    val at: Long,
    val step: Int,
    val bar: Int,
    val stepFrames: Double,
    val day: DayState,
)

/**
 * The holiday jazz trio, after Vince Guaraldi: a long form of tunes ([HolidayForm]) played by a pianist's two hands
 * ([HolidayMelody], [HolidayComp]), an upright bass ([HolidayBass]) and a drummer on brushes ([HolidayDrums]), each
 * on its own random stream. Every bar is planned on its downbeat and played out step by step on the swung triplet grid.
 */
internal class HolidayScore(private val sampleRate: Int, seed: Long, pinned: Boolean) {
    private val form = HolidayForm(seed, pinned)
    private val melody = HolidayMelody(seed)
    private val comp = HolidayComp(seed)
    private val bass = HolidayBass(seed)
    private val drums = HolidayDrums(seed)
    private val plan = BarPlan()
    private val melNotes = ArrayList<MelNote>()
    private val compHits = ArrayList<CompHit>()
    private val bassNotes = ArrayList<BassNote>()
    private val drumHits = ArrayList<DrumHit>()
    private var quoteRole = -1
    private var quoteCell: IntArray? = null

    var keyPc = 0
        private set
    var keyHz = 0.0
        private set
    var mode: Mode = Mode.Ionian
        private set

    /** The chord sounding at the step last played. */
    var chord: JazzChord = JazzChord(0, Quality.SixNine)
        private set

    /** Section and strain, for the status line: "head · A2". */
    val section: String
        get() = if (plan.part == plan.kind.label) plan.kind.label else "${plan.kind.label} · ${plan.part}"

    val bars: BarPlan get() = plan

    fun targetBpm(day: DayState, snapshot: MoodSnapshot): Double {
        val dayPart = day.density.coerceIn(0.0, 1.0)
        val actPart = snapshot.activity.coerceIn(0.0, 1.0)
        val mix = (dayPart * BPM_DAY_WEIGHT + actPart * BPM_ACTIVITY_WEIGHT).coerceIn(0.0, 1.0)
        return if (form.feel == Feel.Ballad) {
            MIN_BPM + (BALLAD_TOP_BPM - MIN_BPM) * mix
        } else {
            SWING_BOTTOM_BPM + (MAX_BPM - SWING_BOTTOM_BPM) * mix
        }
    }

    fun stepFramesFor(bpm: Double): Double = sampleRate * SECONDS_PER_MINUTE / (bpm * STEPS_PER_BEAT)

    /** Plans the bar starting at [at]: form, both hands, bass and drums, plus the studio texture. */
    fun beginBar(at: Long, day: DayState, snapshot: MoodSnapshot, controls: MutableList<ControlEvent>) {
        val params = snapshot.params
        mode = HolidayModes.jazzMode(day.mode, params.modeLean, params.scalePentatonicBias)
        val activity = snapshot.activity.coerceIn(0.0, 1.0)
        form.advance(mode, activity, snapshot.tension, plan)
        // A new day's key waits for a phrase to start rather than landing mid-strain.
        if (plan.phraseStart || keyHz <= 0.0) {
            keyPc = day.rootSemitones.roundToInt().mod(Theory.SEMITONES_PER_OCTAVE)
            keyHz = Pitch.hz(keyPc)
        }
        if (plan.tuneStart) melody.newTune()
        melody.bar(plan, keyPc, activity, melNotes)
        val cell = quoteCell
        val open = !plan.drumBreak && plan.kind != SectionKind.Fermata
        if (cell != null && open && melody.insertCell(plan, keyPc, quoteRole, cell, melNotes)) {
            quoteCell = null
        }
        comp.bar(plan, keyPc, melodyRests = melNotes.size <= 2, compHits)
        bass.bar(plan, keyPc, bassNotes)
        drums.bar(plan, activity, drumHits)
        controls += ControlEvent.SetTexture(at, buildTexture(keyHz, day, snapshot))
    }

    /** Asks the pianist to quote a mesh node's [cell] from chord tone [role] in the next bar with room for it. */
    fun requestQuote(role: Int, cell: IntArray) {
        quoteRole = role
        quoteCell = cell
    }

    /** True when the right hand is silent from [step] for [span] steps of this bar. */
    fun melodyRests(step: Int, span: Int): Boolean =
        step >= melody.heldInto && melNotes.none { it.step < step + span && it.step + it.steps > step }

    /** A node's pitch: chord tone [role] of the chord now sounding, in register [band] (0 or 1 octaves above C4). */
    fun nodePitch(role: Int, band: Int): Int {
        val low = (1 + band) * Theory.SEMITONES_PER_OCTAVE
        return Pitch.fold(chord.pc(keyPc, role), low, low + Theory.SEMITONES_PER_OCTAVE - 1)
    }

    /** Emits drums, bass, comping and melody due at triplet [s]. */
    fun emitStep(s: JazzStep, notes: MutableList<NoteEvent>) {
        chord = plan.chordAtStep(s.step)
        for (h in drumHits) if (h.step == s.step) notes += drum(s, h)
        for (b in bassNotes) {
            if (b.step != s.step) continue
            val vel = if (b.ghost) BASS_GHOST_VEL else BASS_VEL
            val gate = frames(s, b.steps)
            notes += NoteEvent(s.at, Voice.Sub, Pitch.hz(b.pitch), vel, BASS_PAN, BASS_SEND, gate, BASS_BRIGHT)
        }
        for (h in compHits) if (h.step == s.step) emitComp(s, h, notes)
        for (m in melNotes) if (m.step == s.step) emitMelody(s, m, notes)
    }

    private fun emitComp(s: JazzStep, h: CompHit, notes: MutableList<NoteEvent>) {
        val vel = if (h.strong) COMP_VEL_STRONG else COMP_VEL_SOFT
        val bright = (COMP_BRIGHT_BASE + COMP_BRIGHT_DAY * s.day.brightness.toFloat()).coerceIn(0f, 1f)
        val roll = if (h.strong) (COMP_ROLL_SECONDS * sampleRate).toLong() else 0L
        for (i in h.pitches.indices) {
            notes += NoteEvent(
                atFrame = s.at + i * roll,
                voice = Voice.Pad,
                pitchHz = Pitch.hz(h.pitches[i]),
                velocity = vel,
                pan = COMP_PANS[i % COMP_PANS.size],
                reverbSend = COMP_SEND,
                durationFrames = frames(s, h.steps),
                brightness = bright,
            )
        }
    }

    private fun emitMelody(s: JazzStep, m: MelNote, notes: MutableList<NoteEvent>) {
        val vel = if (m.accent) MELODY_VEL_ACCENT else MELODY_VEL_SOFT
        val bright = (MELODY_BRIGHT_BASE + MELODY_BRIGHT_DAY * s.day.brightness.toFloat()).coerceIn(0f, 1f)
        val gate = frames(s, m.steps * MELODY_LEGATO)
        notes += NoteEvent(s.at, Voice.Mallet, Pitch.hz(m.pitch), vel, MELODY_PAN, MELODY_SEND, gate, bright)
        if (m.dyad != MelNote.NO_DYAD) {
            val dv = vel * MELODY_DYAD_SCALE
            notes += NoteEvent(s.at, Voice.Mallet, Pitch.hz(m.dyad), dv, MELODY_PAN, MELODY_SEND, gate, bright)
        }
    }

    private companion object {
        const val BPM_DAY_WEIGHT = 0.65
        const val BPM_ACTIVITY_WEIGHT = 0.35

        val COMP_PANS = floatArrayOf(-0.32f, -0.14f, 0.02f, 0.14f)
    }
}

private fun drum(s: JazzStep, h: DrumHit): NoteEvent {
    val (hz, pan, send) = when (h.voice) {
        Voice.Snare -> Triple(SNARE_HZ, SNARE_PAN, SNARE_SEND)
        Voice.Kick -> Triple(KICK_HZ, 0f, KICK_SEND)
        Voice.Shimmer -> Triple(SLEIGH_HZ, SLEIGH_PAN, SLEIGH_SEND)
        else -> Triple(RIDE_HZ, RIDE_PAN, RIDE_SEND)
    }
    return NoteEvent(s.at, h.voice, hz, h.velocity, pan, send, frames(s, h.steps), h.bright)
}

private fun frames(s: JazzStep, steps: Double): Long = (s.stepFrames * steps).toLong().coerceAtLeast(1L)

private fun buildTexture(keyHz: Double, day: DayState, snapshot: MoodSnapshot): Texture {
    val night = (1.0 - day.brightness).coerceIn(0.0, 1.0)
    val tension = snapshot.tension.coerceIn(0.0, 1.0)
    return Texture(
        rootHz = keyHz,
        brightness = (TEX_BRIGHT_BASE + TEX_BRIGHT_DAY * day.brightness).toFloat().coerceIn(0f, 1f),
        reverbSize = (TEX_SIZE_BASE + TEX_SIZE_NIGHT * night).toFloat().coerceIn(0f, 1f),
        reverbWet = (TEX_WET_BASE + TEX_WET_TENSION * tension).toFloat().coerceIn(0f, 1f),
        detune = TEX_DETUNE_BASE,
        shimmer = 0f,
        noise = (TEX_NOISE_BASE + TEX_NOISE_NIGHT * night.toFloat()).coerceIn(0f, 1f),
        layerLevels = emptyMap(),
    )
}
