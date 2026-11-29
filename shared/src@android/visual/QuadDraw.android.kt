package org.meshtastic.aether.visual

import android.graphics.Canvas
import android.os.Build
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.nativePaint

internal actual val canDrawQuads: Boolean = false && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

// The framework multiplies the vertex colors with the shader, and its offsets let a chunk be drawn in place.
internal actual fun DrawScope.drawQuads(batch: QuadBatch, paint: Paint) {
    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        var first = 0
        while (first < batch.count) {
            val n = minOf(QuadBatch.CHUNK, batch.count - first)
            native.drawVertices(
                Canvas.VertexMode.TRIANGLES,
                n * QuadBatch.FLOATS_PER_QUAD,
                batch.positions,
                first * QuadBatch.FLOATS_PER_QUAD,
                batch.texCoords,
                first * QuadBatch.FLOATS_PER_QUAD,
                batch.colors,
                first * QuadBatch.VERTICES_PER_QUAD,
                batch.indices,
                0,
                n * QuadBatch.INDICES_PER_QUAD,
                paint.nativePaint,
            )
            first += n
        }
    }
}
