package org.meshtastic.aether.fireplace

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth

/** Fireplace: the sound of a hearth alone, with no music, chords or tempo; packets pop and knock in it. */
object FireplaceGenre : MusicGenre {
    override val id: String = "fireplace"
    override val name: String = "Fireplace"
    override val description: String = "A crackling hearth: pops, hiss and settling logs"
    override val suggestedVisual: String = "fireplace"

    /** Listed under Experimental until people have sat by it. */
    override val experimental: Boolean = true

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        FireplaceComposer(seed, sampleRate)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth = FireSynth(sampleRate, layout)
}
