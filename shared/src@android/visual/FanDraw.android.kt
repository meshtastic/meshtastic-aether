package org.meshtastic.aether.visual

import android.graphics.Canvas
import android.os.Build
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.nativePaint

internal actual val canDrawFans: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

// The framework's offsets let a chunk be drawn in place.
internal actual fun DrawScope.drawFans(batch: FanBatch, paint: Paint) {
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        var first = 0
        while (first < batch.count) {
            val n = minOf(FanBatch.CHUNK, batch.count - first)
            native.drawVertices(
                Canvas.VertexMode.TRIANGLES,
                n * FanBatch.FLOATS_PER_FAN,
                batch.positions,
                first * FanBatch.FLOATS_PER_FAN,
                null,
                0,
                batch.colors,
                first * FanBatch.VERTICES_PER_FAN,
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
