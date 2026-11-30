package org.meshtastic.aether.tools

import org.meshtastic.aether.music.MusicGenre

private const val STREAM_CHANNELS = 2
private const val STREAM_BLOCK = 512
private const val STREAM_LOOKAHEAD = 12_000L
private const val STREAM_MILLIS_PER_SECOND = 1000L

/**
 * Renders [spec]'s genre on its simulated mesh for its length, handing each block of interleaved stereo to [onBlock];
 * [spec]'s output path is not used. Returns the count of mesh events and notes.
 */
internal fun renderStream(spec: Command.Render, onBlock: (buf: FloatArray, frames: Int) -> Unit): Pair<Int, Long> {
    val frames = (spec.hours * SECONDS_PER_HOUR * RENDER_SAMPLE_RATE).toLong()
    val startEpochMs = spec.startEpochMs
    val durationMs = frames * STREAM_MILLIS_PER_SECOND / RENDER_SAMPLE_RATE
    val events = generateEvents(spec.density.nodes, spec.density.speed, spec.seed, durationMs, startEpochMs)
    val composer = spec.genre.createComposer(spec.seed, RENDER_SAMPLE_RATE).also { it.pins = spec.pins }
    val synth = spec.genre.createSynth(RENDER_SAMPLE_RATE, spec.layout)
    val buf = FloatArray(STREAM_BLOCK * spec.layout.channels)
    var next = 0
    var notes = 0L
    var done = 0L
    while (done < frames) {
        val n = minOf(STREAM_BLOCK.toLong(), frames - done).toInt()
        val epoch = startEpochMs + done * STREAM_MILLIS_PER_SECOND / RENDER_SAMPLE_RATE
        while (next < events.size && events[next].atMillis <= epoch) composer.onEvent(events[next++])
        val out = composer.advance(done, STREAM_LOOKAHEAD, momentAt(epoch))
        notes += out.notes.size
        synth.schedule(out)
        synth.render(buf, n)
        onBlock(buf, n)
        done += n
    }
    return events.size to notes
}

/** Integrated loudness in LUFS and true peak in dBTP of one render. */
class LoudnessReading(val integratedLufs: Double, val truePeakDbtp: Double)

/** Renders [seconds] of [genre] on a [density] mesh in memory and measures it, as docs/tools.md, Loudness describes. */
fun measureLoudness(
    genre: MusicGenre,
    density: Density,
    seconds: Int,
    seed: Long = 1L,
    startEpochMs: Long = START_EPOCH_MS,
): LoudnessReading {
    val k = KWeighting(RENDER_SAMPLE_RATE)
    val tp = TruePeak()
    val spec = Command.Render(density, seconds / SECONDS_PER_HOUR, out = "", seed, startEpochMs, genre)
    renderStream(spec) { buf, n ->
        for (i in 0 until n) {
            val l = buf[STREAM_CHANNELS * i].toDouble()
            val r = buf[STREAM_CHANNELS * i + 1].toDouble()
            k.push(l, r)
            tp.push(l, r)
        }
    }
    return LoudnessReading(integratedLoudness(k.subBlocks), tp.dbtp)
}
