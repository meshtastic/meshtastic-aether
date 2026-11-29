package org.meshtastic.aether.midi

import org.meshtastic.aether.music.Voice

/**
 * The General MIDI program (0-based) a plain multi-channel receiver plays each voice with. Voices are grouped into a
 * few families, because a channel holds one program and one bend: a program per voice splits 15 channels too finely
 * and mistunes far more notes. The bass, the stabs, the pads and the sung and bowed voices still each get their own
 * patch. Drums play on the drum channel and Breath is not sent, so they have none.
 */
private val GM_PROGRAMS: Map<Voice, Int> = buildMap {
    for (v in listOf(Voice.Bell, Voice.Mallet, Voice.Marimba, Voice.Vibes, Voice.Kalimba, Voice.Glass, Voice.Gong)) {
        put(v, VIBRAPHONE)
    }
    for (v in listOf(Voice.Pluck, Voice.Harp)) put(v, ORCHESTRAL_HARP)
    for (v in listOf(Voice.Pad, Voice.Drone, Voice.Shimmer)) put(v, WARM_PAD)
    put(Voice.Choir, CHOIR_AAHS)
    put(Voice.Bowed, STRING_ENSEMBLE_2)
    for (v in listOf(Voice.Sub, Voice.Acid)) put(v, SYNTH_BASS_1)
    put(Voice.Stab, SYNTH_BRASS_1)
}

private const val VIBRAPHONE = 11
private const val ORCHESTRAL_HARP = 46
private const val WARM_PAD = 89
private const val CHOIR_AAHS = 52
private const val STRING_ENSEMBLE_2 = 49
private const val SYNTH_BASS_1 = 38
private const val SYNTH_BRASS_1 = 62

/** [voice]'s General MIDI program, or null for drums and Breath. */
internal fun gmProgram(voice: Voice): Int? = GM_PROGRAMS[voice]
