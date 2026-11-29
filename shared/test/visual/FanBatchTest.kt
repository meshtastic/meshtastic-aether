package org.meshtastic.aether.visual

import kotlin.test.Test
import kotlin.test.assertEquals

class FanBatchTest {
    @Test
    fun `indices restart every chunk so a chunk draws from its own first vertex`() {
        val batch = FanBatch()
        batch.begin()
        repeat(FanBatch.CHUNK + 1) { batch.add(0f, 0f, 1f, 0) }
        val at = FanBatch.CHUNK * FanBatch.INDICES_PER_FAN
        assertEquals(listOf<Short>(0, 1, 2), batch.indices.copyOfRange(at, at + 3).toList())
        assertEquals(listOf<Short>(0, 1, 2), batch.indices.copyOfRange(0, 3).toList())
        assertEquals(listOf<Short>(0, 16, 1), batch.indices.copyOfRange(45, 48).toList())
    }

    @Test
    fun `a disc keeps its colour at the centre and fades to clear at the rim`() {
        val batch = FanBatch()
        batch.begin()
        batch.add(10f, 20f, 5f, 0x80FF8040.toInt())
        assertEquals(listOf(10f, 20f), batch.positions.copyOfRange(0, 2).toList())
        assertEquals(0x80FF8040.toInt(), batch.colors[0])
        for (v in 1..FanBatch.RIM) assertEquals(0x00FF8040, batch.colors[v])
        assertEquals(15f, batch.positions[2], 1e-4f)
        assertEquals(20f, batch.positions[3], 1e-4f)
    }

    @Test
    fun `a halo under a layer pixel fades out instead of popping`() {
        assertEquals(0f, haloDetail(0.4f))
        assertEquals(0.5f, haloDetail(0.75f), 1e-6f)
        assertEquals(1f, haloDetail(3f))
    }
}
