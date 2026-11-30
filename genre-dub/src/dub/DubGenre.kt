package org.meshtastic.aether.dub

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.synth.StepSynth

/** A slow dub pulse with packet hits, phasing node loops and long echoes. */
object DubGenre : MusicGenre {
    override val id: String = "dub"
    override val name: String = "Dub"
    override val description: String = "A slow pulse, phasing loops and long echoes"
    override val experimental: Boolean = true

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        DubComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth =
        StepSynth(sampleRate, DubTuning, layout)
}
