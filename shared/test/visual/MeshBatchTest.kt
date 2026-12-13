package org.meshtastic.aether.visual

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshBatchTest {
    // The outer loop is the last quarter of the vertices; its edge midpoint shows how far the polygon cuts inside the
    // circle, which the renderer holds to 0.25 px.
    @Test
    fun `a large ring is round to a quarter pixel`() {
        val batch = MeshBatch()
        batch.begin()
        batch.addRing(0f, 0f, 200f, 2f, WHITE)
        batch.finish()
        val c = batch.chunk(0)
        val sides = c.vertexCount / 4
        val first = 3 * sides
        val outer = hypot(c.positions[2 * first], c.positions[2 * first + 1])
        val mx = (c.positions[2 * first] + c.positions[2 * (first + 1)]) / 2
        val my = (c.positions[2 * first + 1] + c.positions[2 * (first + 1) + 1]) / 2
        val sag = outer - hypot(mx, my)
        assertTrue(sag <= 0.25f, "edge midpoint ${sag}px inside the circle")
    }

    @Test
    fun `empty batch stays empty after begin and finish`() {
        val batch = MeshBatch()
        batch.begin()
        batch.finish()
        assertTrue(batch.isEmpty())
    }

    @Test
    fun `degenerate and clear primitives add nothing`() {
        val batch = MeshBatch()
        batch.begin()
        batch.addLine(10f, 10f, 10f, 10f, 2f, WHITE)
        batch.addLine(0f, 0f, 10f, 0f, 0f, WHITE)
        batch.addLine(0f, 0f, 10f, 0f, 2f, CLEAR)
        batch.addDisc(10f, 10f, 0f, WHITE)
        batch.addDisc(10f, 10f, 5f, CLEAR)
        batch.addRing(10f, 10f, 0f, 2f, WHITE)
        batch.addRing(10f, 10f, 10f, 0f, WHITE)
        batch.addRing(10f, 10f, 10f, 2f, CLEAR)
        batch.finish()
        assertTrue(batch.isEmpty())
    }

    @Test
    fun `lines discs and rings emit valid triangles with index array a multiple of three`() {
        val batch = MeshBatch()
        batch.begin()
        batch.addLine(0f, 0f, 20f, 0f, 0.5f, WHITE)
        batch.addLine(0f, 5f, 20f, 5f, 3f, WHITE)
        batch.addDisc(10f, 10f, 0.4f, WHITE)
        batch.addDisc(30f, 30f, 12f, WHITE)
        batch.addRing(50f, 50f, 8f, 0.5f, WHITE)
        batch.addRing(50f, 50f, 30f, 2.5f, WHITE)
        batch.addRing(50f, 50f, 60f, 2.5f, WHITE)
        batch.finish()

        assertFalse(batch.isEmpty())
        assertEquals(1, batch.chunkCount)
        val c = batch.chunk(0)
        assertTrue(c.indexCount > 0)
        assertEquals(0, c.indexCount % 3)
        assertEquals(0, c.indices.size % 3)
        assertEquals(c.colors.size * 2, c.positions.size)
        for (i in 0 until c.indexCount) {
            val idx = c.indices[i].toInt() and 0xFFFF
            assertTrue(idx < c.vertexCount, "index $idx out of bounds for ${c.vertexCount}")
        }
    }

    @Test
    fun `finish zeroes leftover indices from a fuller frame`() {
        val batch = MeshBatch()
        batch.begin()
        repeat(20) { i -> batch.addLine(0f, i.toFloat(), 10f, i.toFloat(), 2f, WHITE) }
        batch.finish()
        val fullerCount = batch.chunk(0).indexCount

        batch.begin()
        batch.addLine(0f, 0f, 10f, 0f, 2f, WHITE)
        batch.finish()
        val c = batch.chunk(0)
        assertTrue(c.indexCount < fullerCount)
        for (i in c.indexCount until fullerCount) {
            assertEquals(0, c.indices[i].toInt(), "leftover index at $i was not zeroed")
        }
    }

    @Test
    fun `adding past max vertices opens another chunk within sixteen bit indices`() {
        val batch = MeshBatch()
        batch.begin()
        repeat(9000) { i -> batch.addLine(0f, i.toFloat(), 10f, i.toFloat(), 2f, WHITE) }
        batch.finish()

        assertTrue(batch.chunkCount >= 2, "expected multiple chunks, got ${batch.chunkCount}")
        for (k in 0 until batch.chunkCount) {
            val c = batch.chunk(k)
            assertTrue(c.vertexCount <= MeshBatch.MAX_VERTICES)
            assertEquals(0, c.indexCount % 3)
            assertEquals(0, c.indices.size % 3)
        }
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val CLEAR = 0x00FFFFFF
    }
}
