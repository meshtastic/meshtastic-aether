package org.meshtastic.aether.synth

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val TEST_RATE = 32000

/** Magnitude of the [hz] component of [x] by the Goertzel recurrence. */
internal fun goertzel(x: FloatArray, from: Int, to: Int, hz: Double, rate: Int): Double {
    val w = 2.0 * PI * hz / rate
    val coeff = 2.0 * cos(w)
    var s1 = 0.0
    var s2 = 0.0
    for (i in from until to) {
        val s = x[i] + coeff * s1 - s2
        s2 = s1
        s1 = s
    }
    val re = s1 - s2 * cos(w)
    val im = s2 * sin(w)
    return sqrt(re * re + im * im) / (to - from)
}
