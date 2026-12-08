package org.meshtastic.aether.ambient

import org.meshtastic.aether.music.Voice
/**
 * A composer whose packets all play the Mallet, the timbre these tests were written against;
 * the palette has its own tests.
 */
internal fun malletComposer(seed: Long, sampleRate: Int, pinFormFull: Boolean = false): Composer =
    Composer(seed, sampleRate, pinFormFull).also { it.voicePicker = { _, _, _ -> Voice.Mallet } }

/**
 * Like [malletComposer], but the nodes in [voices] play their own voice,
 * so a test can tell whose voice a note is in.
 */
internal fun voicedComposer(seed: Long, sampleRate: Int, voices: Map<Long, Voice>): Composer =
    Composer(seed, sampleRate).also { c -> c.voicePicker = { node, _, _ -> voices[node] ?: Voice.Mallet } }
