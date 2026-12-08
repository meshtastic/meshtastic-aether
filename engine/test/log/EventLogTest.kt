package org.meshtastic.aether.log

import org.meshtastic.aether.mesh.ConnectionState
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EventLogTest {
    private val saved = Log.sinks
    private val savedLevel = Log.minLevel

    @AfterTest
    fun restore() {
        Log.sinks = saved
        Log.minLevel = savedLevel
    }

    // Meshtastic writes a node number as ! and eight lowercase hex digits, the form the apps and the CLI show.
    @Test
    fun `a node number reads as the bang hex id the apps show`() {
        assertEquals("!00000001", nodeId(1))
        assertEquals("!deadbeef", nodeId(0xDEADBEEFL))
        assertEquals("!ffffffff", nodeId(-1))
    }

    // Regression: a shared bug-report log carried a node's long name and its coordinates.
    @Test
    fun `a node line says whether it is named and placed but never the name or position`() {
        val line = describeEvent(
            MeshEvent.NodeSeen(0x1234L, "Alice's Base", GeoPoint(41.8781, -87.6298), true, 0L, role = "ROUTER"),
        )
        assertFalse("Alice" in line)
        assertFalse("41.8" in line)
        assertFalse("87.6" in line)
        assertTrue("!00001234" in line && "role=ROUTER" in line && "named=true" in line && "placed=true" in line)
    }

    // hopsTaken == null means unknown distance, not direct, so the log must not print it as 0.
    @Test
    fun `a packet line names kind sender and signal and marks unknowns`() {
        val line = describeEvent(MeshEvent.PacketHeard(0xABCL, PacketKind.Text, null, -90, null, true, 0L))
        assertEquals("heard Text from !00000abc hops=? snr=? rssi=-90 mqtt", line)
        assertEquals("link Lost", describeEvent(MeshEvent.Connection(ConnectionState.Lost, 0L)))
    }

    // Regression: building a debug line for every packet at the default level allocates on each one for nothing.
    @Test
    fun `a lazy debug line is not built below the minimum level`() {
        val seen = mutableListOf<String>()
        Log.sinks = listOf(LogSink { _, line -> seen += line })
        var built = 0
        Log.minLevel = Level.Info
        Log.d("t") { "x".also { built++ } }
        assertEquals(0, built)
        Log.minLevel = Level.Debug
        Log.d("t") { "x".also { built++ } }
        assertEquals(1, built)
        assertEquals(1, seen.size)
    }

    @Test
    fun `level names read in any case and anything else is none`() {
        assertEquals(Level.Debug, parseLevel("DEBUG"))
        assertEquals(Level.Warn, parseLevel(" warn "))
        assertEquals(null, parseLevel("verbose"))
    }
}
