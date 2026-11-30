package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * A [SpatialFrame] as a headset shows it, for a review render with no headset: [SpatialMesh] builds the triangles the
 * Android XR view uploads, and a pinhole camera standing on the anchor with its eyes at [SpatialLayout.EYE_METERS]
 * projects them onto a [width] by [height] picture. The output feeds one `drawVertices` call: x, y in pixels per
 * vertex, three vertices a triangle and no indices, so no 16-bit index limit applies. Each color is opaque and carries
 * the mesh's premultiplied red, green and blue, so a plus blend draws what the additive headset and AR passes draw.
 *
 * A triangle that crosses the camera's near plane is cut there, so a halo the viewer stands inside still draws. The
 * arrays only grow, and the vertices past [vertexCount] have no area and no color, so a renderer can draw them whole.
 */
class PinholeView(val width: Int, val height: Int, horizontalFovDegrees: Double = DEFAULT_FOV_DEGREES) {
    /** x, y in pixels per vertex, y down. */
    var positions = FloatArray(0)
        private set

    /** One opaque ARGB color per vertex. */
    var colors = IntArray(0)
        private set

    /** Vertices the last [look] filled, three a triangle. */
    var vertexCount = 0
        private set

    private val focal = (width / 2.0 / tan(horizontalFovDegrees * PI / FULL_TURN_DEGREES)).toFloat()

    // The camera's right and forward axes in the frame; up is the frame's +y.
    private var rightX = 1f
    private var rightZ = 0f
    private var forwardX = 0f
    private var forwardZ = -1f

    // One triangle in camera space, then up to four corners once the near plane cuts it: x right, y up, depth ahead,
    // and the premultiplied red, green and blue.
    private val tri = FloatArray(CORNER * TRIANGLE)
    private val cut = FloatArray(CORNER * QUAD)

    /**
     * Builds [mesh] from [frame] for an eye on the anchor and projects it for a camera facing [yawDegrees], counter-
     * clockwise from north seen from above as [SpatialLayout.facingYawDegrees] measures it: 0 looks north, -90 east.
     */
    fun look(frame: SpatialFrame, mesh: SpatialMesh, yawDegrees: Double) {
        val eyeY = SpatialLayout.EYE_METERS.toFloat()
        mesh.build(frame, 0f, eyeY, 0f)
        val yaw = yawDegrees * PI / HALF_TURN_DEGREES
        rightX = cos(yaw).toFloat()
        rightZ = -sin(yaw).toFloat()
        forwardX = -sin(yaw).toFloat()
        forwardZ = -cos(yaw).toFloat()
        vertexCount = 0
        var t = 0
        while (t < mesh.indexCount) {
            for (k in 0 until TRIANGLE) toCamera(mesh, mesh.indices[t + k], eyeY, k * CORNER)
            clipAndEmit()
            t += TRIANGLE
        }
        positions.fill(0f, vertexCount * XY)
        colors.fill(0, vertexCount)
    }

    private fun toCamera(mesh: SpatialMesh, vertex: Int, eyeY: Float, at: Int) {
        val p = mesh.positions
        val dx = p[vertex * XYZ]
        val dy = p[vertex * XYZ + 1] - eyeY
        val dz = p[vertex * XYZ + 2]
        tri[at] = dx * rightX + dz * rightZ
        tri[at + 1] = dy
        tri[at + 2] = dx * forwardX + dz * forwardZ
        val c = mesh.colors[vertex]
        tri[at + RED] = (c and BYTE).toFloat()
        tri[at + GREEN] = ((c ushr GREEN_SHIFT) and BYTE).toFloat()
        tri[at + BLUE] = ((c ushr BLUE_SHIFT) and BYTE).toFloat()
    }

    /** Cuts [tri] at the near plane (one Sutherland-Hodgman pass) and emits what is left as one or two triangles. */
    private fun clipAndEmit() {
        val inA = tri[DEPTH] >= NEAR
        val inB = tri[CORNER + DEPTH] >= NEAR
        val inC = tri[2 * CORNER + DEPTH] >= NEAR
        if (inA && inB && inC) {
            emit(tri, 0, CORNER, 2 * CORNER)
            return
        }
        if (!inA && !inB && !inC) return
        var n = 0
        for (k in 0 until TRIANGLE) {
            val p = k * CORNER
            val q = ((k + 1) % TRIANGLE) * CORNER
            val pIn = tri[p + DEPTH] >= NEAR
            val qIn = tri[q + DEPTH] >= NEAR
            if (pIn) {
                tri.copyInto(cut, n * CORNER, p, p + CORNER)
                n++
            }
            if (pIn != qIn) {
                val s = (NEAR - tri[p + DEPTH]) / (tri[q + DEPTH] - tri[p + DEPTH])
                for (i in 0 until CORNER) cut[n * CORNER + i] = tri[p + i] + (tri[q + i] - tri[p + i]) * s
                n++
            }
        }
        emit(cut, 0, CORNER, 2 * CORNER)
        if (n == QUAD) emit(cut, 0, 2 * CORNER, LAST_CORNER)
    }

    private fun emit(src: FloatArray, a: Int, b: Int, c: Int) {
        if ((vertexCount + TRIANGLE) * XY > positions.size) grow()
        vertex(src, a)
        vertex(src, b)
        vertex(src, c)
    }

    private fun vertex(src: FloatArray, at: Int) {
        val depth = src[at + DEPTH]
        positions[vertexCount * XY] = width / 2f + focal * src[at] / depth
        positions[vertexCount * XY + 1] = height / 2f - focal * src[at + 1] / depth
        colors[vertexCount] = OPAQUE or (channel(src[at + RED]) shl RED_SHIFT) or
            (channel(src[at + GREEN]) shl GREEN_SHIFT) or channel(src[at + BLUE])
        vertexCount++
    }

    private fun grow() {
        val capacity = if (colors.isEmpty()) INITIAL_VERTICES else colors.size * 2
        positions = positions.copyOf(capacity * XY)
        colors = colors.copyOf(capacity)
    }

    companion object {
        /** About a headset's field of view across one eye. */
        const val DEFAULT_FOV_DEGREES = 90.0

        /** The camera sees nothing nearer than this, in metres. */
        const val NEAR = 0.05f

        private const val XY = 2
        private const val XYZ = 3
        private const val TRIANGLE = 3
        private const val QUAD = 4
        private const val HALF_TURN_DEGREES = 180.0
        private const val FULL_TURN_DEGREES = 360.0
        private const val ROUND = 0.5f
        private const val DEPTH = 2
        private const val RED = 3
        private const val GREEN = 4
        private const val BLUE = 5
        private const val CORNER = 6
        private const val LAST_CORNER = 3 * CORNER

        private const val INITIAL_VERTICES = 3 * 1024
        private const val BYTE = 0xFF
        private const val GREEN_SHIFT = 8
        private const val BLUE_SHIFT = 16
        private const val RED_SHIFT = 16
        private const val OPAQUE = -0x1000000

        private fun channel(v: Float): Int = (v + ROUND).toInt().coerceIn(0, BYTE)
    }
}
