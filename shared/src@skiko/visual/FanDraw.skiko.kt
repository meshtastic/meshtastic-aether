package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.skiaPaint
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.VertexMode

internal actual val canDrawFans: Boolean = true

/** One chunk's worth of arrays, allocated once and reused, so a frame with thousands of halos allocates nothing. */
private class ChunkScratch {
    val positions = FloatArray(FanBatch.CHUNK * FanBatch.FLOATS_PER_FAN)
    val colors = IntArray(FanBatch.CHUNK * FanBatch.VERTICES_PER_FAN)
    val indices = FanBatch().also {
        it.begin()
        repeat(FanBatch.CHUNK) { _ -> it.add(0f, 0f, 0f, 0) }
    }.indices.copyOf(FanBatch.CHUNK * FanBatch.INDICES_PER_FAN)
}

private val chunkScratch by lazy { ChunkScratch() }

// Skia takes whole arrays; the batch's unused discs have no area, so up to one chunk draws without a copy.
internal actual fun DrawScope.drawFans(batch: FanBatch, paint: Paint) {
    if (batch.count == 0) return
    drawIntoCanvas { canvas ->
        val native = canvas.skiaCanvas
        val skia = paint.skiaPaint
        if (batch.capacity <= FanBatch.CHUNK) {
            native.drawVertices(
                VertexMode.TRIANGLES,
                batch.positions,
                batch.colors,
                null,
                batch.indices,
                BlendMode.MODULATE,
                skia
            )
            return@drawIntoCanvas
        }
        val scratch = chunkScratch
        var first = 0
        while (first < batch.count) {
            val n = minOf(FanBatch.CHUNK, batch.count - first)
            val f = first * FanBatch.FLOATS_PER_FAN
            val v = first * FanBatch.VERTICES_PER_FAN
            batch.positions.copyInto(scratch.positions, 0, f, f + n * FanBatch.FLOATS_PER_FAN)
            batch.colors.copyInto(scratch.colors, 0, v, v + n * FanBatch.VERTICES_PER_FAN)
            scratch.positions.fill(0f, n * FanBatch.FLOATS_PER_FAN)
            scratch.colors.fill(0, n * FanBatch.VERTICES_PER_FAN)
            native.drawVertices(
                VertexMode.TRIANGLES,
                scratch.positions,
                scratch.colors,
                null,
                scratch.indices,
                BlendMode.MODULATE,
                skia,
            )
            first += n
        }
    }
}

internal actual fun DrawScope.drawMesh(batch: MeshBatch, paint: Paint) {
    if (batch.isEmpty()) return
    drawIntoCanvas { canvas ->
        val native = canvas.skiaCanvas
        val skia = paint.skiaPaint
        for (i in 0 until batch.chunkCount) {
            val c = batch.chunk(i)
            if (c.indexCount == 0) continue
            native.drawVertices(
                VertexMode.TRIANGLES,
                c.positions,
                c.colors,
                null,
                c.indices,
                BlendMode.MODULATE,
                skia,
            )
        }
    }
}
