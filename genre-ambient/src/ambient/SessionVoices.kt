package org.meshtastic.aether.ambient
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Theory
import org.meshtastic.aether.music.Voice

private const val MAX_SESSION_VOICES = 3
private const val SESSION_STAGGER_SECONDS = 0.4
private const val SESSION_VELOCITY = 0.12f
private const val SESSION_LIFETIME_SECONDS = 720.0
private const val SESSION_MIN_VELOCITY = 0.01f
private const val SESSION_BRIGHTNESS = 0.3f
private const val NEW_NODE_SWELL_SECONDS = 6.0
private const val NEW_NODE_SWELL_VELOCITY = 0.18f
private const val NEW_NODE_SWELL_SEND = 0.8f
private const val NEW_NODE_SWELL_BRIGHTNESS = 0.3f

/**
 * The newest nodes first seen this session: each arrival swells the pad once, and the last [MAX_SESSION_VOICES] hum
 * their chord role an octave over the pad at every tick, fading out gently over [SESSION_LIFETIME_SECONDS].
 */
internal class SessionVoices(private val score: Score, private val mood: MeshMood, private val nodes: NodeRegistry) {
    private class Entry(val node: Long, var firstPlayFrame: Long = -1L)

    private val voices = ArrayList<Entry>()
    private var swells = 0

    fun welcome(node: Long) {
        swells++
        voices.removeAll { it.node == node }
        voices += Entry(node)
        if (voices.size > MAX_SESSION_VOICES) voices.removeAt(0)
    }

    fun forget(node: Long) {
        voices.removeAll { it.node == node }
    }

    fun play(at: Long) {
        val chord = score.chord
        for (entry in voices) if (entry.firstPlayFrame < 0L) entry.firstPlayFrame = at
        voices.removeAll { velocityAt(it, at) < SESSION_MIN_VELOCITY }
        voices.forEachIndexed { i, entry ->
            val start = at + score.sec(SESSION_STAGGER_SECONDS * (i + 1))
            val length = score.clip(start, score.sec(Score.SWELL_SECONDS))
            if (length <= 0) return@forEachIndexed
            val velocity = velocityAt(entry, at) * score.mood.rhythm.fade(entry.node, score.mood.nowMillis).toFloat()
            val semitone = chord.roleSemitone(Ornaments.role(entry.node)) + Theory.SEMITONES_PER_OCTAVE
            score.notes += NoteEvent(
                start, Voice.Pad, score.padHz(semitone), velocity, nodes.panOf(entry.node), Score.PAD_SEND,
                length, SESSION_BRIGHTNESS, entry.node,
            )
        }
    }

    /** [entry]'s hum velocity at [at], fading to nothing over [SESSION_LIFETIME_SECONDS] from its first play. */
    private fun velocityAt(entry: Entry, at: Long): Float {
        val age = (at - entry.firstPlayFrame).coerceAtLeast(0L)
        return SESSION_VELOCITY * (1.0 - age / score.sec(SESSION_LIFETIME_SECONDS).toDouble()).toFloat()
    }

    /** The pad swell for the nodes that arrived since the last window, once, an octave over the chord root. */
    fun swell(nowFrame: Long) {
        if (swells <= 0 || mood.warmingUp) return
        swells = 0
        val level = score.levels(nowFrame).getValue(Voice.Pad)
        val length = score.clip(nowFrame, score.sec(NEW_NODE_SWELL_SECONDS))
        if (level > Score.AUDIBLE_LEVEL && length > 0) {
            score.notes += NoteEvent(
                nowFrame,
                Voice.Pad,
                score.keyHz * score.chord.ratio(score.chord.rootSemitone) * 2,
                NEW_NODE_SWELL_VELOCITY,
                0f,
                NEW_NODE_SWELL_SEND,
                length,
                NEW_NODE_SWELL_BRIGHTNESS,
            )
        }
    }
}
