package org.meshtastic.aether.visual

import android.graphics.Canvas
import android.os.Build
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.nativePaint

internal actual val canDrawFans: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/** Where a chunk past the first is copied to draw from offset 0, kept across frames. */
private val chunkPositions = FloatArray(FanBatch.CHUNK * FanBatch.FLOATS_PER_FAN)
private val chunkColors = IntArray(FanBatch.CHUNK * FanBatch.VERTICES_PER_FAN)

// Every chunk draws from offset 0: hwui adds the vertex offset to the null texture array too and reads from that
// address, which segfaulted a Google TV on the second chunk.
internal actual fun DrawScope.drawFans(batch: FanBatch, paint: Paint) {
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        var first = 0
        while (first < batch.count) {
            val n = minOf(FanBatch.CHUNK, batch.count - first)
            val floats = n * FanBatch.FLOATS_PER_FAN
            val positions = if (first == 0) batch.positions else chunkPositions
            val colors = if (first == 0) batch.colors else chunkColors
            if (first > 0) {
                val from = first * FanBatch.FLOATS_PER_FAN
                batch.positions.copyInto(chunkPositions, 0, from, from + floats)
                val at = first * FanBatch.VERTICES_PER_FAN
                batch.colors.copyInto(chunkColors, 0, at, at + n * FanBatch.VERTICES_PER_FAN)
            }
            native.drawVertices(
                Canvas.VertexMode.TRIANGLES,
                floats,
                positions,
                0,
                null,
                0,
                colors,
                0,
                batch.indices,
                0,
                n * FanBatch.INDICES_PER_FAN,
                paint.nativePaint,
            )
            first += n
        }
    }
}

internal actual fun DrawScope.drawMesh(batch: MeshBatch, paint: Paint) {
    if (batch.isEmpty()) return
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val p = paint.nativePaint
        for (i in 0 until batch.chunkCount) {
            val c = batch.chunk(i)
            if (c.indexCount == 0) continue
            native.drawVertices(
                Canvas.VertexMode.TRIANGLES,
                c.vertexCount * 2,
                c.positions,
                0,
                null,
                0,
                c.colors,
                0,
                c.indices,
                0,
                c.indexCount,
                p,
            )
        }
    }
}
