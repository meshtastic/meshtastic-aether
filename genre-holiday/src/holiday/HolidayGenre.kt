package org.meshtastic.aether.holiday

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth

/**
 * Cozy holiday jazz trio: warm acoustic piano, walking upright bass, brushed drums and vibraphone embellishments
 * shaped by the mesh.
 */
object HolidayGenre : MusicGenre {
    override val id: String = "holiday"
    override val name: String = "Holiday"
    override val description: String = "Swung winter jazz piano, walking upright bass and brushed drums"
    override val suggestedVisual: String = "holiday"

    override fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions): MusicComposer =
        HolidayComposer(seed, sampleRate, options.pinFormFull)

    override fun createSynth(sampleRate: Int, layout: ChannelLayout): MusicSynth =
        HolidaySynth(sampleRate, layout)
}
