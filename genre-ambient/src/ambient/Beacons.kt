package org.meshtastic.aether.ambient
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.Chord
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Voice

private const val MAX_ECHOES = 4
private const val MIN_PERIOD_SECONDS = 20.0
private const val MAX_PERIOD_SECONDS = 3.5 * 3600
private const val ECHO_VELOCITY = 0.12f
private const val ECHO_SECONDS = 3.2
private const val ECHO_SEND = Score.LOOP_SEND
private const val MACHINE_LIFT = 0.6

private const val RETURN_STEP_SECONDS = 0.7
private const val RETURN_SECONDS = 2.5
private const val RETURN_VELOCITY = 0.25f
private const val RETURN_SEND = 0.8f
private const val RETURN_BRIGHTNESS = 0.3f

/**
 * The mesh's own polyrhythm. A node that beacons on a steady period (see `NodeRhythm`) gets a soft echo of its
 * motif's first note half a period after each beat of that clock, so its period is felt twice; its other packets
 * leave the echo alone, at most [MAX_ECHOES] wait at once, one per node, and a node that never beacons is never
 * echoed. A beaconing node heard again after a long silence (`RETURN_AFTER` periods) plays a rise that lands on its
 * own pitch, the mirror of the farewell's fall.
 */
internal class Beacons(
    private val score: Score,
    private val nodes: NodeRegistry,
    private val motifs: MotifMemory,
    private val voiceOf: (Long) -> Voice,
) {
    private class Echo(val node: Long, val dueMillis: Long)

    private val pending = ArrayList<Echo>()
    private val returned = ArrayList<Long>()

    /** [e] arrived; [period] is its beacon clock's period in seconds, or 0 when it is not a beat of one. */
    fun heard(e: MeshEvent.PacketHeard, period: Double) {
        if (period <= 0.0) {
            if (score.mood.rhythm.periodSeconds(e.from) <= 0.0) forget(e.from)
            return
        }
        forget(e.from)
        if (period < MIN_PERIOD_SECONDS || period > MAX_PERIOD_SECONDS || pending.size >= MAX_ECHOES) return
        pending += Echo(e.from, e.atMillis + (period * HALF_MS).toLong())
    }

    fun forget(node: Long) {
        pending.removeAll { it.node == node }
    }

    fun run(nowFrame: Long, moment: LocalMoment) {
        for (id in returned) resolve(id, nowFrame)
        returned.clear()
        val ms = moment.epochMillis
        val it = pending.iterator()
        while (it.hasNext()) {
            val echo = it.next()
            if (echo.dueMillis > ms) continue
            it.remove()
            if (score.bedVisible(nowFrame)) play(echo.node, nowFrame, ms)
        }
    }

    private fun play(id: Long, at: Long, ms: Long) {
        val view = score.mood.rhythm
        val machine = score.mood.scheduled * score.mood.scheduledConfidence
        val velocity = ECHO_VELOCITY * view.fade(id, ms).toFloat() * (1f + MACHINE_LIFT.toFloat() * machine.toFloat())
        val motif = motifs.current(id)
        score.emit(
            NoteEvent(
                at, voiceOf(id), Ornaments.pitchHz(motif.roles[0], Ornaments.band(id), score.chord, score.keyHz),
                velocity, nodes.panOf(id), ECHO_SEND, score.sec(ECHO_SECONDS), Score.MEMORY_BRIGHTNESS, id,
                nodes.azimuthOf(id),
            ),
        )
    }

    /** [id] came back after a long silence; it resolves at the next [run]. */
    fun returned(id: Long) {
        if (returned.size < MAX_ECHOES) returned += id
    }

    /** A chord tone below [id]'s pitch rises onto it. */
    private fun resolve(id: Long, nowFrame: Long) {
        if (!score.bedVisible(nowFrame)) return
        val chord = score.chord
        val high = Ornaments.pitchHz(id, chord, score.keyHz)
        val below = (Ornaments.role(id) - 1).mod(Chord.ROLES)
        var low = Ornaments.pitchHz(below, Ornaments.band(id), chord, score.keyHz)
        while (low >= high) low /= 2
        val pan = nodes.panOf(id)
        val azimuth = nodes.azimuthOf(id)
        val duration = score.sec(RETURN_SECONDS)
        score.emit(
            NoteEvent(
                nowFrame, Voice.Bell, low, RETURN_VELOCITY, pan, RETURN_SEND, duration, RETURN_BRIGHTNESS, id, azimuth,
            ),
        )
        score.emit(
            NoteEvent(
                nowFrame + score.sec(RETURN_STEP_SECONDS), Voice.Bell, high, RETURN_VELOCITY, pan, RETURN_SEND,
                duration, RETURN_BRIGHTNESS, id, azimuth,
            ),
        )
    }

    private companion object {
        const val HALF_MS = 500.0
    }
}
