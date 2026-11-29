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

    override fun estimateDueFrame(renderedFrames: Long, tickFrames: Long, sampleRate: Int): Long {
        val earliest = renderedFrames + tickFrames
        val stepFrames = (DEFAULT_STEP_SECONDS * sampleRate).toLong().coerceAtLeast(1L)
        return -((-earliest).floorDiv(stepFrames)) * stepFrames
    }

    /** Neutral 16th-note grid duration at 126 BPM: 60 / (126 * 4) seconds. */
    private const val DEFAULT_STEP_SECONDS = 60.0 / (TechnoPatterns.NEUTRAL_BPM * TechnoPatterns.STEPS_PER_BEAT)
}
