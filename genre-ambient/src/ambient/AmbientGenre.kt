package org.meshtastic.aether.ambient

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth

/** The slow, harmonic ambient generator shaped by mesh packets and telemetry. */
object AmbientGenre : MusicGenre {
    override val id: String = "ambient"
    override val name: String = "Ambient"
    override val description: String = "Slow harmony, long tails"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        Composer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth = Synth(sampleRate, layout)
}
