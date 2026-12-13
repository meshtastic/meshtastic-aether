package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The mesh's rhythm in the ambient piece; expected values are the design's constants. */
class ComposerRhythmTest {
    private val sr = 48_000
    private val t0 = 1_800_000_000_000L
    private val step = 5L * sr

    private fun moment(frame: Long) = LocalMoment(3, 600, t0 + frame * 1000 / sr)

    private fun heard(node: Long, atSec: Long, relay: Int? = null, kind: PacketKind = PacketKind.Position) =
        MeshEvent.PacketHeard(node, kind, null, null, relay?.let { 1 }, false, t0 + atSec * 1000, relayByte = relay)

    /** Plays [events] (by their time) and every advance up to [endSec]; returns the notes. */
    private fun play(
        c: Composer,
        events: List<MeshEvent>,
        endSec: Long,
        chordChanges: MutableList<Long>? = null,
    ): List<NoteEvent> {
        val notes = ArrayList<NoteEvent>()
        var next = 0
        var f = 0L
        while (f <= endSec * sr) {
            while (next < events.size && t0 + f * 1000 / sr >= events[next].atMillis) c.onEvent(events[next++])
            val before = c.chord
            notes += c.advance(f, sr.toLong(), moment(f)).notes
            if (c.chord !== before) chordChanges?.add(f / sr)
            f += step
        }
        return notes
    }

    private fun beats(node: Long, vararg atSec: Long) = atSec.map { heard(node, it) }

    private fun composer() = malletComposer(1L, sr, pinFormFull = true)

    @Test
    fun `a beaconing node gets a soft echo half a period after its packet and an irregular one gets none`() {
        val regular = beats(1L, 0, 900, 1800, 2700, 3600)
        val mixed = beats(2L, 0, 60, 960, 1022, 1900, 1958, 2860, 2925, 3800)
        val chatter = listOf(700L, 1300, 3000, 3700).map { heard(1L, it, kind = PacketKind.Telemetry) }
        val notes = play(composer(), (regular + mixed + chatter).sortedBy { it.atMillis }, 4300)
        val echoes = notes.filter { it.velocity == 0.12f }
        assertEquals(listOf(1L), echoes.map { it.node }.distinct())
        val due = 4050L * sr
        assertTrue(echoes.all { it.atFrame in due..due + step + sr * 4 }, "echoes at ${echoes.map { it.atFrame / sr }}")
    }

    @Test
    fun `a beaconing node back after three silent periods plays two bells that rise onto its pitch and not before`() {
        val seen = beats(1L, 0, 900, 1800, 2700, 3600)
        val back = 3600L + 2700
        val notes = play(composer(), seen + heard(1L, back), back + 30)
        val bells = notes.filter { it.voice == Voice.Bell && it.node == 1L }.sortedBy { it.atFrame }
        assertEquals(2, bells.size)
        assertTrue(bells.all { it.atFrame >= back * sr })
        assertTrue(bells[1].pitchHz > bells[0].pitchHz)
        assertEquals((0.7 * sr).toLong(), bells[1].atFrame - bells[0].atFrame)
    }

    @Test
    fun `the drone strikes at 0 point 7 without relays and 0 point 945 once three relayers each carry a third`() {
        val quiet = (0L until 30).map { heard(it % 3 + 1, it) }
        val relayed = (0L until 30).map { heard(it % 3 + 1, it, relay = ((it + 1) % 3 + 1).toInt()) }
        fun drone(events: List<MeshEvent.PacketHeard>) =
            play(composer(), events, 70).filter { it.voice == Voice.Drone }.map { it.velocity }
        assertTrue(drone(quiet).isNotEmpty() && drone(quiet).all { it == 0.7f })
        assertEquals(0.945f, drone(relayed).last(), 1e-4f)
    }

    @Test
    fun `a new leading relayer that holds ten minutes moves the chord and one relayer throughout does not`() {
        fun changes(second: Int): List<Long> {
            val events = (0L until 2520 step 5).filter { it >= 1200 || it % 10 == 0L }
                .map { heard(3L, it, relay = if (it < 1200) 1 else second) }
            val out = ArrayList<Long>()
            play(composer(), beats(1L, 0) + beats(2L, 0) + events, 2520, out)
            return out
        }
        val same = changes(1)
        val moved = changes(2)
        assertEquals(same.filter { it < 2400 }, moved.filter { it < 2400 }, "same $same moved $moved")
        val forced = moved.first { it >= 2400 }
        assertTrue(forced <= 2480 && forced !in same, "same $same moved $moved")
    }

    @Test
    fun `a beaconing node three periods silent hums and loops at 0 point 35 and an irregular one in full`() {
        fun quiet(vararg atSec: Long): List<NoteEvent> {
            val seen = MeshEvent.NodeSeen(1L, null, null, true, t0)
            return play(composer(), listOf(seen) + beats(1L, *atSec), 400).filter { it.node == 1L }
        }
        val beacon = quiet(0, 30, 60, 90, 120)
        val irregular = quiet(0, 12, 50, 61, 120)
        fun hum(notes: List<NoteEvent>) = notes.filter { it.voice == Voice.Pad && it.atFrame >= 215L * sr }
        fun loops(notes: List<NoteEvent>) =
            notes.filter { it.voice == Voice.Mallet && it.atFrame >= 215L * sr }.map { it.velocity }.distinct()
        assertTrue(hum(beacon).isNotEmpty())
        assertEquals(hum(irregular).map { it.atFrame }, hum(beacon).map { it.atFrame })
        hum(beacon).zip(hum(irregular)).forEach { (b, i) -> assertEquals(0.35f * i.velocity, b.velocity, 1e-5f) }
        assertEquals(listOf(0.15f), loops(irregular))
        assertEquals(0.0525f, loops(beacon).single(), 1e-5f)
    }
}
