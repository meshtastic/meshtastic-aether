package org.meshtastic.aether.techno

import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth

/** A mesh-driven 16-step techno beat sequencer and acid synthesizer. */
object TechnoGenre : MusicGenre {
    override val id: String = "techno"
    override val name: String = "Techno"
    override val description: String = "Mesh-driven 16-step beat sequencer with acid bass and dub stabs"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        TechnoComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int): MusicSynth = TechnoSynth(sampleRate)
}
