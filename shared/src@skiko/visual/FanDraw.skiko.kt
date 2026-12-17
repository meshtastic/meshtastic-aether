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
                skia,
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

/**
 * Right-sized copies of a mesh chunk's arrays. A chunk only grows, and Skia takes whole arrays, so after a busy spell a
 * quiet frame would hand it the peak's worth; the used prefix goes into the smallest cached power-of-two multiple of
 * the chunk's initial size that holds it, allocated once per size. An index past the used ones is zero, a triangle with
 * no area.
 */
private object MeshFit {
    private const val LEVELS = 8
    private val positions = arrayOfNulls<FloatArray>(LEVELS)
    private val colors = arrayOfNulls<IntArray>(LEVELS)
    private val indices = arrayOfNulls<ShortArray>(LEVELS)

    private fun level(used: Int, base: Int): Int {
        var level = 0
        var size = base
        while (size < used && level < LEVELS - 1) {
            size *= 2
            level++
        }
        return level
    }

    fun positions(c: MeshBatch.Chunk): FloatArray {
        val n = c.vertexCount * 2
        val level = level(n, MeshBatch.INITIAL_VERTICES * 2)
        val size = (MeshBatch.INITIAL_VERTICES * 2) shl level
        if (size >= c.positions.size || size < n) return c.positions
        val out = positions[level] ?: FloatArray(size).also { positions[level] = it }
        c.positions.copyInto(out, 0, 0, n)
        return out
    }

    fun colors(c: MeshBatch.Chunk): IntArray {
        val level = level(c.vertexCount, MeshBatch.INITIAL_VERTICES)
        val size = MeshBatch.INITIAL_VERTICES shl level
        if (size >= c.colors.size || size < c.vertexCount) return c.colors
        val out = colors[level] ?: IntArray(size).also { colors[level] = it }
        c.colors.copyInto(out, 0, 0, c.vertexCount)
        return out
    }

    fun indices(c: MeshBatch.Chunk): ShortArray {
        val level = level(c.indexCount, MeshBatch.INITIAL_INDICES)
        val size = MeshBatch.INITIAL_INDICES shl level
        if (size >= c.indices.size || size < c.indexCount) return c.indices
        val out = indices[level] ?: ShortArray(size).also { indices[level] = it }
        c.indices.copyInto(out, 0, 0, c.indexCount)
        out.fill(0, c.indexCount, size)
        return out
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
                MeshFit.positions(c),
                MeshFit.colors(c),
                null,
                MeshFit.indices(c),
                BlendMode.MODULATE,
                skia,
            )
        }
    }
}
