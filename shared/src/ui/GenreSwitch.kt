package org.meshtastic.aether.ui

import kotlinx.coroutines.channels.Channel
import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.ComposerOptions
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.music.MusicSynth
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How long two genres sound together when the listener switches: long enough that nothing cuts. */
internal const val GENRE_FADE_SECONDS = 8.0

/** The frames [GenreFade] renders the outgoing synth in at a time, so any block size mixes without allocating. */
private const val FADE_CHUNK_FRAMES = 512

/**
 * The synths the render thread plays: [active] at full level once [fading], the genre being left, has faded out.
 * Published as one immutable value so the render thread never sees half a switch.
 */
internal class SynthPair(val active: MusicSynth, val fading: MusicSynth?)

/**
 * An equal-power cross-fade from [SynthPair.fading] to [SynthPair.active] over [fadeFrames], on the render thread
 * only. A new pair restarts the fade; [finished] names the pair whose fade has ended, for the composer thread to drop
 * the outgoing synth. Both synths write [channels] interleaved channels, and every channel takes the same gains.
 * Allocates nothing while rendering.
 */
internal class GenreFade(private val fadeFrames: Long, private val channels: Int = 2) {
    private val scratch = FloatArray(channels * FADE_CHUNK_FRAMES)
    private var pair: SynthPair? = null
    private var position = 0L

    /** The frames rendered or skipped so far: the engine's clock, which the composers schedule on. */
    private var frame = 0L
    private val stepSin = sin(PI / 2 / fadeFrames)
    private val stepCos = cos(PI / 2 / fadeFrames)

    /** The pair whose fade has run to its end; written by the render thread, read by the composer thread. */
    @Volatile
    var finished: SynthPair? = null
        private set

    /** Renders [frames] of [current] into [out]: the active synth, plus the fading one while its fade lasts. */
    fun render(current: SynthPair, out: FloatArray, frames: Int) {
        follow(current)
        frame += frames
        current.active.render(out, frames)
        val fading = current.fading ?: return
        if (position >= fadeFrames) return
        var done = 0
        while (done < frames) {
            val n = minOf(FADE_CHUNK_FRAMES, frames - done)
            fading.render(scratch, n)
            mixChunk(out, done, n)
            position += n
            done += n
        }
        if (position >= fadeFrames) finished = current
    }

    /** Lets [frames] pass unheard, as while the engine renders silence: the synths keep time and a fade still ends. */
    fun skip(current: SynthPair, frames: Int) {
        follow(current)
        frame += frames
        current.active.skip(frames.toLong())
        if (current.fading == null || position >= fadeFrames) return
        current.fading.skip(frames.toLong())
        position += frames
        if (position >= fadeFrames) finished = current
    }

    /**
     * A synth counts time in the frames it has rendered, from zero, and the composers schedule on the engine's frame,
     * so a synth that joins mid-session first skips to the engine's frame or its notes would wait a whole session.
     */
    private fun follow(current: SynthPair) {
        if (current !== pair) {
            if (current.active !== pair?.active) current.active.skip(frame)
            pair = current
            position = 0L
        }
    }

    /**
     * The gains are the sine and cosine of the fade's quarter turn, stepped one sample at a time by a rotation from
     * their exact values at the chunk's start, so no sample calls a trig function and the error cannot build up.
     */
    private fun mixChunk(out: FloatArray, offset: Int, n: Int) {
        val angle = progress(position) * PI / 2
        var gIn = sin(angle)
        var gOut = cos(angle)
        for (i in 0 until n) {
            val o = channels * (offset + i)
            val s = channels * i
            val a: Float
            val b: Float
            if (position + i >= fadeFrames) {
                a = 1f
                b = 0f
            } else {
                a = gIn.toFloat()
                b = gOut.toFloat()
            }
            for (c in 0 until channels) out[o + c] = out[o + c] * a + scratch[s + c] * b
            val nextIn = gIn * stepCos + gOut * stepSin
            gOut = gOut * stepCos - gIn * stepSin
            gIn = nextIn
        }
    }

    private fun progress(frame: Long): Double = (frame.toDouble() / fadeFrames).coerceIn(0.0, 1.0)
}

/**
 * The genre an engine plays and the one it is leaving: their composers and synths, the fade between them and what a
 * new composer must be told of the mesh. The composer thread switches and steps it, the render thread renders it, and
 * the main thread reads [composer] for a packet's due frame.
 */
internal class GenreDeck(
    start: MusicGenre,
    private val seed: Long,
    private val sampleRate: Int,
    private val options: ComposerOptions,
    /** The speakers every synth this deck makes writes, so two genres cross-fading share one output. */
    private val layout: ChannelLayout = ChannelLayout.Stereo,
) {
    /** The genre playing, or fading in. */
    @Volatile
    var genre: MusicGenre = start
        private set

    @Volatile
    var composer: MusicComposer = start.createComposer(seed, sampleRate, options)
        private set

    /** The composer of the genre being left while it fades; composer thread only. */
    private var leaving: MusicComposer? = null

    @Volatile
    private var synths = SynthPair(start.createSynth(sampleRate, layout), null)
    private val fade = GenreFade((GENRE_FADE_SECONDS * sampleRate).toLong(), layout.channels)
    private val requests = Channel<MusicGenre>(Channel.CONFLATED)
    private val recall = MeshRecall()

    /** The headphone mix, on both synths during a fade and on a new synth from its start. */
    @Volatile
    var headphones: Boolean = false
        set(v) {
            field = v
            val pair = synths
            pair.active.headphones = v
            pair.fading?.headphones = v
        }

    /** Any thread: asks for [next] at the composer's next [step]; only the latest request counts. */
    fun request(next: MusicGenre) {
        requests.trySend(next)
    }

    /** Composer thread: both composers hear [e] during a fade, and the recall keeps what a new one must know. */
    fun onEvent(e: MeshEvent) {
        composer.onEvent(e)
        leaving?.onEvent(e)
        recall.onEvent(e)
    }

    /**
     * Composer thread, once a tick before the composers advance: drops the genre left behind once its fade has ended,
     * then starts a requested switch, which waits while a fade is running.
     */
    fun step(nowMillis: Long) {
        val pair = synths
        if (pair.fading != null && fade.finished === pair) {
            synths = SynthPair(pair.active, null)
            leaving = null
            Log.i(TAG, "genre fade to ${genre.id} done")
        }
        if (leaving != null) return
        val next = requests.tryReceive().getOrNull() ?: return
        if (next.id != genre.id) start(next, nowMillis)
    }

    /** Composer thread: the leaving genre's notes for the window, or null when no fade is running. */
    fun advanceLeaving(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput? =
        leaving?.advance(nowFrame, lookaheadFrames, moment)

    /** Composer thread: each genre's notes onto its own synth. */
    fun schedule(out: ComposerOutput, leavingOut: ComposerOutput?) {
        val pair = synths
        pair.active.schedule(out)
        if (leavingOut != null) pair.fading?.schedule(leavingOut)
    }

    /** Render thread: the active synth, cross-faded with the leaving one while it fades. */
    fun render(out: FloatArray, frames: Int) = fade.render(synths, out, frames)

    /** Render thread: lets [frames] pass in silence, so a fade still ends. */
    fun skip(frames: Int) = fade.skip(synths, frames)

    private fun start(next: MusicGenre, nowMillis: Long) {
        val incoming = next.createComposer(seed, sampleRate, options)
        incoming.origin = composer.origin
        recall.replayInto(incoming, nowMillis)
        val synth = next.createSynth(sampleRate, layout).also { it.headphones = headphones }
        Log.i(TAG, "genre ${genre.id} -> ${next.id}")
        leaving = composer
        composer = incoming
        genre = next
        synths = SynthPair(synth, synths.active)
    }

    private companion object {
        const val TAG = "engine"
    }
}

/**
 * What a composer starting mid-session needs to know of the mesh so far: our own node, every node still known and
 * its neighbors, and the connection state. Composer thread only.
 */
internal class MeshRecall {
    private var self: MeshEvent.Self? = null
    private val nodes = LinkedHashMap<Long, MeshEvent.NodeSeen>()
    private val neighbors = LinkedHashMap<Long, MeshEvent.Neighbors>()
    private var connection: MeshEvent.Connection? = null

    fun onEvent(e: MeshEvent) {
        when (e) {
            is MeshEvent.Self -> self = e

            is MeshEvent.NodeSeen -> nodes[e.node] = e

            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                neighbors.remove(e.node)
            }

            is MeshEvent.Neighbors -> neighbors[e.node] = e

            is MeshEvent.Connection -> connection = e

            else -> Unit
        }
    }

    /**
     * Tells [composer] what is known, as a warm-up so it greets no one: nodes arrive as already seen this session,
     * then the connection state in force follows.
     */
    fun replayInto(composer: MusicComposer, atMillis: Long) {
        composer.onEvent(MeshEvent.Connection(ConnectionState.WarmingUp, atMillis))
        self?.let(composer::onEvent)
        for (n in nodes.values) composer.onEvent(n.copy(firstThisSession = false))
        for (n in neighbors.values) composer.onEvent(n)
        val state = connection?.state ?: ConnectionState.Connecting
        if (state != ConnectionState.WarmingUp) composer.onEvent(MeshEvent.Connection(state, atMillis))
    }
}
