package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.mood.RotationIntegrator
import org.meshtastic.aether.mood.RotationState
import org.meshtastic.aether.mood.RotationTarget
import org.meshtastic.aether.mood.RotationTargets
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln

/** Time constant of the scene's easing toward the mesh-driven rotation parameters. */
private const val PARAM_EASE_SECONDS = 10.0
private const val IMPULSE_TAU_SECONDS = 10.0

/**
 * The cloud's turning and pull: eases toward the mesh-driven period, tilt, wobble and gravity so the picture never
 * jumps to them, and integrates the rotation with the packet impulse.
 */
internal class SceneRotation {
    private val integrator = RotationIntegrator()
    private var easedPeriod = RotationTargets.NEUTRAL_PERIOD_SECONDS
    private var easedTilt = RotationTargets.NEUTRAL_TILT_DEGREES
    private var easedWobble = RotationTargets.NEUTRAL_WOBBLE_DEGREES

    /** The 0..1 packet impulse as of the last [kick] or [step]. */
    var impulse = 0.0
        private set

    /** Packets that kicked, decayed by the impulse's own time constant: the recent rate the next kick is scaled by. */
    private var recentKicks = 0.0

    /** The eased gravity, 0..1 once eased; see [easeGravity]. */
    var gravity = ParamValues.NEUTRAL_GRAVITY
        private set

    /** The integrated rotation as of the last [step]: yaw is the unwrapped angle, pitch is tilt plus wobble. */
    var rotation = RotationState(0.0, 2 * PI / RotationTargets.NEUTRAL_PERIOD_SECONDS, 0.0, 0.0, 1)
        private set

    /**
     * A packet adds [SceneModel.PACKET_IMPULSE] to the impulse, scaled down by the packets that kicked recently: the
     * first packet on a quiet mesh moves it the full step, and a steady rate settles at `k / (1 + k)` of full (k is the
     * recent kicks times the step), so a busy mesh still turns faster than a calm one instead of pinning at 1.0.
     */
    fun kick() {
        val step = SceneModel.PACKET_IMPULSE / (1 + SceneModel.PACKET_IMPULSE * recentKicks)
        impulse = (impulse + step).coerceAtMost(1.0)
        recentKicks += 1.0
    }

    /** The integrator's yaw at the last [step], so the shown yaw advances by its change times the turn scale. */
    private var integratedYaw = 0.0

    /**
     * Over [dtSeconds], eases toward [p] and integrates the rotation; the shown yaw turns at [turnScale] of the
     * integrated speed (half under reduced motion), and a change of scale bends the turning without a jump.
     */
    fun step(dtSeconds: Double, p: ParamValues, turnScale: Double = 1.0) {
        val ease = 1 - exp(-dtSeconds / PARAM_EASE_SECONDS)
        val period = if (p.rotationPeriodSeconds.isFinite()) {
            p.rotationPeriodSeconds.coerceAtLeast(RotationTargets.MIN_PERIOD_SECONDS)
        } else {
            easedPeriod
        }
        easedPeriod = exp(ln(easedPeriod) + (ln(period) - ln(easedPeriod)) * ease)
        if (p.tiltDegrees.isFinite()) easedTilt += (p.tiltDegrees - easedTilt) * ease
        if (p.wobbleDegrees.isFinite()) easedWobble += (p.wobbleDegrees - easedWobble) * ease
        val impulseDecay = exp(-dtSeconds / IMPULSE_TAU_SECONDS)
        impulse *= impulseDecay
        recentKicks *= impulseDecay
        val strength = p.directionStrength
        val turned = integrator.step(
            dtSeconds,
            RotationTarget(easedPeriod, p.rotationDirection, easedTilt, easedWobble, impulse, strength),
        )
        val scale = if (turnScale.isFinite()) turnScale.coerceIn(0.0, 1.0) else 1.0
        val yaw = rotation.yawRadians + (turned.yawRadians - integratedYaw) * scale
        integratedYaw = turned.yawRadians
        rotation = turned.copy(yawRadians = yaw, angularVelocity = turned.angularVelocity * scale)
    }

    /** Eases [gravity] toward [target]; a non-finite target leaves it. */
    fun easeGravity(dtSeconds: Double, target: Double) {
        if (target.isFinite()) gravity += (target - gravity) * (1 - exp(-dtSeconds / PARAM_EASE_SECONDS))
    }
}
