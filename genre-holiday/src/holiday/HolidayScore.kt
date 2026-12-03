package org.meshtastic.aether.holiday

import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import kotlin.math.pow

internal const val STEPS_PER_BEAT = 3
internal const val BEATS_PER_BAR = 4
internal const val STEPS_PER_BAR = STEPS_PER_BEAT * BEATS_PER_BAR
internal const val MIN_BPM = 84.0
internal const val MAX_BPM = 104.0
internal const val NEUTRAL_BPM = 94.0

private const val SECONDS_PER_MINUTE = 60.0
private const val BARS_PER_CHORD = 2
private const val PHRASE_BARS = 4
private const val BASS_HALF_OCTAVE = 0.5
private const val APPROACH_CHANCE = 0.75
private const val PICKUP_CHANCE = 0.35
private const val REST_BAR_CHANCE = 0.18
private const val DYAD_CHANCE = 0.45
private const val HALF_STEP_SEMITONES = 1
private const val WHOLE_STEP_SEMITONES = 2
private const val FIFTH_ROLE = 2
private const val THIRD_ROLE = 1
private const val SEVENTH_ROLE = 3

private const val RIDE_BEAT_VEL = 0.22f
private const val RIDE_SKIP_VEL = 0.15f
private const val RIDE_PAN = 0.22f
private const val RIDE_SEND = 0.26f
private const val RIDE_BRIGHT = 0.5f
private const val SNARE_BEAT_VEL = 0.2f
private const val SNARE_GHOST_VEL = 0.11f
private const val SNARE_PAN = -0.16f
private const val SNARE_SEND = 0.3f
private const val SNARE_BRIGHT = 0.48f
private const val KICK_BEAT_VEL = 0.26f
private const val KICK_PICKUP_VEL = 0.15f
private const val KICK_SEND = 0.14f
private const val KICK_BRIGHT = 0.3f
private const val SLEIGH_VEL = 0.18f
private const val SLEIGH_PAN = 0.28f
private const val SLEIGH_SEND = 0.42f
private const val SLEIGH_HZ = 3600.0
private const val RIDE_HZ = 5200.0
private const val SNARE_HZ = 1850.0
private const val KICK_HZ = 52.0

private const val BASS_VEL = 0.5f
private const val BASS_PICKUP_VEL = 0.24f
private const val BASS_PAN = -0.08f
private const val BASS_SEND = 0.18f
private const val BASS_BRIGHT = 0.45f
private const val BASS_GATE_STEPS = 2.6

private const val COMP_VEL_STRONG = 0.3f
private const val COMP_VEL_SOFT = 0.22f
private const val COMP_ROLL_SECONDS = 0.018
private const val COMP_SEND = 0.36f
private const val COMP_BRIGHT_BASE = 0.38f
private const val COMP_BRIGHT_DAY = 0.22f
private const val COMP_GATE_LONG = 4.5
private const val COMP_GATE_SHORT = 2.6

private const val MELODY_VEL_ACCENT = 0.4f
private const val MELODY_VEL_SOFT = 0.3f
private const val MELODY_DYAD_SCALE = 0.68f
private const val MELODY_PAN = 0.18f
private const val MELODY_SEND = 0.42f
private const val MELODY_BRIGHT_BASE = 0.48f
private const val MELODY_BRIGHT_DAY = 0.24f
private const val MELODY_GATE_STEPS = 3.2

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

private fun emitJazzDrums(s: JazzStep, notes: MutableList<NoteEvent>) {
    val gate = (s.stepFrames * 2.0).toLong().coerceAtLeast(1L)
    val isBeat = s.step % STEPS_PER_BEAT == 0
    val isSkip = s.step == SKIP_BEAT2 || s.step == SKIP_BEAT4
    if (isBeat) {
        notes += NoteEvent(s.at, Voice.HiHatOpen, RIDE_HZ, RIDE_BEAT_VEL, RIDE_PAN, RIDE_SEND, gate, RIDE_BRIGHT)
    } else if (isSkip) {
        notes += NoteEvent(s.at, Voice.HiHatClosed, RIDE_HZ, RIDE_SKIP_VEL, RIDE_PAN, RIDE_SEND, gate, RIDE_BRIGHT)
    }
    if (s.step == BEAT2_STEP || s.step == BEAT4_STEP) {
        notes += NoteEvent(s.at, Voice.Snare, SNARE_HZ, SNARE_BEAT_VEL, SNARE_PAN, SNARE_SEND, gate, SNARE_BRIGHT)
    } else if (isSkip && s.bar % 2 == 1) {
        notes += NoteEvent(s.at, Voice.Snare, SNARE_HZ, SNARE_GHOST_VEL, SNARE_PAN, SNARE_SEND, gate, SNARE_BRIGHT)
    }
    if (s.step == 0) {
        notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, KICK_BEAT_VEL, 0f, KICK_SEND, gate, KICK_BRIGHT)
        if (s.bar % PHRASE_BARS == 0) {
            notes += NoteEvent(s.at, Voice.Shimmer, SLEIGH_HZ, SLEIGH_VEL, SLEIGH_PAN, SLEIGH_SEND, gate, RIDE_BRIGHT)
        }
    } else if (s.step == SKIP_BEAT4 && s.bar % 2 == 1) {
        notes += NoteEvent(s.at, Voice.Kick, KICK_HZ, KICK_PICKUP_VEL, 0f, KICK_SEND, gate, KICK_BRIGHT)
    }
}

private const val BEAT2_STEP = 3
private const val SKIP_BEAT2 = 5
private const val BEAT4_STEP = 9
private const val SKIP_BEAT4 = 11

/**
 * Generates one swung triplet step of the holiday jazz trio, after Vince Guaraldi: brushed ride and snare, feathered
 * jazz kick, walking upright bass, syncopated jazz piano comping and singing right-hand melody phrases.
 */
internal class HolidayScore(
    private val sampleRate: Int,
    private val harmony: HolidayHarmony,
    private val rng: Rng,
) {
    var keySemitones = 0.0
        private set
    var keyHz = 0.0
        private set
    var mode: Mode = Mode.Ionian
        private set
    var chord: Chord = harmony.current
        private set

    private var activeMotif: IntArray = MELODY_MOTIFS[0]
    private var activeRhythm: IntArray = MELODY_RHYTHMS[0]
    private var restingBar = false
    private var chordBars = 0
    private var nextRootSemi = 0

    fun targetBpm(day: DayState, snapshot: MoodSnapshot): Double {
        val dayPart = day.density.coerceIn(0.0, 1.0)
        val actPart = snapshot.activity.coerceIn(0.0, 1.0)
        val mix = (dayPart * BPM_DAY_WEIGHT + actPart * BPM_ACTIVITY_WEIGHT).coerceIn(0.0, 1.0)
        return MIN_BPM + (MAX_BPM - MIN_BPM) * mix
    }

    fun stepFramesFor(bpm: Double): Double = sampleRate * SECONDS_PER_MINUTE / (bpm * STEPS_PER_BEAT)

    /** Advances chord and phrase state on the downbeat of [bar] and emits a refreshed studio texture. */
    fun beginBar(
        at: Long,
        bar: Int,
        day: DayState,
        snapshot: MoodSnapshot,
        controls: MutableList<ControlEvent>,
    ) {
        val params = snapshot.params
        val keyChanged = day.rootSemitones != keySemitones || keyHz <= 0.0
        val newMode = harmony.jazzMode(day.mode, params.modeLean, params.scalePentatonicBias)
        if (keyChanged || chordBars == 0 || chordBars >= BARS_PER_CHORD) {
            keySemitones = day.rootSemitones
            keyHz = day.rootHz
            mode = newMode
            chord = harmony.next(mode)
            nextRootSemi = harmony.nextRootSemitone(mode)
            chordBars = 0
            restingBar = bar > 0 && rng.nextDouble() < REST_BAR_CHANCE
            activeMotif = MELODY_MOTIFS[rng.nextInt(MELODY_MOTIFS.size)]
            activeRhythm = MELODY_RHYTHMS[rng.nextInt(MELODY_RHYTHMS.size)]
        }
        chordBars++
        controls += ControlEvent.SetTexture(at, buildTexture(day, snapshot))
    }

    /** Emits drums, walking bass, left-hand comping and right-hand melody for triplet [s]. */
    fun emitStep(s: JazzStep, notes: MutableList<NoteEvent>) {
        emitJazzDrums(s, notes)
        emitBass(s, notes)
        emitComping(s, notes)
        if (!restingBar) emitMelody(s, notes)
    }

    private fun emitBass(s: JazzStep, notes: MutableList<NoteEvent>) {
        val gate = (s.stepFrames * BASS_GATE_STEPS).toLong().coerceAtLeast(1L)
        if (s.step % STEPS_PER_BEAT != 0) {
            if (s.step == SKIP_BEAT4 && rng.nextDouble() < PICKUP_CHANCE) {
                notes += NoteEvent(
                    s.at, Voice.Sub, approachHz(s.bar), BASS_PICKUP_VEL, BASS_PAN, BASS_SEND, gate / 2, BASS_BRIGHT,
                )
            }
            return
        }
        val hz = when (s.step) {
            0 -> bassRoleHz(0)
            BEAT2_STEP -> bassRoleHz(if (s.bar % 2 == 0) THIRD_ROLE else FIFTH_ROLE)
            BEAT3 -> bassRoleHz(if (s.bar % 2 == 0) FIFTH_ROLE else SEVENTH_ROLE)
            else -> approachHz(s.bar)
        }
        notes += NoteEvent(s.at, Voice.Sub, hz, BASS_VEL, BASS_PAN, BASS_SEND, gate, BASS_BRIGHT)
    }

    private fun bassRoleHz(role: Int): Double =
        keyHz * chord.ratio(chord.roleSemitone(role)) * BASS_HALF_OCTAVE

    private fun approachHz(bar: Int): Double {
        val lastBarOfChord = chordBars >= BARS_PER_CHORD
        val targetSemi = if (lastBarOfChord) nextRootSemi else chord.rootSemitone
        val offset = if (rng.nextDouble() < APPROACH_CHANCE) {
            if (bar % 2 == 0) -HALF_STEP_SEMITONES else WHOLE_STEP_SEMITONES
        } else {
            -WHOLE_STEP_SEMITONES
        }
        return keyHz * 2.0.pow((targetSemi + offset) / Theory.SEMITONES_PER_OCTAVE.toDouble()) * BASS_HALF_OCTAVE
    }

    private fun emitComping(s: JazzStep, notes: MutableList<NoteEvent>) {
        val secondBar = s.bar % 2 == 1
        val hit = if (secondBar) s.step == BEAT2_STEP || s.step == SKIP3 else s.step == 0 || s.step == SKIP_BEAT2
        if (!hit) return
        val strong = s.step == 0 || s.step == BEAT2_STEP
        val vel = if (strong) COMP_VEL_STRONG else COMP_VEL_SOFT
        val gate = (s.stepFrames * (if (strong) COMP_GATE_LONG else COMP_GATE_SHORT)).toLong().coerceAtLeast(1L)
        val bright = (COMP_BRIGHT_BASE + COMP_BRIGHT_DAY * s.day.brightness.toFloat()).coerceIn(0f, 1f)
        val rollFrames = (COMP_ROLL_SECONDS * sampleRate).toLong()
        val tones = harmony.pianoVoicingSemitones()
        for (i in tones.indices) {
            val hz = keyHz * chord.ratio(tones[i])
            notes += NoteEvent(
                atFrame = s.at + i * rollFrames,
                voice = Voice.Pad,
                pitchHz = hz,
                velocity = vel,
                pan = COMP_PANS[i % COMP_PANS.size],
                reverbSend = COMP_SEND,
                durationFrames = gate,
                brightness = bright,
            )
        }
    }

    private fun emitMelody(s: JazzStep, notes: MutableList<NoteEvent>) {
        val slot = activeRhythm.indexOf(s.step)
        if (slot < 0) return
        val role = activeMotif[slot % activeMotif.size]
        val hz = Ornaments.pitchHz(role, 1, chord, keyHz)
        val accent = slot == 0 || s.step == 0 || s.step == BEAT3
        val vel = if (accent) MELODY_VEL_ACCENT else MELODY_VEL_SOFT
        val gate = (s.stepFrames * MELODY_GATE_STEPS).toLong().coerceAtLeast(1L)
        val bright = (MELODY_BRIGHT_BASE + MELODY_BRIGHT_DAY * s.day.brightness.toFloat()).coerceIn(0f, 1f)
        notes += NoteEvent(s.at, Voice.Mallet, hz, vel, MELODY_PAN, MELODY_SEND, gate, bright)

        // Vince Guaraldi signature: warm right-hand parallel third/sixth piano dyad on singing accents.
        if (accent && rng.nextDouble() < DYAD_CHANCE) {
            val lowerRole = (role + FIFTH_ROLE) % Chord.ROLES
            val oct = if (lowerRole > role) BASS_HALF_OCTAVE else 1.0
            val lowerHz = Ornaments.pitchHz(lowerRole, 1, chord, keyHz) * oct
            val dyadVel = vel * MELODY_DYAD_SCALE
            notes += NoteEvent(s.at, Voice.Mallet, lowerHz, dyadVel, MELODY_PAN, MELODY_SEND, gate, bright)
        }
    }

    private fun buildTexture(day: DayState, snapshot: MoodSnapshot): Texture {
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

    private companion object {
        const val BEAT3 = 6
        const val SKIP3 = 8
        const val BPM_DAY_WEIGHT = 0.65
        const val BPM_ACTIVITY_WEIGHT = 0.35

        val COMP_PANS = floatArrayOf(-0.32f, -0.14f, 0.02f, 0.14f)

        // Singing jazz piano motif contours expressed as chord roles (0=root, 1=3rd, 2=5th, 3=7th, 4=9th).
        val MELODY_MOTIFS = listOf(
            intArrayOf(4, 3, 2, 1), // descending 9-7-5-3 ("Skating" cascade)
            intArrayOf(3, 4, 3, 2), // floating maj7-9 sigh ("Christmas Time Is Here")
            intArrayOf(2, 0, 1, 2, 4), // warm rising carol jazz motif
            intArrayOf(1, 2, 4, 3, 2), // lyrical arch resolving to fifth
            intArrayOf(0, 2, 3, 1), // gentle major-7th bounce
        )

        // Swung triplet step positions (0..11) for lyrical jazz phrasing with breathing space.
        val MELODY_RHYTHMS = listOf(
            intArrayOf(0, 5, 6, 11),
            intArrayOf(2, 3, 6, 8),
            intArrayOf(0, 3, 5, 8, 9),
            intArrayOf(3, 6, 8, 11),
        )
    }
}
