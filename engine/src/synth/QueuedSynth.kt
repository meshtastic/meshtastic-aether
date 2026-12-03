package org.meshtastic.aether.synth

import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.music.NoteEvent
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.plusAssign

/**
 * The event timing every built-in synth shares: [schedule] queues notes and textures by sample frame, and [render]
 * triggers each on its frame and has the synth [renderChunk] the audio between them.
 *
 * [schedule] may be called from one producer thread while another thread renders; the hand-off is a lock-free ring and
 * a full ring drops the event. Time is the count of frames rendered or skipped so far. Nothing here allocates.
 */
@OptIn(ExperimentalAtomicApi::class)
abstract class QueuedSynth(sampleRate: Int) : MusicSynth {
    private val notes = NoteQueue(NOTE_RING, PENDING_NOTES)
    private val controls = TextureQueue(CONTROL_RING, PENDING_CONTROLS)
    private val tempos = TempoQueue(CONTROL_RING, PENDING_CONTROLS)
    private var nowFrame = 0L
    private val dropped = AtomicInt(0)

    /** The texture the composer last set, eased toward on the render thread. */
    protected val texture = SmoothedTexture(sampleRate)

    /**
     * Notes dropped because a ring was full or no voice could be taken; counted from both the producer and render
     * threads.
     */
    override val droppedNotes: Int get() = dropped.load()

    /** Notes accepted from the rings that are still waiting for their frame. */
    protected val pendingNotes: Int get() = notes.size

    /** Render thread: starts [note] on a voice, calling [dropNote] when none can take it. */
    protected abstract fun trigger(note: NoteEvent)

    /** Render thread: called when a [ControlEvent.SetTempo] takes effect at [bpm]. */
    protected open fun onTempo(bpm: Double) = Unit

    /** Render thread: writes [n] frames of audio into [out] from frame [offset], with no event falling inside them. */
    protected abstract fun renderChunk(n: Int, out: FloatArray, offset: Int)

    /** Counts a note no voice could take. */
    protected fun dropNote() {
        dropped += 1
    }

    final override fun schedule(output: ComposerOutput) {
        for (n in output.notes) {
            if (!notes.offer(n)) dropNote()
        }
        for (c in output.controls) {
            when (c) {
                is ControlEvent.SetTexture -> controls.offer(c)
                is ControlEvent.SetTempo -> tempos.offer(c)
            }
        }
    }

    final override fun render(out: FloatArray, frames: Int) {
        dropped += notes.drain()
        controls.drain()
        tempos.drain()
        var done = 0
        while (done < frames) {
            while (notes.isDue(nowFrame)) trigger(notes.pop())
            while (controls.isDue(nowFrame)) texture.setTargets(controls.pop().texture)
            while (tempos.isDue(nowFrame)) onTempo(tempos.pop().bpm)
            var chunk = minOf(frames - done, MAX_CHUNK)
            chunk = notes.clampChunk(chunk, nowFrame)
            chunk = controls.clampChunk(chunk, nowFrame)
            chunk = tempos.clampChunk(chunk, nowFrame)
            renderChunk(chunk, out, done)
            nowFrame += chunk
            done += chunk
        }
    }

    final override fun skip(frames: Long) {
        dropped += notes.drain()
        controls.drain()
        tempos.drain()
        nowFrame += frames
        while (notes.isDue(nowFrame - 1)) notes.pop()
        while (controls.isDue(nowFrame)) texture.setTargets(controls.pop().texture)
        while (tempos.isDue(nowFrame)) onTempo(tempos.pop().bpm)
    }

    companion object {
        /** The most frames [renderChunk] is asked for at once. */
        const val MAX_CHUNK = 64
        private const val NOTE_RING = 4096
        private const val CONTROL_RING = 256
        private const val PENDING_NOTES = 2048
        private const val PENDING_CONTROLS = 128
    }
}
