package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.skiaPaint
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.VertexMode

internal actual val canDrawQuads: Boolean = true

// Skia takes whole arrays; the batch's unused squares have no area, so up to one chunk draws without a copy.
internal actual fun DrawScope.drawQuads(batch: QuadBatch, paint: Paint) {
    if (batch.count == 0) return
    drawIntoCanvas { canvas ->
        val native = canvas.skiaCanvas
        val skia = paint.skiaPaint
        if (batch.capacity <= QuadBatch.CHUNK) {
            native.drawVertices(
                VertexMode.TRIANGLES,
                batch.positions,
                batch.colors,
                batch.texCoords,
                batch.indices,
                BlendMode.MODULATE,
                skia,
            )
            return@drawIntoCanvas
        }
        var first = 0
        while (first < batch.count) {
            val n = minOf(QuadBatch.CHUNK, batch.count - first)
            val f = first * QuadBatch.FLOATS_PER_QUAD
            val v = first * QuadBatch.VERTICES_PER_QUAD
            native.drawVertices(
                VertexMode.TRIANGLES,
                batch.positions.copyOfRange(f, f + n * QuadBatch.FLOATS_PER_QUAD),
                batch.colors.copyOfRange(v, v + n * QuadBatch.VERTICES_PER_QUAD),
                batch.texCoords.copyOfRange(f, f + n * QuadBatch.FLOATS_PER_QUAD),
                batch.indices.copyOfRange(0, n * QuadBatch.INDICES_PER_QUAD),
                BlendMode.MODULATE,
                skia,
            )
            first += n
        }
    }
}
