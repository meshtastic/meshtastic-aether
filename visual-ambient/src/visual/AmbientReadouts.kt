package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// How the ambient look moves at the scene's current frame: pure reads of its clocks, changing nothing. They hang off
// the AmbientLook rather than the scene, so a view still drawing during a handover reads its own look, not the scene's
// current visual.

/** An orb breathes between 0.85 and 1.0 over 7 to 13 s. */
private const val BREATH_MIN_PERIOD = 7.0
private const val BREATH_PERIOD_SPREAD = 6.0
private const val BREATH_REST = 0.925
private const val BREATH_DEPTH = 0.075

private const val FIELD_BREATH = 0.25
private const val FIELD_BREATH_PERIOD = 11.0

/** How far an orb drifts from its place, in unit-disc units, and the drift's angular rate on each axis. */
private const val DRIFT = 0.012
private const val DRIFT_X_RATE = 0.037
private const val DRIFT_Y_RATE = 0.029
private const val DRIFT_Z_RATE = 0.033

// Salts that give each per-node phase its own stream.
private const val DRIFT_X_SALT = 1
private const val DRIFT_Y_SALT = 2
private const val BREATH_PERIOD_SALT = 3
private const val BREATH_PHASE_SALT = 4
private const val DRIFT_Z_SALT = 5

/** Slow breathing of an orb, 0.85..1.0, each at its own period and phase from the node number. */
internal fun AmbientLook.breath(node: Long): Double {
    val period = BREATH_MIN_PERIOD + BREATH_PERIOD_SPREAD * SceneModel.unit(Rng.mix(node + BREATH_PERIOD_SALT))
    val t = orbBreathClock.seconds
    return BREATH_REST + BREATH_DEPTH * sin(2 * PI * t / period + phase(node, BREATH_PHASE_SALT))
}

/** Multiplier near 1.0 that the pad level breathes the field with: swells and recedes over about 11 s. */
internal fun AmbientLook.fieldBreath(tSeconds: Double): Double =
    1.0 + FIELD_BREATH * padLevel * sin(2 * PI * tSeconds / FIELD_BREATH_PERIOD)

/** Slow drift of an orb around its laid-out place, in unit-disc units; the whole field wanders against burn-in. */
internal fun AmbientLook.driftX(node: Long): Double =
    DRIFT * sin(driftClock.seconds * DRIFT_X_RATE + phase(node, DRIFT_X_SALT))

internal fun AmbientLook.driftY(node: Long): Double =
    DRIFT * cos(driftClock.seconds * DRIFT_Y_RATE + phase(node, DRIFT_Y_SALT))

internal fun AmbientLook.driftZ(node: Long): Double =
    DRIFT * sin(driftClock.seconds * DRIFT_Z_RATE + phase(node, DRIFT_Z_SALT))

private fun phase(node: Long, salt: Int): Double = SceneModel.unit(Rng.mix(node + salt)) * 2 * PI
