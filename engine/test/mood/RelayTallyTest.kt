package org.meshtastic.aether.mood

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RelayTallyTest {
    private val a = 0x1000_000AL
    private val b = 0x2000_000BL
    private val c = 0x3000_000CL
    private val known = listOf(a, b, c)

    private fun RelayTally.relay(byte: Int, count: Int, at: Long) = repeat(count) { onRelay(byte, at) }

    @Test
    fun `relayers split 70 18 and 12 percent are named with those shares and the backbone is full`() {
        val t = RelayTally()
        t.relay(0x0A, 70, 0)
        t.relay(0x0B, 18, 0)
        t.relay(0x0C, 12, 0)
        t.refresh(0, known)
        assertEquals(0.70, t.share(a), 1e-9)
        assertEquals(0.18, t.share(b), 1e-9)
        assertEquals(0.12, t.share(c), 1e-9)
        assertEquals(1.0, t.backbone, 1e-9)
    }

    @Test
    fun `a lone relayer at 98 percent gives a third of a backbone not a full one`() {
        val t = RelayTally()
        t.relay(0x0A, 98, 0)
        t.relay(0x0B, 2, 0)
        t.refresh(0, known)
        assertEquals(1.0 / 3, t.backbone, 1e-9)
    }

    @Test
    fun `a relay byte shared by two known nodes names neither`() {
        val t = RelayTally()
        t.relay(0x0A, 50, 0)
        t.refresh(0, known + 0x4000_000AL)
        assertEquals(0.0, t.share(a))
        assertEquals(0.0, t.share(0x4000_000AL))
    }

    @Test
    fun `relays older than 45 minutes leave the tally`() {
        val t = RelayTally()
        t.relay(0x0A, 50, 0)
        t.refresh(40 * MINUTE, known)
        assertEquals(1.0, t.share(a), 1e-9)
        t.refresh(50 * MINUTE, known)
        assertEquals(0, t.relayed)
        assertEquals(0.0, t.share(a))
    }

    @Test
    fun `a burst that takes first place for five minutes does not change the leader but ten minutes does`() {
        val t = RelayTally()
        t.relay(0x0A, 30, 0)
        t.refresh(0, known)
        t.refresh(10 * MINUTE, known)
        assertEquals(0, t.leaderChanges)
        t.relay(0x0B, 40, 11 * MINUTE)
        t.refresh(11 * MINUTE, known)
        t.refresh(16 * MINUTE, known)
        t.relay(0x0A, 60, 17 * MINUTE)
        t.refresh(17 * MINUTE, known)
        t.refresh(30 * MINUTE, known)
        assertEquals(0, t.leaderChanges)
        t.relay(0x0B, 200, 31 * MINUTE)
        t.refresh(31 * MINUTE, known)
        t.refresh(41 * MINUTE, known)
        assertEquals(1, t.leaderChanges)
        assertTrue(t.share(b) > t.share(a))
    }
}
