package org.meshtastic.aether.lofi

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.synth.StepSynth

/** Lo-Fi downtempo: a swung beat, warm seventh chords and drifting node chops over tape dust. */
object LofiGenre : MusicGenre {
    override val id: String = "lofi"
    override val name: String = "Lo-Fi"
    override val description: String = "A swung beat, warm chords and drifting chops"
    override val experimental: Boolean = true

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        LofiComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth =
        StepSynth(sampleRate, LofiTuning, layout)
}
