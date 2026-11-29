package org.meshtastic.aether.visual

/**
 * Keeps a spatial view drawn while the host's tracking is lost, as it is in a dark room or in front of a blank wall:
 * the view turns with the phone's rotation sensor from where tracking last left it and stays where it was, so the
 * cloud holds still around a person who turns but no longer follows a step.
 *
 * Camera matrices are column-major 4x4 for GL, world from camera, in the [SpatialLayout] axes (y up). The camera is
 * the display-oriented one: x to the screen's right, y to its top, looking down -z. [device] is a rotation sensor's
 * row-major 3x3 from the phone's own axes (x right and y up in its natural orientation, z out of the screen) to a
 * gravity-aligned world with z up, Android's `SensorManager` convention; [quarterTurns] is the display's rotation from
 * its natural orientation, counter-clockwise turns of the phone as `Surface.ROTATION_0` to `ROTATION_270` count them.
 *
 * Until the first tracked frame the sensor's world stands in for the host's, with the camera at the origin.
 */
class OrientationHold {
    /** Row-major 3x3 from the sensor's world to the host's: updated on every tracked frame. */
    private val toWorld = FloatArray(AXES * AXES).also { sensorAxes(it) }
    private val camera = FloatArray(AXES * AXES)
    private val place = FloatArray(AXES)

    /** Forgets the tracked frames, as after a pause, so the next hold starts from the sensor's own world. */
    fun reset() {
        sensorAxes(toWorld)
        place.fill(0f)
    }

    /** Takes a tracked frame's camera ([cameraWorld]) with the sensor's reading at the same moment. */
    fun tracked(cameraWorld: FloatArray, device: FloatArray, quarterTurns: Int) {
        sensorCamera(device, quarterTurns, camera)
        // The camera's rotation in the host's world times its rotation in the sensor's world, inverted.
        for (row in 0 until AXES) {
            for (col in 0 until AXES) {
                var sum = 0f
                for (k in 0 until AXES) sum += cameraWorld[k * COLUMN + row] * camera[col * AXES + k]
                toWorld[row * AXES + col] = sum
            }
            place[row] = cameraWorld[TRANSLATION + row]
        }
    }

    /** Writes the held camera, world from camera, into [out] (16 floats, column-major) for the [device] reading now. */
    fun held(device: FloatArray, quarterTurns: Int, out: FloatArray) {
        sensorCamera(device, quarterTurns, camera)
        for (row in 0 until AXES) {
            for (col in 0 until AXES) {
                var sum = 0f
                for (k in 0 until AXES) sum += toWorld[row * AXES + k] * camera[k * AXES + col]
                out[col * COLUMN + row] = sum
            }
            out[row * COLUMN + AXES] = 0f
            out[TRANSLATION + row] = place[row]
        }
        out[TRANSLATION + AXES] = 1f
    }

    private companion object {
        const val AXES = 3

        /** A column of a 4x4 GL matrix, and where its translation column starts. */
        const val COLUMN = 4
        const val TRANSLATION = AXES * COLUMN

        /** Cosine and sine of the display's turn about the screen's normal, by quarter turns. */
        val COS = floatArrayOf(1f, 0f, -1f, 0f)
        val SIN = floatArrayOf(0f, -1f, 0f, 1f)

        /** The sensor's world (x east, y north, z up) in the host's (x east, y up, north at -z). */
        fun sensorAxes(out: FloatArray) {
            out.fill(0f)
            out[0] = 1f // east stays east
            out[AXES + 2] = 1f // up is the host's y
            out[2 * AXES + 1] = -1f // north is the host's -z
        }

        /**
         * The display camera's rotation in the sensor's world, row-major: the phone's rotation times the display's turn
         * about the screen's normal (a phone turned counter-clockwise shows its right edge at the top).
         */
        fun sensorCamera(device: FloatArray, quarterTurns: Int, out: FloatArray) {
            val turn = quarterTurns.mod(COS.size)
            val c = COS[turn]
            val s = SIN[turn]
            for (row in 0 until AXES) {
                val dx = device[row * AXES]
                val dy = device[row * AXES + 1]
                out[row * AXES] = dx * c + dy * s
                out[row * AXES + 1] = dy * c - dx * s
                out[row * AXES + 2] = device[row * AXES + 2]
            }
        }
    }
}
