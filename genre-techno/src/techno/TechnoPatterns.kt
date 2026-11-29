package org.meshtastic.aether.techno

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice
import kotlin.math.pow

/**
 * Sections of the 64-bar techno set arc. Each section shapes drum density, filter openness, and breakdown tension
 * while keeping a cohesive driving pulse.
 */
internal enum class TechnoSection(val label: String, val hasKick: Boolean, val hasClap: Boolean, val energy: Float) {
    Intro("intro", hasKick = true, hasClap = false, energy = 0.45f),
    Groove("groove", hasKick = true, hasClap = true, energy = 0.75f),
    Build("build", hasKick = true, hasClap = true, energy = 0.90f),
    Peak("peak", hasKick = true, hasClap = true, energy = 1.00f),
    Breakdown("breakdown", hasKick = false, hasClap = false, energy = 0.35f),
}

/** One step of the evolving 16-step acid bassline. */
internal data class AcidStep(
    val active: Boolean,
    val degree: Int,
    val octave: Int,
    val accent: Boolean,
    val gateSteps: Double,
)

/** One node's live slot on the 16-step mesh ring; decays over bars when silent. */
internal data class MeshRingSlot(val node: Long, val voice: Voice, val degree: Int, var energy: Float)

/** Live 16-step mesh ring where heard nodes claim deterministic slots that decay when quiet. */
internal class MeshRing {
    private val slots = arrayOfNulls<MeshRingSlot>(TechnoPatterns.STEPS_PER_BAR)

    fun slotAt(step: Int): MeshRingSlot? = slots[step]

    fun claim(node: Long, voice: Voice, energy: Float) {
        val step = (Rng.mix(node) ushr HASH_STEP_SHIFT).mod(TechnoPatterns.STEPS_PER_BAR.toLong()).toInt()
        slots[step] = MeshRingSlot(node, voice, degreeFor(node), energy.coerceIn(0f, 1f))
    }

    fun forget(node: Long) {
        for (i in slots.indices) {
            if (slots[i]?.node == node) slots[i] = null
        }
    }

    fun decayBar() {
        for (i in slots.indices) {
            val slot = slots[i] ?: continue
            slot.energy *= SLOT_DECAY
            if (slot.energy < SLOT_FLOOR) slots[i] = null
        }
    }

    companion object {
        private const val SLOT_DECAY = 0.86f
        private const val SLOT_FLOOR = 0.08f
        private const val HASH_STEP_SHIFT = 1
        private const val HASH_VOICE_SHIFT = 6
        private const val HASH_DEGREE_SHIFT = 11
        private const val ACID_DEGREES = 7

        private val RING_VOICES = listOf(Voice.Perc, Voice.HiHatClosed, Voice.Acid, Voice.Clap, Voice.Stab)

        fun voiceFor(node: Long): Voice =
            RING_VOICES[(Rng.mix(node) ushr HASH_VOICE_SHIFT).mod(RING_VOICES.size.toLong()).toInt()]

        fun degreeFor(node: Long): Int =
            (Rng.mix(node) ushr HASH_DEGREE_SHIFT).mod(ACID_DEGREES.toLong()).toInt()
    }
}

/** Pattern tables, scale selection, tempo bounds, and evolving acid helpers for [TechnoComposer]. */
internal object TechnoPatterns {
    const val STEPS_PER_BAR = 16
    const val STEPS_PER_BEAT = 4
    const val NEUTRAL_BPM = 126.0
    const val MIN_BPM = 118.0
    const val MAX_BPM = 138.0
    const val BARS_PER_PHRASE = 4
    const val BARS_PER_CYCLE = 64

    private const val INTRO_END_BAR = 8
    private const val GROOVE_END_BAR = 24
    private const val BUILD_END_BAR = 32
    private const val PEAK_END_BAR = 52
    private const val PINNED_GROOVE_BARS = 8
    private const val PINNED_CYCLE_BARS = 16

    private const val BPM_PER_SPEED_STEP = 10.0
    private const val BPM_DENSITY_SWING = 8.0
    private const val NEUTRAL_DENSITY = 0.5
    private const val ACID_OCTAVE_DIVISOR = 2.0
    private const val ACID_ACCENT_CHANCE = 0.30
    private const val ACID_HIGH_OCTAVE_CHANCE = 0.22
    private const val ACID_ACTIVE_CHANCE = 0.62
    private const val ACID_KEEP_ACTIVE_CHANCE = 0.75
    private const val ACID_WAKE_STEP_CHANCE = 0.65
    private const val ACID_ACCENT_GATE = 0.75
    private const val ACID_NORMAL_GATE = 0.55
    private const val LEAN_THRESHOLD = 0.25

    private val ACID_ANCHOR_STEPS = setOf(0, 3, 6, 10, 14)
    private val ACID_ACCENT_STEPS = setOf(0, 6, 14)
    private val ACID_DEGREE_POOL = intArrayOf(0, 0, 0, 2, 4, 4, 6, 1, 3, 5)

    val KICK_STEPS = booleanArrayOf(
        true, false, false, false, true, false, false, false,
        true, false, false, false, true, false, false, false,
    )

    val CLAP_STEPS = booleanArrayOf(
        false, false, false, false, true, false, false, false,
        false, false, false, false, true, false, false, false,
    )

    val OPEN_HAT_STEPS = booleanArrayOf(
        false, false, true, false, false, false, true, false,
        false, false, true, false, false, false, true, false,
    )

    val CLOSED_HAT_VELOCITIES = floatArrayOf(
        0.55f, 0.25f, 0.45f, 0.30f, 0.50f, 0.22f, 0.48f, 0.34f,
        0.58f, 0.24f, 0.46f, 0.32f, 0.52f, 0.28f, 0.50f, 0.38f,
    )

    val STAB_STEPS = booleanArrayOf(
        false, false, false, true, false, false, true, false,
        false, false, false, false, false, false, true, false,
    )

    val SUB_STEPS = booleanArrayOf(
        true, false, true, false, false, false, true, false,
        true, false, false, true, false, false, true, false,
    )

    /** Ordered dark-to-bright non-Locrian modes so time-of-day and mesh lean step smoothly without Locrian. */
    val MODES_DARK_TO_BRIGHT = listOf(
        Mode.Phrygian,
        Mode.Aeolian,
        Mode.Dorian,
        Mode.Mixolydian,
        Mode.Ionian,
        Mode.Lydian,
    )

    /** Section of the set arc at 0-based [bar]; [pinFormFull] stays in Groove and Peak for demo mode. */
    fun sectionAt(bar: Int, pinFormFull: Boolean): TechnoSection {
        if (pinFormFull) {
            return if (bar.mod(PINNED_CYCLE_BARS) < PINNED_GROOVE_BARS) TechnoSection.Groove else TechnoSection.Peak
        }
        val b = bar.mod(BARS_PER_CYCLE)
        return when {
            b < INTRO_END_BAR -> TechnoSection.Intro
            b < GROOVE_END_BAR -> TechnoSection.Groove
            b < BUILD_END_BAR -> TechnoSection.Build
            b < PEAK_END_BAR -> TechnoSection.Peak
            else -> TechnoSection.Breakdown
        }
    }

    /** Target BPM bounded in [MIN_BPM]..[MAX_BPM], neutral at [NEUTRAL_BPM] when mesh has no data. */
    fun targetBpm(mood: MoodSnapshot): Double {
        val speedPull = (mood.params.phraseSpeed - 1.0) * BPM_PER_SPEED_STEP
        val densityPull = (mood.density - NEUTRAL_DENSITY) * BPM_DENSITY_SWING * mood.activityConfidence
        return (NEUTRAL_BPM + speedPull + densityPull).coerceIn(MIN_BPM, MAX_BPM)
    }

    /** Techno mode biased one step darker than ambient's daytime mode, shifted by [modeLean], never Locrian. */
    fun modeFor(dayBrightness: Double, modeLean: Double): Mode {
        val dayMode = Day.modeFor(dayBrightness)
        val baseIdx = MODES_DARK_TO_BRIGHT.indexOf(dayMode).coerceAtLeast(0)
        val leanStep = when {
            modeLean > LEAN_THRESHOLD -> 1
            modeLean < -LEAN_THRESHOLD -> -1
            else -> 0
        }
        val idx = (baseIdx - 1 + leanStep).coerceIn(0, MODES_DARK_TO_BRIGHT.lastIndex)
        return MODES_DARK_TO_BRIGHT[idx]
    }

    /** Pitch in Hz for [degree] in [mode] at [octave] above the low bass root (`rootHz / 2`). */
    fun bassHz(rootHz: Double, mode: Mode, degree: Int, octave: Int = 0): Double {
        val semi = mode.semitoneOfStep(degree)
        return (rootHz / ACID_OCTAVE_DIVISOR) * 2.0.pow(semi.toDouble() / Theory.SEMITONES_PER_OCTAVE + octave)
    }

    /** Pitch in Hz for a dub chord stab root in [mode], one octave above bass. */
    fun stabHz(rootHz: Double, mode: Mode, degree: Int): Double {
        val semi = mode.semitoneOfStep(degree)
        return rootHz * 2.0.pow(semi.toDouble() / Theory.SEMITONES_PER_OCTAVE)
    }

    /** Builds a deterministic 16-step hypnotic acid pattern from [rng]. */
    fun initialAcidPattern(rng: Rng): Array<AcidStep> = Array(STEPS_PER_BAR) { step ->
        val active = step in ACID_ANCHOR_STEPS || rng.nextDouble() < ACID_ACTIVE_CHANCE
        val degree = if (step == 0) 0 else pickAcidDegree(rng)
        val octave = if (step != 0 && rng.nextDouble() < ACID_HIGH_OCTAVE_CHANCE) 1 else 0
        val accent = step in ACID_ACCENT_STEPS || rng.nextDouble() < ACID_ACCENT_CHANCE
        val gate = if (accent) ACID_ACCENT_GATE else ACID_NORMAL_GATE
        AcidStep(active, degree, octave, accent, gate)
    }

    /** Mutates one non-downbeat step of [pattern] so the acid line evolves slowly without losing its hook. */
    fun mutateAcidPattern(pattern: Array<AcidStep>, rng: Rng) {
        val step = 1 + rng.nextInt(STEPS_PER_BAR - 1)
        val prev = pattern[step]
        val keepChance = if (prev.active) ACID_KEEP_ACTIVE_CHANCE else ACID_WAKE_STEP_CHANCE
        val active = rng.nextDouble() < keepChance
        val degree = pickAcidDegree(rng)
        val octave = if (rng.nextDouble() < ACID_HIGH_OCTAVE_CHANCE) 1 else 0
        val accent = rng.nextDouble() < ACID_ACCENT_CHANCE
        val gate = if (accent) ACID_ACCENT_GATE else ACID_NORMAL_GATE
        pattern[step] = AcidStep(active, degree, octave, accent, gate)
    }

    private fun pickAcidDegree(rng: Rng): Int = ACID_DEGREE_POOL[rng.nextInt(ACID_DEGREE_POOL.size)]

    /** Maps a mesh packet kind to the rhythmic voice it triggers on the 16-step grid. */
    fun voiceForPacket(kind: PacketKind): Voice = when (kind) {
        PacketKind.Text -> Voice.Stab
        PacketKind.Position, PacketKind.Routing, PacketKind.Other -> Voice.Perc
        PacketKind.Telemetry, PacketKind.NodeInfo -> Voice.Acid
        PacketKind.Traceroute -> Voice.Snare
        PacketKind.NeighborInfo -> Voice.Clap
        PacketKind.Encrypted -> Voice.Breath
    }
}
