package org.meshtastic.aether.mood

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import kotlin.test.Test
import kotlin.test.assertEquals

class MeshMoodRhythmTest {
    private val a = 0x1000_000AL
    private val b = 0x2000_000BL

    private fun heard(from: Long, at: Long, hops: Int?, relay: Int?) =
        MeshEvent.PacketHeard(from, PacketKind.Position, null, null, hops, false, at, relayByte = relay)

    // Firmware stamps a packet heard at hop 0 with its origin's own low byte.
    @Test
    fun `packets heard straight from their origin are not relays and one relayer is a third of a backbone`() {
        val direct = MeshMood()
        for (i in 0L until 30) {
            direct.onEvent(heard(a, i * 1000, 0, 0x0B))
            direct.onEvent(heard(b, i * 1000, null, 0x0B))
        }
        assertEquals(0.0, direct.advance(31_000).backbone)

        val relayed = MeshMood()
        relayed.onEvent(heard(b, 0, 0, 0x0B))
        for (i in 1L..30) relayed.onEvent(heard(a, i * 1000, 1, 0x0B))
        val s = relayed.advance(31_000)
        assertEquals(1.0 / 3, s.backbone, 1e-9)
        assertEquals(1.0, s.params.rhythm.relayShare(b), 1e-9)
    }

    // The picture reads the values on another thread, so they must not follow the mood once handed out.
    @Test
    fun `the fade handed to the picture stays as it was when the node is heard again`() {
        val m = MeshMood()
        var t = 0L
        repeat(6) {
            m.onEvent(heard(a, t, null, null))
            t += 900_000L
        }
        val late = t - 900_000L + 2_700_000L
        val before = m.advance(late).params.rhythm
        assertEquals(OVERDUE_FADE_FLOOR, before.fade(a), 1e-9)
        m.onEvent(heard(a, late + 1000, null, null))
        val after = m.advance(late + 2000).params.rhythm
        assertEquals(OVERDUE_FADE_FLOOR, before.fade(a), 1e-9)
        assertEquals(1.0, after.fade(a))
    }
}
