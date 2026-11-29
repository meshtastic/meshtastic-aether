package org.meshtastic.aether.midi

import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.NoteSink
import org.meshtastic.aether.music.Voice
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** How notes spread over output ports: one part for everything, or the bed and the ornaments on two. */
enum class MidiLayout { OnePart, BedAndOrnaments }

/** One MIDI message for output [part] at [frame] on the audio sample clock. */
class MidiEvent(val frame: Long, val part: Int, val data: ByteArray) {
    /** A Standard MIDI File meta event (the tempo), which a file keeps and a port never gets. */
    val isMeta: Boolean get() = data.isNotEmpty() && data[0] == META_STATUS
}

private const val META_STATUS: Byte = -1

/**
 * A genre's tempo goes out as a tempo meta event (written by [StandardMidiFile], skipped by a live port) and, with
 * [clock], as timing clock aligned to its beats.
 *
 * [bendRange] is 48 semitones for MPE (members on channels 2 to 15, drums on 16) or 2 for a plain multi-channel
 * receiver (channels 1 to 16 without 10, drums on 10). A channel is re-bent only after [releaseAllowanceSeconds] of
 * silence. A note is placed
 * [dispatchAheadSeconds] before it sounds, and its channel's bend goes out [bendLeadSeconds] before it.
 */
class MidiConfig(
    val bendRange: Int = MPE_BEND_RANGE,
    val layout: MidiLayout = MidiLayout.OnePart,
    val releaseAllowanceSeconds: Double = 2.0,
    val dispatchAheadSeconds: Double = 0.3,
    val bendLeadSeconds: Double = 0.05,
    /** Sends MIDI timing clock (24 a beat) while a genre has a tempo, for a live port; a file carries tempo only. */
    val clock: Boolean = false,
) {
    init {
        require(bendRange == MPE_BEND_RANGE || bendRange == PLAIN_BEND_RANGE) { "bend range is 48 (MPE) or 2" }
        require(bendLeadSeconds < dispatchAheadSeconds) { "a bend must be placed before it is due" }
    }

    val mpe: Boolean get() = bendRange == MPE_BEND_RANGE
    val parts: Int get() = if (layout == MidiLayout.OnePart) 1 else 2

    companion object {
        const val MPE_BEND_RANGE = 48
        const val PLAIN_BEND_RANGE = 2
    }
}

/**
 * What the mapper did with the notes it was given. A fallback is a note on a channel at another bend; a late message
 * was due before one already sent and went out at that one's frame, so a drain ran behind its notes; a shifted note
 * arrived after a later note was placed and starts at that note's frame.
 */
class MidiStats {
    var late = 0
    var shifted = 0
    var notes = 0
    var skipped = 0
    var carried = 0
    var restruck = 0
    var held = 0
    var retriggered = 0
    var fallbacks = 0

    /** Plain mode: a note played in tune on a channel set to another voice's program, none of its own being free. */
    var otherProgram = 0
    var maxFallbackCents = 0.0
}

/** Events held in frame order; events at one frame keep the order they were added in. */
internal class EventQueue {
    private val items = ArrayList<MidiEvent>()

    fun add(frame: Long, part: Int, vararg bytes: Int) {
        val event = MidiEvent(frame, part, ByteArray(bytes.size) { bytes[it].toByte() })
        var i = items.size
        while (i > 0 && items[i - 1].frame > frame) i--
        items.add(i, event)
    }

    fun popUpTo(upTo: Long, emit: (MidiEvent) -> Unit) {
        var n = 0
        while (n < items.size && items[n].frame <= upTo) emit(items[n++])
        items.subList(0, n).clear()
    }

    fun dropAfter(frame: Long) {
        items.removeAll { it.frame > frame }
    }
}

/** The notes a receiver is sounding, read from the messages as they are sent: what a close has to end. */
internal class SentNotes {
    private val on = HashSet<Int>()

    fun track(e: MidiEvent) {
        val status = e.data[0].toInt() and STATUS_MASK
        if (status != ON && status != OFF) return
        val channel = e.data[0].toInt() and CHANNEL_MASK
        val id = (e.part shl PART_SHIFT) or (channel shl CHANNEL_SHIFT) or e.data[1].toInt()
        if (status == ON && e.data[2] > 0) on.add(id) else on.remove(id)
    }

    fun endAll(off: (part: Int, channel: Int, key: Int) -> Unit) {
        for (id in on.sorted()) off(id shr PART_SHIFT, (id shr CHANNEL_SHIFT) and CHANNEL_MASK, id and KEY_MASK)
        on.clear()
    }

    private companion object {
        const val STATUS_MASK = 0xF0
        const val CHANNEL_MASK = 0x0F
        const val KEY_MASK = 0x7F
        const val ON = 0x90
        const val OFF = 0x80
        const val CHANNEL_SHIFT = 8
        const val PART_SHIFT = 16
    }
}

/**
 * The composer's notes as MIDI with exact tuning: each note is the nearest key plus a pitch bend on a channel that
 * carries only its offset. Notes are buffered in frame order, because a later composer window can bring an earlier
 * note, and placed when [drain] comes within [MidiConfig.dispatchAheadSeconds] of them. A bed note's velocity is
 * scaled by its layer's level from the composer's textures, as the synth's gain is. Breath, which has no pitch, is
 * not sent; Shimmer goes out an octave up, where its lowest partial sounds.
 */
class MidiMapper(sampleRate: Int, val config: MidiConfig = MidiConfig()) : NoteSink {
    val stats = MidiStats()

    /** The viewer's volume, 0..1: it scales every note's velocity. */
    var gain = 1f
    private val queue = EventQueue()
    private val parts = List(config.parts) { MidiPart(it, config, queue, stats, sampleRate) }
    private val pending = ArrayList<NoteEvent>()
    private val textures = ArrayList<ControlEvent.SetTexture>()
    private val tempo = TempoTrack(sampleRate, config.clock)
    private val ahead = (config.dispatchAheadSeconds * sampleRate).toLong()
    private val lead = (config.bendLeadSeconds * sampleRate).toLong()
    private val sent = SentNotes()
    private var placedUpTo = Long.MIN_VALUE
    private var lastFrame = Long.MIN_VALUE
    private var open = false

    /** Takes only the texture changes of [output], so a muted output keeps its layer levels and buffers no note. */
    fun scheduleTextures(output: ComposerOutput) {
        for (c in output.controls) {
            if (c is ControlEvent.SetTexture) insert(textures, c) { it.atFrame }
            if (c is ControlEvent.SetTempo) tempo.add(c)
        }
    }

    /** Drops textures a later one has replaced by [upTo]. */
    fun trimTextures(upTo: Long) {
        while (textures.size > 1 && textures[1].atFrame <= upTo) textures.removeAt(0)
    }

    override fun schedule(output: ComposerOutput) {
        for (n in output.notes) insert(pending, n) { it.atFrame }
        for (c in output.controls) {
            if (c is ControlEvent.SetTexture) insert(textures, c) { it.atFrame }
            if (c is ControlEvent.SetTempo) tempo.add(c)
        }
    }

    /**
     * Places every note due within the dispatch horizon of [upTo] and hands [emit] every message due by [upTo], in
     * non-decreasing frame order. The first call sends each part's preamble first.
     */
    fun drain(upTo: Long, emit: (MidiEvent) -> Unit) {
        if (!open) {
            val start = minOf(upTo, (pending.firstOrNull()?.atFrame ?: upTo) - lead)
            for (p in parts) p.preamble(start)
            open = true
        }
        while (pending.isNotEmpty() && pending[0].atFrame <= upTo + ahead) dispatch(pending.removeAt(0))
        tempo.place(upTo, upTo + ahead, queue)
        for (p in parts) p.endDue(upTo)
        queue.popUpTo(upTo) { e ->
            if (e.frame < lastFrame) stats.late++
            val frame = maxOf(e.frame, lastFrame)
            lastFrame = frame
            sent.track(e)
            emit(if (frame == e.frame) e else MidiEvent(frame, e.part, e.data))
        }
        trimTextures(upTo)
    }

    /**
     * Silences every part at [at]: what is due goes out, later messages and notes are dropped, every note sent and not
     * yet ended gets its note-off, then sustain off and centred bends. The next [drain] sends the preamble again.
     */
    fun close(at: Long, emit: (MidiEvent) -> Unit) {
        if (!open) {
            pending.removeAll { it.atFrame > at }
            if (pending.isEmpty()) return
        }
        drain(at, emit)
        queue.dropAfter(at)
        tempo.skipTo(at)
        pending.clear()
        sent.endAll { part, channel, key -> queue.add(at, part, NOTE_OFF or channel, key, OFF_VELOCITY) }
        for (p in parts) p.close(at)
        drain(at, emit)
        placedUpTo = Long.MIN_VALUE
        open = false
    }

    /**
     * Silences every part immediately at [at] without dispatching new pending notes or opening a preamble: drops all
     * queued messages and pending notes, ends every note already sent, then sends sustain off and centred bends.
     */
    fun silence(at: Long, emit: (MidiEvent) -> Unit) {
        pending.clear()
        tempo.skipTo(at)
        if (!open) return
        queue.dropAfter(Long.MIN_VALUE)
        sent.endAll { part, channel, key -> queue.add(at, part, NOTE_OFF or channel, key, OFF_VELOCITY) }
        for (p in parts) p.close(at)
        queue.popUpTo(at) { e ->
            val frame = maxOf(e.frame, lastFrame)
            lastFrame = frame
            sent.track(e)
            emit(if (frame == e.frame) e else MidiEvent(frame, e.part, e.data))
        }
        placedUpTo = Long.MIN_VALUE
        open = false
    }

    /**
     * Places [arrived]. A note that sounds before one already placed arrived inside the dispatch horizon; placing it
     * at its own frame could strike over or re-bend under the later note, so it starts at that note's frame instead.
     */
    private fun dispatch(arrived: NoteEvent) {
        val end = arrived.atFrame + arrived.durationFrames
        if (arrived.atFrame < placedUpTo) stats.shifted++
        val note = if (arrived.atFrame >= placedUpTo) {
            arrived
        } else {
            arrived.copy(atFrame = placedUpTo, durationFrames = end - placedUpTo)
        }
        if (note.durationFrames <= 0) {
            stats.skipped++
            return
        }
        placedUpTo = note.atFrame
        val hz = if (note.voice == Voice.Shimmer) note.pitchHz * 2 else note.pitchHz
        val drumKey = note.voice.gmDrumKey
        val tuned = when {
            note.voice == Voice.Breath -> null
            drumKey != null -> TunedNote(drumKey, MidiPitch.CENTER_BEND)
            else -> MidiPitch.tune(hz, config.bendRange)
        }
        val meshBed = note.node != null && (note.voice == Voice.Drone || note.voice == Voice.Shimmer)
        val level = (if (meshBed) 1f else levelAt(note.voice, note.atFrame)) * gain
        val rawVelocity = note.velocity * level * MAX_VELOCITY
        val velocity = if (rawVelocity.isFinite()) rawVelocity.roundToInt() else 0
        if (tuned == null || velocity < 1) {
            stats.skipped++
            return
        }
        stats.notes++
        partOf(note.voice).play(Strike(note, tuned, velocity.coerceAtMost(MAX_VELOCITY), level))
    }

    /**
     * Ends the current genre's tempo: no timing clock goes out until the next genre sends one. A genre without a beat
     * (ambient) sends none, so its clock stops.
     */
    fun endTempo() = tempo.end()

    private fun partOf(voice: Voice): MidiPart =
        if (config.layout == MidiLayout.OnePart || voice in BED_VOICES) parts[0] else parts[1]

    /** The layer level the synth applies to [voice] at [frame]: the latest texture's, or 1 before any texture. */
    private fun levelAt(voice: Voice, frame: Long): Float {
        val t = textures.lastOrNull { it.atFrame <= frame } ?: return 1f
        return t.texture.layerLevels[voice] ?: 1f
    }

    private companion object {
        const val MAX_VELOCITY = 127
        const val NOTE_OFF = 0x80
        const val OFF_VELOCITY = 0x40

        fun <T> insert(list: ArrayList<T>, item: T, frame: (T) -> Long) {
            var i = list.size
            while (i > 0 && frame(list[i - 1]) > frame(item)) i--
            list.add(i, item)
        }
    }
}

/**
 * A genre's tempos, placed as tempo meta events on part 0 and, with [clock], as timing clock aligned to their beats.
 */
internal class TempoTrack(sampleRate: Int, private val clock: Boolean) {
    private val pending = ArrayList<ControlEvent.SetTempo>()
    private val beats = BeatClock(sampleRate)

    fun add(t: ControlEvent.SetTempo) {
        var i = pending.size
        while (i > 0 && pending[i - 1].atFrame > t.atFrame) i--
        pending.add(i, t)
    }

    /** Queues each tempo due by [horizon] as a meta event and, with a clock, every pulse due by [upTo]. */
    fun place(upTo: Long, horizon: Long, queue: EventQueue) {
        while (pending.isNotEmpty() && pending[0].atFrame <= horizon) {
            val t = pending.removeAt(0)
            val micros = (MICROS_PER_MINUTE / t.bpm).roundToLong().coerceIn(1L, MAX_TEMPO_MICROS)
            val high = (micros shr (2 * Byte.SIZE_BITS)).toInt() and BYTE
            val middle = (micros shr Byte.SIZE_BITS).toInt() and BYTE
            queue.add(t.atFrame, 0, META, META_TEMPO, TEMPO_BYTES, high, middle, micros.toInt() and BYTE)
            if (clock) beats.change(t)
        }
        if (clock) beats.pulses(upTo) { queue.add(it, 0, TIMING_CLOCK) }
    }

    /** See [BeatClock.skipTo]. */
    fun skipTo(frame: Long) = beats.skipTo(frame)

    /** Drops the tempos to come and stops the clock until the next tempo. */
    fun end() {
        pending.clear()
        beats.stop()
    }

    private companion object {
        const val MICROS_PER_MINUTE = 60_000_000.0
        const val MAX_TEMPO_MICROS = 0xFFFFFFL
        const val META = 0xFF
        const val META_TEMPO = 0x51
        const val TEMPO_BYTES = 3
        const val BYTE = 0xFF
        const val TIMING_CLOCK = 0xF8
    }
}

/**
 * MIDI timing clock, 24 pulses a beat, aligned to the beat of the latest tempo: a pulse falls on each tempo's frame. A
 * tempo takes over at its frame, so the pulses before it keep the old rate.
 */
internal class BeatClock(private val sampleRate: Int) {
    private val changes = ArrayList<ControlEvent.SetTempo>()
    private var anchor: ControlEvent.SetTempo? = null
    private var pulse = 0L
    private var skipped = Long.MIN_VALUE

    /** A tempo placed in frame order: it takes over once the pulses reach its frame. */
    fun change(t: ControlEvent.SetTempo) {
        changes += t
    }

    /** Forgets the tempo in force and those to come, as when the genre changes: no pulse until the next tempo. */
    fun stop() {
        changes.clear()
        anchor = null
    }

    /** No pulse at or before [frame] is sent, as after a silence; the beat's phase is kept. */
    fun skipTo(frame: Long) {
        skipped = maxOf(skipped, frame)
    }

    /** Hands [emit] the frame of every pulse due by [upTo], in order. */
    fun pulses(upTo: Long, emit: (Long) -> Unit) {
        if (anchor == null) adopt(changes.firstOrNull() ?: return)
        var next = nextFrame()
        while (next <= upTo) {
            val change = changes.firstOrNull()
            if (change != null && change.atFrame <= next) {
                adopt(change)
            } else {
                if (next > skipped) emit(next)
                pulse++
            }
            next = nextFrame()
        }
    }

    private fun nextFrame(): Long {
        val a = checkNotNull(anchor)
        return a.atFrame + framesOf(a, pulse)
    }

    private fun adopt(t: ControlEvent.SetTempo) {
        changes.remove(t)
        anchor = t
        pulse = 0
    }

    private fun framesOf(t: ControlEvent.SetTempo, pulses: Long): Long =
        (pulses * sampleRate * SECONDS_PER_MINUTE / (t.bpm * PULSES_PER_BEAT)).roundToLong()

    private companion object {
        const val SECONDS_PER_MINUTE = 60.0
        const val PULSES_PER_BEAT = 24
    }
}
