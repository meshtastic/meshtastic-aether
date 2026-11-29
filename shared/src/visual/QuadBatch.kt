package org.meshtastic.aether.visual

/**
 * Textured squares for one `drawVertices` call: every orb's halo in one draw instead of one draw, paint change and
 * tint filter each, which is most of a weak TV's frame at a few hundred orbs. Each square samples the whole of a
 * [size]-pixel texture and is tinted by its vertex color, which the draw multiplies with the texture.
 *
 * The arrays hold [capacity] squares, a power of two that only grows, so a steady frame allocates nothing; squares past
 * [count] are left with no area and no color, so a renderer that takes whole arrays draws them as nothing.
 */
internal class QuadBatch(private val size: Float) {
    /** x, y per vertex, four vertices a square, clockwise from the top left. */
    var positions = FloatArray(0)
        private set

    /** The texture's pixel coordinates per vertex, the same for every square. */
    var texCoords = FloatArray(0)
        private set

    /** One ARGB color per vertex. */
    var colors = IntArray(0)
        private set

    /** Two triangles a square; they restart every [CHUNK] squares, so a chunk is drawn from its own first vertex. */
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

    /** Adds a square of half-width [radius] around [cx], [cy], tinted [argb]. */
    fun add(cx: Float, cy: Float, radius: Float, argb: Int) {
        if (count == capacity) grow()
        val p = count * FLOATS_PER_QUAD
        for (v in 0 until VERTICES_PER_QUAD) {
            positions[p + 2 * v] = if (RIGHT[v]) cx + radius else cx - radius
            positions[p + 2 * v + 1] = if (BOTTOM[v]) cy + radius else cy - radius
        }
        colors.fill(argb, count * VERTICES_PER_QUAD, (count + 1) * VERTICES_PER_QUAD)
        count++
    }

    /** Ends a frame: the squares left over from a fuller frame lose their area and color. */
    fun finish() {
        positions.fill(0f, count * FLOATS_PER_QUAD, capacity * FLOATS_PER_QUAD)
        colors.fill(0, count * VERTICES_PER_QUAD, capacity * VERTICES_PER_QUAD)
    }

    private fun grow() {
        val old = capacity
        capacity = if (old == 0) INITIAL_CAPACITY else old * 2
        positions = positions.copyOf(capacity * FLOATS_PER_QUAD)
        colors = colors.copyOf(capacity * VERTICES_PER_QUAD)
        texCoords = texCoords.copyOf(capacity * FLOATS_PER_QUAD)
        indices = indices.copyOf(capacity * INDICES_PER_QUAD)
        for (q in old until capacity) {
            val t = q * FLOATS_PER_QUAD
            for (v in 0 until VERTICES_PER_QUAD) {
                texCoords[t + 2 * v] = if (RIGHT[v]) size else 0f
                texCoords[t + 2 * v + 1] = if (BOTTOM[v]) size else 0f
            }
            val first = (q % CHUNK) * VERTICES_PER_QUAD
            for (k in 0 until INDICES_PER_QUAD) indices[q * INDICES_PER_QUAD + k] = (first + CORNERS[k]).toShort()
        }
    }

    companion object {
        const val VERTICES_PER_QUAD = 4
        const val FLOATS_PER_QUAD = 2 * VERTICES_PER_QUAD
        const val INDICES_PER_QUAD = 6

        /** Squares a 16-bit index can reach. */
        const val CHUNK = 65_536 / VERTICES_PER_QUAD

        private const val INITIAL_CAPACITY = 64

        /** Which corners, clockwise from the top left, are on the right and on the bottom. */
        private val RIGHT = booleanArrayOf(false, true, true, false)
        private val BOTTOM = booleanArrayOf(false, false, true, true)

        /** The two triangles of a square, as its corners. */
        private val CORNERS = intArrayOf(0, 1, 2, 0, 2, 3)
    }
}
