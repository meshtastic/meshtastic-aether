package org.meshtastic.aether

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.LocalMoment
import kotlin.test.Test
import kotlin.test.assertTrue

class GenresLimitTest {
    private val sr = 48_000
    private val t0 = 1_800_000_000_000L

    /** The notes [node] gets in two minutes of [genre] while it sends a text every two seconds. */
    private fun notesFor(genreIndex: Int, node: Long, limited: Boolean): Int {
        val c = Genres.all[genreIndex].createComposer(5L, sr)
        var notes = 0
        var frame = 0L
        val step = sr / 4L
        var nextMs = t0 + 10_000
        while (frame < 120L * sr) {
            val ms = t0 + frame * 1000 / sr
            while (nextMs <= ms) {
                c.onEvent(MeshEvent.PacketHeard(node, PacketKind.Text, 3f, -90, 1, true, nextMs, limited = limited))
                nextMs += 2_000
            }
            notes += c.advance(frame, sr / 2L, LocalMoment(3, 600, ms)).notes.count { it.node == node }
            frame += step
        }
        return notes
    }

    // Regression: the rate limit held a flooding node back in one genre while the others still played it.
    // A limited sender is still alive, so ambient's memory loops may recall it now and then; its packets play nothing.
    @Test
    fun `every genre holds back nearly every note of a limited sender`() {
        for (i in Genres.all.indices) {
            val id = Genres.all[i].id
            val heard = notesFor(i, 7L, limited = false)
            val held = notesFor(i, 7L, limited = true)
            assertTrue(heard > 0, "$id never played the sender at all")
            assertTrue(held * 20 < heard, "$id played a limited sender $held times against $heard")
        }
    }
}
