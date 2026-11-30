package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A [SpatialFrame] as triangles that face the viewer, for an engine with no sprites, no lines and no additive blend
 * (Android XR's SceneCore). A sprite is a fan: a crisp disc is opaque to its rim, a halo fades linearly from its centre
 * to nothing at the rim, which is [haloFalloff]. A line is a ribbon [LINE_WIDTH_METERS] wide. Colors are premultiplied
 * by their alpha, which SceneCore's blend expects: a straight color at alpha 0 still draws at full strength there.
 * A ring is an annulus its stroke width wide and [RING_SEGMENTS] quads round, of which a dashed ring keeps every
 * other one.
 * Unused capacity is left as zero-area triangles, so a fixed-size buffer can be uploaded whole.
 */
class SpatialMesh(spriteCapacity: Int, lineCapacity: Int, ringCapacity: Int = 0) {
    val maxVertices = spriteCapacity * SPRITE_VERTICES + lineCapacity * LINE_VERTICES + ringCapacity * RING_VERTICES
    val maxIndices = spriteCapacity * SPRITE_INDICES + lineCapacity * LINE_INDICES + ringCapacity * RING_INDICES

    /** x, y, z per vertex, in the frame's metres. */
    val positions = FloatArray(maxVertices * XYZ)

    /** One RGBA8888 color per vertex, red in the lowest byte, the order of a little-endian UBYTE4_NORM attribute. */
    val colors = IntArray(maxVertices)

    val indices = IntArray(maxIndices)

    /** How many of [indices] the last [build] filled; the rest repeat vertex 0. */
    var indexCount = 0
        private set

    var vertexCount = 0
        private set

    /** The most sprites, lines and rings one [build] keeps. */
    val spriteCapacity = spriteCapacity
    val lineCapacity = lineCapacity
    val ringCapacity = ringCapacity
    private val right = FloatArray(XYZ)
    private val up = FloatArray(XYZ)

    /**
     * Fills the buffers from [frame] as seen by a viewer whose eyes are at [eyeX], [eyeY], [eyeZ] in the frame's
     * coordinates. Sprites, lines and rings past the capacity are dropped, the frame's last ones first.
     */
    fun build(frame: SpatialFrame, eyeX: Float, eyeY: Float, eyeZ: Float) {
        vertexCount = 0
        indexCount = 0
        val s = frame.sprites
        for (i in 0 until minOf(frame.spriteCount, spriteCapacity)) {
            val at = i * SpatialFrame.SPRITE_STRIDE
            facing(s[at] - eyeX, s[at + 1] - eyeY, s[at + 2] - eyeZ)
            fan(s, at)
        }
        val l = frame.lines
        for (i in 0 until minOf(frame.lineVertexCount / 2, lineCapacity)) {
            ribbon(l, 2 * i * SpatialFrame.LINE_STRIDE, eyeX, eyeY, eyeZ)
        }
        val r = frame.rings
        for (i in 0 until minOf(frame.ringCount, ringCapacity)) {
            val at = i * SpatialFrame.RING_STRIDE
            facing(r[at] - eyeX, r[at + 1] - eyeY, r[at + 2] - eyeZ)
            annulus(r, at)
        }
        indices.fill(0, indexCount)
    }

    /** Sets [right] and [up] to unit vectors across the view direction ([dx], [dy], [dz], from the eye). */
    private fun facing(dx: Float, dy: Float, dz: Float) {
        // right = d x worldUp, up = right x d; straight up or down falls back to world x as right.
        var rx = -dz
        var rz = dx
        var rl = sqrt(rx * rx + rz * rz)
        if (rl < TINY) {
            rx = 1f
            rz = 0f
            rl = 1f
        }
        rx /= rl
        rz /= rl
        var ux = -rz * dy
        var uy = rz * dx - rx * dz
        var uz = rx * dy
        val ul = sqrt(ux * ux + uy * uy + uz * uz)
        if (ul < TINY) {
            ux = 0f
            uy = 1f
            uz = 0f
        } else {
            ux /= ul
            uy /= ul
            uz /= ul
        }
        right[0] = rx
        right[1] = 0f
        right[2] = rz
        up[0] = ux
        up[1] = uy
        up[2] = uz
    }

    private fun fan(s: FloatArray, at: Int) {
        val radius = s[at + SpatialFrame.SPRITE_RADIUS]
        val r = s[at + SpatialFrame.SPRITE_RED]
        val g = s[at + SpatialFrame.SPRITE_GREEN]
        val b = s[at + SpatialFrame.SPRITE_BLUE]
        val a = s[at + SpatialFrame.SPRITE_ALPHA]
        val crisp = s[at + SpatialFrame.SPRITE_CRISP] >= HALF
        val centre = vertexCount
        vertex(s[at], s[at + 1], s[at + 2], rgba(r, g, b, a))
        val rim = rgba(r, g, b, if (crisp) a else 0f)
        for (k in 0 until FAN_SEGMENTS) {
            val c = FAN_COS[k] * radius
            val n = FAN_SIN[k] * radius
            vertex(
                s[at] + right[0] * c + up[0] * n,
                s[at + 1] + right[1] * c + up[1] * n,
                s[at + 2] + right[2] * c + up[2] * n,
                rim,
            )
        }
        for (k in 0 until FAN_SEGMENTS) {
            indices[indexCount++] = centre
            indices[indexCount++] = centre + 1 + k
            indices[indexCount++] = centre + 1 + (k + 1) % FAN_SEGMENTS
        }
    }

    private fun annulus(r: FloatArray, at: Int) {
        val radius = r[at + SpatialFrame.RING_RADIUS]
        val half = r[at + SpatialFrame.RING_WIDTH] / 2
        val inner = (radius - half).coerceAtLeast(0f)
        val outer = radius + half
        val color = rgba(
            r[at + SpatialFrame.RING_RED],
            r[at + SpatialFrame.RING_GREEN],
            r[at + SpatialFrame.RING_BLUE],
            r[at + SpatialFrame.RING_ALPHA],
        )
        val dashed = r[at + SpatialFrame.RING_DASHES] >= HALF
        val first = vertexCount
        for (k in 0 until RING_SEGMENTS) {
            val c = RING_COS[k]
            val n = RING_SIN[k]
            val dx = right[0] * c + up[0] * n
            val dy = right[1] * c + up[1] * n
            val dz = right[2] * c + up[2] * n
            vertex(r[at] + dx * inner, r[at + 1] + dy * inner, r[at + 2] + dz * inner, color)
            vertex(r[at] + dx * outer, r[at + 1] + dy * outer, r[at + 2] + dz * outer, color)
        }
        for (k in 0 until RING_SEGMENTS) {
            if (dashed && k % 2 == 1) continue
            val i0 = first + 2 * k
            val o0 = i0 + 1
            val i1 = first + 2 * ((k + 1) % RING_SEGMENTS)
            val o1 = i1 + 1
            indices[indexCount++] = i0
            indices[indexCount++] = o0
            indices[indexCount++] = o1
            indices[indexCount++] = i0
            indices[indexCount++] = o1
            indices[indexCount++] = i1
        }
    }

    private fun ribbon(l: FloatArray, at: Int, eyeX: Float, eyeY: Float, eyeZ: Float) {
        val b = at + SpatialFrame.LINE_STRIDE
        val ax = l[at]
        val ay = l[at + 1]
        val az = l[at + 2]
        val bx = l[b]
        val by = l[b + 1]
        val bz = l[b + 2]
        // Across the line and the view: (midpoint - eye) x (b - a), which winds the quad counter-clockwise as the eye
        // sees it, glTF's front face.
        val tx = bx - ax
        val ty = by - ay
        val tz = bz - az
        val vx = (ax + bx) / 2 - eyeX
        val vy = (ay + by) / 2 - eyeY
        val vz = (az + bz) / 2 - eyeZ
        var wx = vy * tz - vz * ty
        var wy = vz * tx - vx * tz
        var wz = vx * ty - vy * tx
        val wl = sqrt(wx * wx + wy * wy + wz * wz)
        if (wl < TINY) {
            wx = 0f
            wy = 0f
            wz = 0f
        } else {
            val k = LINE_WIDTH_METERS / 2 / wl
            wx *= k
            wy *= k
            wz *= k
        }
        val ca = lineColor(l, at)
        val cb = lineColor(l, b)
        val a0 = vertexCount
        vertex(ax - wx, ay - wy, az - wz, ca)
        val a1 = vertexCount
        vertex(ax + wx, ay + wy, az + wz, ca)
        val b1 = vertexCount
        vertex(bx + wx, by + wy, bz + wz, cb)
        val b0 = vertexCount
        vertex(bx - wx, by - wy, bz - wz, cb)
        indices[indexCount++] = a0
        indices[indexCount++] = a1
        indices[indexCount++] = b1
        indices[indexCount++] = a0
        indices[indexCount++] = b1
        indices[indexCount++] = b0
    }

    private fun lineColor(l: FloatArray, at: Int): Int = rgba(
        l[at + SpatialFrame.LINE_RED],
        l[at + SpatialFrame.LINE_GREEN],
        l[at + SpatialFrame.LINE_BLUE],
        l[at + SpatialFrame.LINE_ALPHA],
    )

    private fun vertex(x: Float, y: Float, z: Float, color: Int) {
        val at = vertexCount * XYZ
        positions[at] = x
        positions[at + 1] = y
        positions[at + 2] = z
        colors[vertexCount] = color
        vertexCount++
    }

    companion object {
        /** Each sprite is a centre and this many rim points. */
        const val FAN_SEGMENTS = 24
        const val SPRITE_VERTICES = FAN_SEGMENTS + 1
        const val SPRITE_INDICES = FAN_SEGMENTS * 3
        const val LINE_VERTICES = 4
        const val LINE_INDICES = 6

        /** A ring is this many quads round, so a dashed ring keeps every other one: sixteen dashes. */
        const val RING_SEGMENTS = 32
        const val RING_VERTICES = 2 * RING_SEGMENTS
        const val RING_INDICES = 6 * RING_SEGMENTS

        private val FAN_COS = FloatArray(FAN_SEGMENTS) { cos(2 * PI * it / FAN_SEGMENTS).toFloat() }
        private val FAN_SIN = FloatArray(FAN_SEGMENTS) { sin(2 * PI * it / FAN_SEGMENTS).toFloat() }
        private val RING_COS = FloatArray(RING_SEGMENTS) { cos(2 * PI * it / RING_SEGMENTS).toFloat() }
        private val RING_SIN = FloatArray(RING_SEGMENTS) { sin(2 * PI * it / RING_SEGMENTS).toFloat() }

        /**
         * What the Android XR view's mesh holds, so a review render drops what a headset drops: sprites, lines, and
         * ripple rings, of which a burst past the cap drops its newest for the six seconds the oldest take to fade.
         */
        const val HEADSET_SPRITES = 1024

        /** Links, pulses and Contour's lines and stakes, which on a busy terrain run past a thousand. */
        const val HEADSET_LINES = 2048

        const val HEADSET_RINGS = 128

        /** A line is drawn this wide, about a pixel at the cloud's far edge on a headset. */
        const val LINE_WIDTH_METERS = 0.006f

        private const val XYZ = 3
        private const val TINY = 1e-6f
        private const val CHANNEL = 255f
        private const val HALF = 0.5f

        private const val GREEN_SHIFT = 8
        private const val BLUE_SHIFT = 16
        private const val ALPHA_SHIFT = 24

        private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * CHANNEL + HALF).toInt()

        /** [r], [g], [b] premultiplied by [a], packed red-first. */
        internal fun rgba(r: Float, g: Float, b: Float, a: Float): Int = channel(r * a) or
            (channel(g * a) shl GREEN_SHIFT) or (channel(b * a) shl BLUE_SHIFT) or (channel(a) shl ALPHA_SHIFT)
    }
}
