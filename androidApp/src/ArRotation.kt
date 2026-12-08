package org.meshtastic.aether

import android.hardware.SensorManager
import kotlin.math.sqrt

/** A rotation vector's optional fourth component; older sensors report only x, y and z. */
private const val SCALAR = 3

/** The phone's turn from its rotation sensor: written on the sensor thread, read on the GL thread. */
internal class ArRotation {
    private val lock = Any()
    private val vector = FloatArray(4)
    private var fresh = false
    private var seen = false

    /** The rotation matrix [read] last produced. */
    val device = FloatArray(9)

    /** Takes a rotation vector reading from the sensor thread. */
    fun update(values: FloatArray) {
        val x = values[0]
        val y = values[1]
        val z = values[2]
        val w = if (values.size > SCALAR) values[SCALAR] else sqrt((1f - x * x - y * y - z * z).coerceAtLeast(0f))
        synchronized(lock) {
            vector[0] = x
            vector[1] = y
            vector[2] = z
            vector[SCALAR] = w
            fresh = true
        }
    }

    /** Drops the reading from before a pause, so no frame places the cloud on a stale heading. */
    fun forget() {
        synchronized(lock) {
            fresh = false
            seen = false
        }
    }

    /** Turns the latest reading into [device]; false until the sensor has reported. */
    fun read(): Boolean = synchronized(lock) {
        if (fresh) {
            SensorManager.getRotationMatrixFromVector(device, vector)
            fresh = false
            seen = true
        }
        seen
    }
}
