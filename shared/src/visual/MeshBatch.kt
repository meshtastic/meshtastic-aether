package org.meshtastic.aether.visual

import kotlin.math.TAU
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Indexed 2D triangle batch for one `drawVertices` call per chunk: batches anti-aliased lines, crisp discs and solid
 * rings so thousands of primitives draw in one GPU call instead of one Compose/Skia draw command each.
 *
 * Chunks grow up to [MAX_VERTICES] vertices (the 16-bit index limit) and are reused across frames so steady frames
 * allocate nothing. Leftover indices past [Chunk.indexCount] are zeroed in [finish] so a whole-array `drawVertices`
 * draws them with zero area.
 */
internal class MeshBatch {
    internal class Chunk {
        var positions = FloatArray(INITIAL_VERTICES * 2)
            private set
        var colors = IntArray(INITIAL_VERTICES)
            private set
        var indices = ShortArray(INITIAL_INDICES)
            private set
        var vertexCount = 0
            private set
        var indexCount = 0
            private set
        private var prevIndexCount = 0

        fun reset() {
            vertexCount = 0
            indexCount = 0
        }

        fun ensure(extraVerts: Int, extraIndices: Int) {
            val needVerts = vertexCount + extraVerts
            if (needVerts > colors.size) {
                var next = colors.size
                while (next < needVerts) next = minOf(MAX_VERTICES, next * 2)
                positions = positions.copyOf(next * 2)
                colors = colors.copyOf(next)
            }
            val needIdx = indexCount + extraIndices
            if (needIdx > indices.size) {
                var next = indices.size
                while (next < needIdx) next *= 2
                indices = indices.copyOf(next)
            }
        }

        fun vertex(x: Float, y: Float, argb: Int): Int {
            val v = vertexCount
            val p = v * 2
            positions[p] = x
            positions[p + 1] = y
            colors[v] = argb
            vertexCount = v + 1
            return v
        }

        fun tri(a: Int, b: Int, c: Int) {
            val i = indexCount
            indices[i] = a.toShort()
            indices[i + 1] = b.toShort()
            indices[i + 2] = c.toShort()
            indexCount = i + TRIANGLE
        }

        fun quad(a: Int, b: Int, c: Int, d: Int) {
            var i = indexCount
            indices[i++] = a.toShort()
            indices[i++] = b.toShort()
            indices[i++] = c.toShort()
            indices[i++] = a.toShort()
            indices[i++] = c.toShort()
            indices[i++] = d.toShort()
            indexCount = i
        }

        fun finish() {
            if (indexCount < prevIndexCount) {
                indices.fill(0, indexCount, prevIndexCount)
                if (indexCount == 0 && colors.isNotEmpty()) {
                    positions[0] = 0f
                    positions[1] = 0f
                    colors[0] = 0
                }
            }
            prevIndexCount = indexCount
        }
    }

    private val chunks = ArrayList<Chunk>(2).apply { add(Chunk()) }

    var chunkCount = 0
        private set

    fun chunk(index: Int): Chunk = chunks[index]

    fun isEmpty(): Boolean = chunkCount == 0 || (chunkCount == 1 && chunks[0].indexCount == 0)

    /** Starts a frame. */
    fun begin() {
        chunkCount = 1
        chunks[0].reset()
    }

    /** Ends a frame: leftover triangles from a fuller frame lose their area. */
    fun finish() {
        for (i in 0 until chunkCount) chunks[i].finish()
    }

    private fun acquire(verts: Int, idx: Int): Chunk {
        var c = chunks[chunkCount - 1]
        if (c.vertexCount + verts > MAX_VERTICES) {
            if (chunkCount == chunks.size) chunks.add(Chunk())
            c = chunks[chunkCount]
            c.reset()
            chunkCount++
        }
        c.ensure(verts, idx)
        return c
    }

    /** Adds an anti-aliased line segment from ([ax], [ay]) to ([bx], [by]) of stroke [width] pixels in [argb]. */
    @Suppress("LongParameterList")
    fun addLine(ax: Float, ay: Float, bx: Float, by: Float, width: Float, argb: Int) {
        val dx = bx - ax
        val dy = by - ay
        val len = hypot(dx, dy)
        val thin = width < 1f
        val solid = if (thin) scaleAlpha(argb, width) else argb
        if (width <= 0f || len < MIN_LEN || (solid ushr ALPHA_SHIFT) == 0) return
        val nx = -dy / len
        val ny = dx / len
        val clear = solid and RGB_MASK
        val innerHalf = if (thin) 0f else (width - 1f) * HALF
        val outerHalf = if (thin) 1f else (width + 1f) * HALF
        val ox = nx * outerHalf
        val oy = ny * outerHalf
        if (innerHalf <= 0f) {
            val c = acquire(THIN_LINE_VERTS, THIN_LINE_INDICES)
            val a0 = c.vertex(ax + ox, ay + oy, clear)
            val a1 = c.vertex(ax, ay, solid)
            val a2 = c.vertex(ax - ox, ay - oy, clear)
            val b0 = c.vertex(bx + ox, by + oy, clear)
            val b1 = c.vertex(bx, by, solid)
            val b2 = c.vertex(bx - ox, by - oy, clear)
            c.quad(a0, a1, b1, b0)
            c.quad(a1, a2, b2, b1)
        } else {
            val ix = nx * innerHalf
            val iy = ny * innerHalf
            val c = acquire(LINE_VERTS, LINE_INDICES)
            val a0 = c.vertex(ax + ox, ay + oy, clear)
            val a1 = c.vertex(ax + ix, ay + iy, solid)
            val a2 = c.vertex(ax - ix, ay - iy, solid)
            val a3 = c.vertex(ax - ox, ay - oy, clear)
            val b0 = c.vertex(bx + ox, by + oy, clear)
            val b1 = c.vertex(bx + ix, by + iy, solid)
            val b2 = c.vertex(bx - ix, by - iy, solid)
            val b3 = c.vertex(bx - ox, by - oy, clear)
            c.quad(a0, a1, b1, b0)
            c.quad(a1, a2, b2, b1)
            c.quad(a2, a3, b3, b2)
        }
    }

    /** Adds an anti-aliased solid disc of [radius] pixels around ([cx], [cy]) in [argb]. */
    fun addDisc(cx: Float, cy: Float, radius: Float, argb: Int) {
        val solid = if (radius < AA_MIN_RADIUS) scaleAlpha(argb, radius / AA_MIN_RADIUS) else argb
        if (radius <= 0f || (solid ushr ALPHA_SHIFT) == 0) return
        val clear = solid and RGB_MASK
        val rIn = (radius - HALF).coerceAtLeast(0f)
        val rOut = maxOf(radius + HALF, AA_MIN_RADIUS)
        val cosTable = discCos(rOut)
        val sinTable = discSin(rOut)
        val sides = cosTable.size
        if (rIn <= 0f) {
            val c = acquire(1 + sides, sides * TRIANGLE)
            val center = c.vertex(cx, cy, solid)
            val rim = emitLoop(c, cx, cy, rOut, clear, cosTable, sinTable)
            emitFan(c, center, rim, sides)
        } else {
            val c = acquire(1 + 2 * sides, sides * (TRIANGLE + QUAD_INDICES))
            val center = c.vertex(cx, cy, solid)
            val inner = emitLoop(c, cx, cy, rIn, solid, cosTable, sinTable)
            val outer = emitLoop(c, cx, cy, rOut, clear, cosTable, sinTable)
            emitFan(c, center, inner, sides)
            emitBand(c, inner, outer, sides)
        }
    }

    /** Adds an anti-aliased solid ring of [radius] and stroke [width] pixels around ([cx], [cy]) in [argb]. */
    fun addRing(cx: Float, cy: Float, radius: Float, width: Float, argb: Int) {
        val thin = width < 1f
        val solid = if (thin) scaleAlpha(argb, width) else argb
        if (radius <= 0f || width <= 0f || (solid ushr ALPHA_SHIFT) == 0) return
        val clear = solid and RGB_MASK
        val innerHalf = if (thin) 0f else (width - 1f) * HALF
        val outerHalf = if (thin) 1f else (width + 1f) * HALF
        val cosTable = ringCos(radius)
        val sinTable = ringSin(radius)
        val sides = cosTable.size
        val r0 = (radius - outerHalf).coerceAtLeast(0f)
        val r1 = (radius - innerHalf).coerceAtLeast(0f)
        val r2 = radius + innerHalf
        val r3 = radius + outerHalf
        if (innerHalf <= 0f) {
            val c = acquire(sides * RING_THIN_LOOPS, sides * RING_THIN_QUADS * QUAD_INDICES)
            val l0 = emitLoop(c, cx, cy, r0, clear, cosTable, sinTable)
            val l1 = emitLoop(c, cx, cy, r1, solid, cosTable, sinTable)
            val l2 = emitLoop(c, cx, cy, r3, clear, cosTable, sinTable)
            emitBand(c, l0, l1, sides)
            emitBand(c, l1, l2, sides)
        } else {
            val c = acquire(sides * RING_LOOPS, sides * RING_QUADS * QUAD_INDICES)
            val l0 = emitLoop(c, cx, cy, r0, clear, cosTable, sinTable)
            val l1 = emitLoop(c, cx, cy, r1, solid, cosTable, sinTable)
            val l2 = emitLoop(c, cx, cy, r2, solid, cosTable, sinTable)
            val l3 = emitLoop(c, cx, cy, r3, clear, cosTable, sinTable)
            emitBand(c, l0, l1, sides)
            emitBand(c, l1, l2, sides)
            emitBand(c, l2, l3, sides)
        }
    }

    companion object {
        const val MAX_VERTICES = 65_535
        internal const val INITIAL_VERTICES = 1024

        /** Multiple of 3 so Skia's whole-array `drawVertices(TRIANGLES)` never sees trailing partial triangles. */
        internal const val INITIAL_INDICES = 3072
        private const val TRIANGLE = 3
        private const val QUAD_INDICES = 6
        private const val THIN_LINE_VERTS = 6
        private const val THIN_LINE_INDICES = 12
        private const val LINE_VERTS = 8
        private const val LINE_INDICES = 18
        private const val RING_THIN_LOOPS = 3
        private const val RING_THIN_QUADS = 2
        private const val RING_LOOPS = 4
        private const val RING_QUADS = 3
        private const val ALPHA_SHIFT = 24
        private const val RGB_MASK = 0x00FFFFFF
        private const val HALF = 0.5f
        private const val MIN_LEN = 1e-4f
        private const val AA_MIN_RADIUS = 0.75f
    }
}

private const val BYTE_MASK = 0xFF
private const val ALPHA_SHIFT_BITS = 24
private const val RGB_ONLY_MASK = 0x00FFFFFF
private const val ROUND_HALF = 0.5f
private const val SMALL_DISC_PX = 8f
private const val MED_DISC_PX = 24f
private const val SMALL_RING_PX = 12f
private const val MED_RING_PX = 40f
private const val PI_F = 3.1415927f
private const val SIDES_12 = 12
private const val SIDES_16 = 16
private const val SIDES_24 = 24
private const val SIDES_32 = 32
private const val SIDES_STEP = 8
private const val SIDES_MAX = 128
private const val MAX_CHORD_ERROR_PX = 0.25f
private const val FINE_TABLES = (SIDES_MAX - SIDES_32) / SIDES_STEP + 1

private val COS_12 = FloatArray(SIDES_12) { cos(TAU * it / SIDES_12).toFloat() }
private val SIN_12 = FloatArray(SIDES_12) { sin(TAU * it / SIDES_12).toFloat() }
private val COS_16 = FloatArray(SIDES_16) { cos(TAU * it / SIDES_16).toFloat() }
private val SIN_16 = FloatArray(SIDES_16) { sin(TAU * it / SIDES_16).toFloat() }
private val COS_24 = FloatArray(SIDES_24) { cos(TAU * it / SIDES_24).toFloat() }
private val SIN_24 = FloatArray(SIDES_24) { sin(TAU * it / SIDES_24).toFloat() }
private val COS_FINE = Array(FINE_TABLES) { t -> sidesAt(t).let { n -> FloatArray(n) { cos(TAU * it / n).toFloat() } } }
private val SIN_FINE = Array(FINE_TABLES) { t -> sidesAt(t).let { n -> FloatArray(n) { sin(TAU * it / n).toFloat() } } }

private fun sidesAt(table: Int): Int = SIDES_32 + table * SIDES_STEP

/**
 * The table for a polygon whose edges stay within [MAX_CHORD_ERROR_PX] of a circle of [radius]: the sagitta
 * `r(1 - cos(pi / n))` is about `r (pi / n)^2 / 2`, so `n >= pi sqrt(r / (2 e))`, in steps of [SIDES_STEP] from 32.
 */
private fun fineTable(radius: Float): Int {
    val n = ceil(PI_F * sqrt(radius / (2f * MAX_CHORD_ERROR_PX))).toInt()
    return ((n - SIDES_32 + SIDES_STEP - 1) / SIDES_STEP).coerceIn(0, FINE_TABLES - 1)
}

private fun scaleAlpha(argb: Int, scale: Float): Int {
    val a = (((argb ushr ALPHA_SHIFT_BITS) and BYTE_MASK) * scale + ROUND_HALF).toInt().coerceIn(0, BYTE_MASK)
    return (a shl ALPHA_SHIFT_BITS) or (argb and RGB_ONLY_MASK)
}

private fun discCos(radius: Float): FloatArray = when {
    radius < SMALL_DISC_PX -> COS_12
    radius < MED_DISC_PX -> COS_24
    else -> COS_FINE[fineTable(radius)]
}

private fun discSin(radius: Float): FloatArray = when {
    radius < SMALL_DISC_PX -> SIN_12
    radius < MED_DISC_PX -> SIN_24
    else -> SIN_FINE[fineTable(radius)]
}

private fun ringCos(radius: Float): FloatArray = when {
    radius < SMALL_RING_PX -> COS_16
    radius < MED_RING_PX -> COS_24
    else -> COS_FINE[fineTable(radius)]
}

private fun ringSin(radius: Float): FloatArray = when {
    radius < SMALL_RING_PX -> SIN_16
    radius < MED_RING_PX -> SIN_24
    else -> SIN_FINE[fineTable(radius)]
}

@Suppress("LongParameterList")
private fun emitLoop(
    c: MeshBatch.Chunk,
    cx: Float,
    cy: Float,
    r: Float,
    argb: Int,
    cosTable: FloatArray,
    sinTable: FloatArray,
): Int {
    val start = c.vertexCount
    for (k in cosTable.indices) c.vertex(cx + r * cosTable[k], cy + r * sinTable[k], argb)
    return start
}

private fun emitFan(c: MeshBatch.Chunk, center: Int, rim: Int, sides: Int) {
    for (k in 0 until sides) c.tri(center, rim + k, rim + (k + 1) % sides)
}

private fun emitBand(c: MeshBatch.Chunk, inner: Int, outer: Int, sides: Int) {
    for (k in 0 until sides) {
        val next = (k + 1) % sides
        c.quad(inner + k, outer + k, outer + next, inner + next)
    }
}
