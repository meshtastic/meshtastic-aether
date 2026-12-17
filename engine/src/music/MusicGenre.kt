package org.meshtastic.aether.music

import org.meshtastic.aether.audio.BlockRenderer
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues
import kotlin.math.roundToInt

private val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** Pitch-class name (`C`..`B`) for [semitonesAboveC]. */
fun keyNameFor(semitonesAboveC: Double): String = NOTE_NAMES[semitonesAboveC.roundToInt().mod(NOTE_NAMES.size)]

/**
 * The musical position in words, shown in the HUD, Debug Panel, and minute log.
 * [headline] is the short serif line in the HUD (for example `D dorian` or `126 BPM · D phrygian`).
 */
data class MusicStatus(
    val key: String,
    val mode: String,
    val section: String,
    val headline: String = "$key ${mode.lowercase()}".trim(),
)

/** Options passed to a [MusicGenre] when creating a [MusicComposer]. */
data class ComposerOptions(
    /** Holds the long form at its full level, for demo mode. */
    val pinFormFull: Boolean = false,
)

/**
 * A pure, deterministic music generator driven by [MeshEvent]s and the audio sample clock.
 * Implementations are single-threaded: called from the engine's composer coroutine only, except [estimateDueFrame].
 */
interface MusicComposer {
    /** Our own node's position when known; pans are relative to it, else to the centroid of known nodes. */
    var origin: GeoPoint?

    /** Feeds one mesh event into the generator. */
    fun onEvent(e: MeshEvent)

    /** Advances the score through `[nowFrame, nowFrame + lookaheadFrames)` at wall-clock [moment]. */
    fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput

    /** The mesh mood as of the last [advance]; neutral before the first. */
    fun moodSnapshot(): MoodSnapshot

    /** The mesh-driven parameters as of the last [advance]: handed to the scene and Debug Panel. */
    fun params(): ParamValues

    /**
     * The parameters held for this session in place of what the mesh drives (`--tune` and the Debug Panel's pins),
     * taking effect at the next [advance]. A genre whose composer has a [org.meshtastic.aether.mood.MeshMood] hands
     * them to it; the default ignores them.
     */
    var pins: ParamPins
        get() = ParamPins.NONE
        set(_) = Unit

    /** Musical status at [nowFrame] and [moment] for the HUD, Debug Panel, and minute log. */
    fun statusAt(nowFrame: Long, moment: LocalMoment): MusicStatus

    /**
     * The audio frame a packet heard now will sound at, so its ripple lands with it: the composer takes the packet on
     * its next tick, [tickFrames] after [renderedFrames]. Called from the main thread, so an override reads only state
     * the composer publishes safely. Defaults to the next point of the [Ornaments.GRID_SECONDS] grid.
     */
    fun estimateDueFrame(renderedFrames: Long, tickFrames: Long, sampleRate: Int): Long {
        val earliest = renderedFrames + tickFrames
        val grid = (Ornaments.GRID_SECONDS * sampleRate).toLong().coerceAtLeast(1L)
        return -((-earliest).floorDiv(grid)) * grid
    }
}

/**
 * A sample-accurate synthesizer rendering [ComposerOutput] to interleaved float blocks of [layout]'s channels.
 * [schedule] may be called from the composer thread while [render] runs on the audio thread; [render] allocates
 * nothing.
 */
interface MusicSynth :
    NoteSink,
    BlockRenderer {
    /** The speakers [render] writes, fixed for the synth's life: stereo unless it was made for surround. */
    val layout: ChannelLayout

    /** Places dry voices to the side of the head for headphones when true; stereo pan when false. Stereo only. */
    var headphones: Boolean

    /** Notes dropped because a ring was full or no voice could be taken. */
    val droppedNotes: Int

    /**
     * Render thread: lets [frames] pass unheard, moving the clock on as [render] would, for silence and for a synth
     * that joins a session already under way. Notes that fell due meanwhile are dropped, not played late; a texture
     * still takes effect.
     */
    fun skip(frames: Long)
}

/**
 * A pluggable music genre: pairs a [MusicComposer] with a matching [MusicSynth], plus metadata for CLI and UI
 * selection.
 */
interface MusicGenre {
    /** Stable lowercase identifier for CLI flags (`--genre`), settings, and tools (e.g. `ambient`). */
    val id: String

    /** Human-readable genre name (e.g. `Ambient`). */
    val name: String

    /**
     * One short line on the genre's sound, shown under its name in the genre list: what it sounds like, never what
     * moves it.
     */
    val description: String

    /** True while the genre is still being tuned: the genre list shows it under an Experimental heading. */
    val experimental: Boolean get() = false

    /**
     * The id of the visual this genre was made to be seen with, which the picker's Match genre follows; null, or an id
     * this build has no visual for, draws the default visual.
     */
    val suggestedVisual: String? get() = null

    /** Creates a fresh composer for a session with [seed] at [sampleRate]. */
    fun createComposer(seed: Long, sampleRate: Int, options: ComposerOptions = ComposerOptions()): MusicComposer

    /** Creates a matching synthesizer running at [sampleRate] that writes [layout]'s channels. */
    fun createSynth(sampleRate: Int, layout: ChannelLayout = ChannelLayout.Stereo): MusicSynth
}
