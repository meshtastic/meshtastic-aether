package org.meshtastic.aether.trance

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.synth.StepSynth

/** A four-on-the-floor trance drive, an arpeggio that fills in as nodes are heard, and breakdowns. */
object TranceGenre : MusicGenre {
    override val id: String = "trance"
    override val name: String = "Trance"
    override val description: String = "A four-on-the-floor drive, a rising arpeggio and breakdowns"
    override val experimental: Boolean = true

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        TranceComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth =
        StepSynth(sampleRate, TranceTuning, layout)
}
