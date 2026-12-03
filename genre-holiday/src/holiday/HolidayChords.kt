package org.meshtastic.aether.holiday

import org.meshtastic.aether.music.Theory

/**
 * A jazz chord quality: five role intervals over the root (root, third, fifth, seventh, ninth; a color tone may stand
 * in for the fifth or the seventh) and the chord-scale a line moves through over it, both in semitones.
 */
internal enum class Quality(val code: String, rolesText: String, scaleText: String, val dominant: Boolean = false) {
    Maj7("maj7", "0 4 7 11 14", "0 2 4 5 7 9 11"),
    Lydian("lyd", "0 4 6 11 14", "0 2 4 6 7 9 11"),
    SixNine("69", "0 4 7 9 14", "0 2 4 5 7 9 11"),
    Min7("m7", "0 3 7 10 14", "0 2 3 5 7 9 10"),
    Min6("m6", "0 3 7 9 14", "0 2 3 5 7 9 11"),
    Dom9("9", "0 4 7 10 14", "0 2 4 5 7 9 10", dominant = true),
    Dom13("13", "0 4 9 10 14", "0 2 4 5 7 9 10", dominant = true),
    Dom7b9("7b9", "0 4 7 10 13", "0 1 3 4 6 7 9 10", dominant = true),
    Altered("alt", "0 4 8 10 13", "0 1 3 4 6 8 10", dominant = true),
    Dom7s11("7s11", "0 4 6 10 14", "0 2 4 6 7 9 10", dominant = true),
    Sus("sus", "0 5 7 10 14", "0 2 4 5 7 9 10", dominant = true),
    HalfDim("hd", "0 3 6 10 14", "0 2 3 5 6 8 10"),
    Dim7("dim", "0 3 6 9 14", "0 2 3 5 6 8 9 11"),
    ;

    val roles: IntArray = rolesText.split(' ').map(String::toInt).toIntArray()

    /** Chord-scale pitch classes over the root, ascending. */
    val scale: IntArray = scaleText.split(' ').map(String::toInt).toIntArray()

    val minor: Boolean get() = roles[THIRD] == MINOR_THIRD

    companion object {
        const val ROOT = 0
        const val THIRD = 1
        const val FIFTH = 2
        const val SEVENTH = 3
        const val NINTH = 4
        private const val MINOR_THIRD = 3

        fun of(code: String): Quality = entries.first { it.code == code }
    }
}

/** A chord [root] semitones above the key root with its [quality]. */
internal data class JazzChord(val root: Int, val quality: Quality) {
    /** Pitch class (0..11, C = 0) of [role] in a key whose root has pitch class [keyPc]. */
    fun pc(keyPc: Int, role: Int): Int = (keyPc + root + quality.roles[role]).mod(Theory.SEMITONES_PER_OCTAVE)

    fun rootPc(keyPc: Int): Int = (keyPc + root).mod(Theory.SEMITONES_PER_OCTAVE)

    fun inScale(keyPc: Int, pitch: Int): Boolean {
        val rel = (pitch - keyPc - root).mod(Theory.SEMITONES_PER_OCTAVE)
        return quality.scale.contains(rel)
    }

    fun isChordTone(keyPc: Int, pitch: Int): Boolean {
        val pc = pitch.mod(Theory.SEMITONES_PER_OCTAVE)
        return (0 until Quality.NINTH + 1).any { pc(keyPc, it) == pc }
    }

    /** The pitch of chord tone [role] nearest [near]. */
    fun guideTone(keyPc: Int, role: Int, near: Int): Int = Pitch.nearest(pc(keyPc, role), near)

    /** The third, seventh, ninth or fifth nearest [near], leaning on them in that order. */
    fun nearestGuide(keyPc: Int, near: Int): Int {
        var best = near
        var bestCost = Int.MAX_VALUE
        for ((rank, role) in GUIDE_ROLES.withIndex()) {
            val p = guideTone(keyPc, role, near)
            val cost = kotlin.math.abs(p - near) * GUIDE_RANK_WEIGHT + rank
            if (cost < bestCost) {
                bestCost = cost
                best = p
            }
        }
        return best
    }

    /** The chord-scale tone [steps] scale steps from [pitch] (which need not be in the scale). */
    fun step(keyPc: Int, pitch: Int, steps: Int): Int {
        var p = pitch
        val dir = if (steps >= 0) 1 else -1
        repeat(kotlin.math.abs(steps)) {
            p += dir
            while (!inScale(keyPc, p)) p += dir
        }
        return p
    }
}

private const val GUIDE_RANK_WEIGHT = 4
private val GUIDE_ROLES = intArrayOf(Quality.THIRD, Quality.SEVENTH, Quality.NINTH, Quality.FIFTH)

/** One chord of a chart held for [beats] beats. */
internal data class Change(val chord: JazzChord, val beats: Int)

/** Absolute pitch: every line is held in semitones above C3, played in equal temperament like a jazz piano. */
internal object Pitch {
    private const val HALF_OCTAVE = 6

    fun hz(semisAboveC3: Int): Double = Theory.rootHz(semisAboveC3.toDouble())

    /** The pitch with pitch class [pc] nearest [near], ties going up. */
    fun nearest(pc: Int, near: Int): Int {
        val d = (pc - near).mod(Theory.SEMITONES_PER_OCTAVE)
        return if (d <= HALF_OCTAVE) near + d else near + d - Theory.SEMITONES_PER_OCTAVE
    }

    /** [pitch] moved by octaves into [low]..[high]. */
    fun fold(pitch: Int, low: Int, high: Int): Int {
        var p = pitch
        while (p < low) p += Theory.SEMITONES_PER_OCTAVE
        while (p > high) p -= Theory.SEMITONES_PER_OCTAVE
        return p
    }
}

/** Parses a chart written as `root:quality:beats` triples, root in semitones above the key. */
internal fun chart(text: String): List<Change> = text.trim().split(Regex("\\s+")).map { token ->
    val (root, quality, beats) = token.split(':')
    Change(JazzChord(root.toInt(), Quality.of(quality)), beats.toInt())
}
