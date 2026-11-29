package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Soft discs for one `drawVertices` call: every orb's halo in one draw instead of one draw, paint change and tint
 * filter each, which is most of a weak TV's frame at a few hundred orbs. A disc is a fan of triangles: its centre
 * carries the color and its rim the same color at no opacity, so the draw's own interpolation is the linear falloff a
 * halo needs and nothing is sampled from a texture. A textured square magnified past its pixels showed horizontal
 * stripes on a phone's GPU.
 *
 * The arrays hold [capacity] discs, a power of two that only grows, so a steady frame allocates nothing; discs past
 * [count] are left with no area and no color, so a renderer that takes whole arrays draws them as nothing.
 */
internal class FanBatch {
    /** x, y per vertex: each disc's centre, then its rim clockwise from the right. */
    var positions = FloatArray(0)
        private set

    /** One ARGB color per vertex. */
    var colors = IntArray(0)
        private set

    /** One triangle per rim edge, all from the centre; they restart every [CHUNK] discs. */
    var indices = ShortArray(0)
        private set

    var count = 0
        private set

    var capacity = 0
        private set

    /** Starts a frame. */
    fun begin() {
        count = 0
    }

    /** Adds a disc of [radius] around [cx], [cy] that is [argb] at its centre and clear at its rim. */
    fun add(cx: Float, cy: Float, radius: Float, argb: Int) {
        if (count == capacity) grow()
        val p = count * FLOATS_PER_FAN
        val v = count * VERTICES_PER_FAN
        positions[p] = cx
        positions[p + 1] = cy
        colors[v] = argb
        val clear = argb and RGB_MASK
        for (k in 0 until RIM) {
            val at = p + 2 + 2 * k
            positions[at] = cx + radius * COS[k]
            positions[at + 1] = cy + radius * SIN[k]
            colors[v + 1 + k] = clear
        }
        count++
    }

    /** Ends a frame: the discs left over from a fuller frame lose their area and color. */
    fun finish() {
        positions.fill(0f, count * FLOATS_PER_FAN, capacity * FLOATS_PER_FAN)
        colors.fill(0, count * VERTICES_PER_FAN, capacity * VERTICES_PER_FAN)
    }

    private fun grow() {
        val old = capacity
        capacity = if (old == 0) INITIAL_CAPACITY else old * 2
        positions = positions.copyOf(capacity * FLOATS_PER_FAN)
        colors = colors.copyOf(capacity * VERTICES_PER_FAN)
        indices = indices.copyOf(capacity * INDICES_PER_FAN)
        for (q in old until capacity) {
            val first = (q % CHUNK) * VERTICES_PER_FAN
            for (k in 0 until RIM) {
                val at = q * INDICES_PER_FAN + TRIANGLE * k
                indices[at] = first.toShort()
                indices[at + 1] = (first + 1 + k).toShort()
                indices[at + 2] = (first + 1 + (k + 1) % RIM).toShort()
            }
        }
    }

    companion object {
        /**
         * Edges around a disc. Sixteen leave the rim within 2% of the radius of a circle, where the falloff is already
         * under 2%.
         */
        private const val TRIANGLE = 3
        const val RIM = 16
        const val VERTICES_PER_FAN = RIM + 1
        const val FLOATS_PER_FAN = 2 * VERTICES_PER_FAN
        const val INDICES_PER_FAN = TRIANGLE * RIM

        /** Discs a 16-bit index can reach. */
        const val CHUNK = 65_536 / VERTICES_PER_FAN

        private const val INITIAL_CAPACITY = 64
        private const val RGB_MASK = 0x00FFFFFF
        private val COS = FloatArray(RIM) { cos(2 * PI * it / RIM).toFloat() }
        private val SIN = FloatArray(RIM) { sin(2 * PI * it / RIM).toFloat() }
    }
}
