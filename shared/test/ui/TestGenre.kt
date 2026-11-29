package org.meshtastic.aether.ui

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth

/** A genre that is only a name, for lists and settings; it cannot play. */
internal class TestGenre(override val id: String, override val experimental: Boolean = false) : MusicGenre {
    override val name = id.replaceFirstChar { it.uppercase() }
    override val description = "The $id test genre"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        error("a test genre cannot play")

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth = error("a test genre cannot play")
}
