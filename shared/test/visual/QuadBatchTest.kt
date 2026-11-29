package org.meshtastic.aether.visual

import kotlin.test.Test
import kotlin.test.assertEquals

class QuadBatchTest {
    @Test
    fun `indices restart every chunk so a chunk draws from its own first vertex`() {
        val batch = QuadBatch(64f)
        batch.begin()
        repeat(QuadBatch.CHUNK + 1) { batch.add(0f, 0f, 1f, 0) }
        val at = QuadBatch.CHUNK * QuadBatch.INDICES_PER_QUAD
        assertEquals(listOf<Short>(0, 1, 2, 0, 2, 3), batch.indices.copyOfRange(at, at + 6).toList())
        assertEquals(listOf<Short>(4, 5, 6, 4, 6, 7), batch.indices.copyOfRange(6, 12).toList())
    }

    @Test
    fun `a square covers the radius around its centre and samples the whole texture`() {
        val batch = QuadBatch(64f)
        batch.begin()
        batch.add(10f, 20f, 5f, 7)
        assertEquals(listOf(5f, 15f, 15f, 15f, 15f, 25f, 5f, 25f), batch.positions.copyOfRange(0, 8).toList())
        assertEquals(listOf(0f, 0f, 64f, 0f, 64f, 64f, 0f, 64f), batch.texCoords.copyOfRange(0, 8).toList())
        assertEquals(listOf(7, 7, 7, 7), batch.colors.copyOfRange(0, 4).toList())
    }

    @Test
    fun `a halo under a layer pixel fades out instead of popping`() {
        assertEquals(0f, haloDetail(0.4f))
        assertEquals(0.5f, haloDetail(0.75f), 1e-6f)
        assertEquals(1f, haloDetail(3f))
    }
}
