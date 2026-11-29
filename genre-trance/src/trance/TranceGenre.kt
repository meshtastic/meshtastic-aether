package org.meshtastic.aether.trance

import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.synth.StepSynth

/** A four-on-the-floor trance drive with an arpeggio the mesh writes, and breakdowns when the mesh goes quiet. */
object TranceGenre : MusicGenre {
    override val id: String = "trance"
    override val name: String = "Trance"
    override val description: String =
        "A four-on-the-floor drive with an arpeggio the mesh writes, and breakdowns when it goes quiet"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        TranceComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int): MusicSynth = StepSynth(sampleRate, TranceTuning)
}
