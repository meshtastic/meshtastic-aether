package org.meshtastic.aether.house

import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.synth.StepSynth

/** Melodic house: a warm, steady groove under a looping melody the mesh writes one packet at a time. */
object HouseGenre : MusicGenre {
    override val id: String = "house"
    override val name: String = "Melodic House"
    override val description: String = "A warm, steady groove under a looping melody the mesh writes"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        HouseComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int): MusicSynth = StepSynth(sampleRate, HouseTuning)
}
