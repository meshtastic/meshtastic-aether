package org.meshtastic.aether.music

import kotlin.test.Test
import kotlin.test.assertEquals

class NodeTimbreTest {
    @Test
    fun `roles map to their kinds whatever the case and unknown roles are clients`() {
        assertEquals(NodeKind.Router, NodeTimbre.kindOf("router_late"))
        assertEquals(NodeKind.Repeater, NodeTimbre.kindOf("REPEATER"))
        assertEquals(NodeKind.Tracker, NodeTimbre.kindOf(" tak "))
        assertEquals(NodeKind.Sensor, NodeTimbre.kindOf("SENSOR"))
        assertEquals(NodeKind.Base, NodeTimbre.kindOf("client_base"))
        assertEquals(NodeKind.Client, NodeTimbre.kindOf(null))
        assertEquals(NodeKind.Client, NodeTimbre.kindOf("CLIENT_MUTE"))
    }

    @Test
    fun `the same hardware picks the same member and no hardware falls back to the node`() {
        val family = listOf("a", "b", "c", "d", "e")
        assertEquals(NodeTimbre.pick(family, "HELTEC_V3", 1L), NodeTimbre.pick(family, "heltec_v3", 99L))
        assertEquals(NodeTimbre.pick(family, null, 5L), NodeTimbre.pick(family, "UNSET", 5L))
    }
}
