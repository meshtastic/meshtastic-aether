package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.skiaPaint
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.VertexMode

internal actual val canDrawFans: Boolean = true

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
        var first = 0
        while (first < batch.count) {
            val n = minOf(FanBatch.CHUNK, batch.count - first)
            val f = first * FanBatch.FLOATS_PER_FAN
            val v = first * FanBatch.VERTICES_PER_FAN
            native.drawVertices(
                VertexMode.TRIANGLES,
                batch.positions.copyOfRange(f, f + n * FanBatch.FLOATS_PER_FAN),
                batch.colors.copyOfRange(v, v + n * FanBatch.VERTICES_PER_FAN),
                null,
                batch.indices.copyOfRange(0, n * FanBatch.INDICES_PER_FAN),
                BlendMode.MODULATE,
                skia,
            )
            first += n
        }
    }
}
