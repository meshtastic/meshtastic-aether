package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice

/** The clock, event and drive helpers the composer tests share. */
abstract class ComposerTestBase {
    protected val sr = 48_000
    protected val t0 = 1_800_000_000_000L
    protected val lookahead = sr / 2L
    protected val step = sr / 4L

    protected fun moment(frame: Long, day: Int = 3, minute: Int = 600) =
        LocalMoment(day, minute, t0 + frame * 1000 / sr)

    protected fun heard(
        node: Long,
        kind: PacketKind = PacketKind.Position,
        atMs: Long = t0,
        snr: Float? = null,
        hops: Int? = null,
    ) = MeshEvent.PacketHeard(node, kind, snr, null, hops, false, atMs)

    protected class Run(
        val notes: MutableList<NoteEvent> = ArrayList(),
        val controls: MutableList<ControlEvent> = ArrayList(),
    )

    protected fun Composer.drive(from: Long, seconds: Int, base: Run = Run(), minute: Int = 600): Run {
        var f = from
        val end = from + seconds.toLong() * sr
        while (f < end) {
            val out = advance(f, lookahead, moment(f, minute = minute))
            base.notes += out.notes
            base.controls += out.controls
            f += step
        }
        return base
    }

    protected val ornamentVoices = setOf(Voice.Bell, Voice.Mallet, Voice.Pluck, Voice.Breath)

    protected val bedVoices = setOf(Voice.Drone, Voice.Pad, Voice.Shimmer)

    protected fun maxSounding(notes: List<NoteEvent>): Int {
        val edges = notes.flatMap { listOf(it.atFrame to 1, it.atFrame + it.durationFrames to -1) }
            .sortedWith(compareBy({ it.first }, { it.second }))
        var n = 0
        var best = 0
        for ((_, d) in edges) {
            n += d
            if (n > best) best = n
        }
        return best
    }
}
