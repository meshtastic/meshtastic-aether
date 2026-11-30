package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * A small physics layer over the laid-out places, in unit-disc units. It never moves an orb far from its place, so the
 * map stays readable; it only gives the field a pulse:
 *
 * - each orb circles its place on a ring (an epicycle) whose period falls with its distance from the anchor like
 *   Kepler's third law, the way the cloud turns (`direction`), with a ring that shrinks as the node is better heard and
 *   as the mesh's [gravity] rises, so a loosely bound node wanders wider;
 * - every fresh edge pulls its two nodes toward each other with a force that scales with [gravity] and the edge's
 *   freshness, so linked nodes lean together;
 * - a packet kicks its node (see [kick]) and the spring to its ring eases it back.
 *
 * Per-orb state lives on [OrbPlace]; the field itself is stateless, so a step is a pure function of that state and its
 * inputs and is the same on every target.
 */
internal object OrbitalField {
    /** Largest displacement of an orb from its place. */
    const val MAX_OFFSET = 0.16

    /** The ring radius of an orb that is heard weakly in a loose mesh; it shrinks toward [ORBIT_TIGHTEN] of this. */
    const val ORBIT_RADIUS = 0.07

    /** Fraction of the ring that full gravity and full binding remove. */
    const val ORBIT_TIGHTEN = 0.7

    /** Angular speed in radians per second at [REFERENCE_RADIUS] from the anchor. */
    const val ORBIT_RATE = 0.35
    const val REFERENCE_RADIUS = 0.5
    private const val MIN_RADIUS = 0.15
    private const val MAX_RATE = 1.0

    internal const val SPRING = 0.8
    internal const val DAMPING = 1.4

    /**
     * Pull per unit of edge length. The steady lean is `EDGE_PULL / SPRING * gravity * strength * min(d, EDGE_REACH)`,
     * at most 0.1 at full gravity, so with the ring it stays under [MAX_OFFSET] and the orbit keeps turning.
     */
    internal const val EDGE_PULL = 0.16
    internal const val EDGE_REACH = 0.5

    /** An edge shorter than this has no direction to pull along. */
    internal const val MIN_EDGE_LENGTH = 1e-9

    /** Largest step integrated at once; a longer gap (the first frame, a stalled app) is cut to this. */
    const val MAX_STEP_SECONDS = 0.05

    /** Speed in unit-disc units per second that a full-strength packet adds. */
    const val KICK_SPEED = 0.12

    /** RSSI in dBm that counts as unheard (0) and as strong (1). */
    private const val RSSI_WEAK = -120.0
    private const val RSSI_STRONG = -40.0
    private const val BINDING_UNKNOWN = 0.4

    /** Kepler's third law: the period grows as `r^1.5`, so the angular speed falls as `r^-1.5`. */
    private const val KEPLER_EXPONENT = 1.5

    /** 1/phi and 1/rho (the plastic number): irrational steps that spread kick angles and ring starts evenly. */
    private const val GOLDEN_FRACTION = 0.6180339887498949
    private const val PLASTIC_FRACTION = 0.7548776662466927

    /** 0..1 how well this orb is heard: its smoothed RSSI mapped between [RSSI_WEAK] and [RSSI_STRONG]. */
    fun binding(rssi: Double?): Double =
        if (rssi == null) BINDING_UNKNOWN else ((rssi - RSSI_WEAK) / (RSSI_STRONG - RSSI_WEAK)).coerceIn(0.0, 1.0)

    /** Radius of the ring for an orb with [binding] under [gravity], both 0..1. */
    fun ringRadius(binding: Double, gravity: Double): Double =
        ORBIT_RADIUS * (1.0 - ORBIT_TIGHTEN * gravity.coerceIn(0.0, 1.0) * binding.coerceIn(0.0, 1.0))

    /** Angular speed of an orb whose place is [distance] from the anchor: Kepler's `r^-1.5`, capped. */
    fun angularRate(distance: Double): Double =
        min(MAX_RATE, ORBIT_RATE * (REFERENCE_RADIUS / max(distance, MIN_RADIUS)).pow(KEPLER_EXPONENT))

    /**
     * Gives [orb] a speed of [strength] (0..1) of [KICK_SPEED] in a direction that is a fixed function of its node and
     * kick count.
     */
    fun kick(orb: OrbPlace, strength: Float) {
        val s = strength.coerceIn(0f, 1f).toDouble()
        if (s <= 0.0) return
        orb.phKicks++
        val angle = (orb.orb.node * GOLDEN_FRACTION + orb.phKicks * GOLDEN_ANGLE).mod(2 * PI)
        orb.phVx += cos(angle) * KICK_SPEED * s
        orb.phVy += sin(angle) * KICK_SPEED * s
    }

    /** Whether [dtSeconds] is a step to take: positive and finite. A step is [pullAlongEdges], then [advance]. */
    fun canStep(dtSeconds: Double): Boolean = dtSeconds > 0.0 && dtSeconds.isFinite()

    /**
     * The first half of a step: adds to each orb's acceleration the pull of the fresh edges, which draw their two ends
     * together under [gravity] 0..1. [edgeStrength] is each edge's freshness times its weight, 0..1; [orbOf] finds an
     * edge's ends and [anchorNode] is the one end that is fixed at the origin. [advance] then integrates and clears it.
     */
    inline fun pullAlongEdges(
        edges: Collection<Edge>,
        edgeStrength: (Edge) -> Double,
        orbOf: (Long) -> OrbPlace?,
        anchorNode: Long?,
        gravity: Double,
    ) {
        val g = clampGravity(gravity)
        if (g <= 0.0) return
        for (e in edges) {
            val strength = edgeStrength(e)
            if (strength > 0.0) pullEdge(e, orbOf(e.a), orbOf(e.b), anchorNode, EDGE_PULL * g * strength)
        }
    }

    /**
     * Pulls the ends [a] and [b] of edge [e] toward each other with [strength] per unit of length up to [EDGE_REACH]. A
     * missing end is the anchor at the origin when its node is [anchorNode]; any other missing end drops the edge.
     */
    internal fun pullEdge(e: Edge, a: OrbPlace?, b: OrbPlace?, anchorNode: Long?, strength: Double) {
        val aDropped = a == null && e.a != anchorNode
        val bDropped = b == null && e.b != anchorNode
        if (aDropped || bDropped) return
        val ax = a.shownAtX()
        val ay = a.shownAtY()
        val bx = b.shownAtX()
        val by = b.shownAtY()
        val dx = bx - ax
        val dy = by - ay
        val d = hypot(dx, dy)
        if (d < MIN_EDGE_LENGTH) return
        val pull = strength * min(d, EDGE_REACH) / d
        if (a != null) {
            a.phAx += dx * pull
            a.phAy += dy * pull
        }
        if (b != null) {
            b.phAx -= dx * pull
            b.phAy -= dy * pull
        }
    }

    internal fun clampGravity(gravity: Double): Double = if (gravity.isFinite()) gravity.coerceIn(0.0, 1.0) else 0.0

    /**
     * The second half of a step, after [pullAlongEdges]: advances every orb in [orbs] by [dtSeconds] and clears the
     * accelerations it used. [direction] is +1 or -1 for the way the rings turn, [gravity] 0..1 the tightness of the
     * rings.
     */
    fun advance(dtSeconds: Double, orbs: Collection<Orb>, look: AmbientLook, direction: Int, gravity: Double) {
        if (!canStep(dtSeconds)) return
        val dt = min(dtSeconds, MAX_STEP_SECONDS)
        val g = clampGravity(gravity)
        val sign = if (direction >= 0) 1.0 else -1.0
        for (o in orbs) advanceOrb(look.place(o), dt, g, sign)
    }

    private fun advanceOrb(o: OrbPlace, dt: Double, g: Double, sign: Double) {
        val home = hypot(o.x, o.y)
        o.phPhase = (o.phPhase + sign * angularRate(home) * dt).mod(2 * PI)
        val ring = ringRadius(binding(o.orb.rssi), g)
        // Where on its ring the orb starts: a fixed function of the node number, so orbs do not move in lockstep.
        val start = (o.orb.node * PLASTIC_FRACTION).mod(1.0) * 2 * PI
        val tx = ring * cos(o.phPhase + start)
        val ty = ring * sin(o.phPhase + start)
        val ax = SPRING * (tx - o.phOx) - DAMPING * o.phVx + o.phAx
        val ay = SPRING * (ty - o.phOy) - DAMPING * o.phVy + o.phAy
        o.phAx = 0.0
        o.phAy = 0.0
        o.phVx += ax * dt
        o.phVy += ay * dt
        o.phOx += o.phVx * dt
        o.phOy += o.phVy * dt
        val m = hypot(o.phOx, o.phOy)
        if (m > MAX_OFFSET) {
            val k = MAX_OFFSET / m
            o.phOx *= k
            o.phOy *= k
            o.phVx *= k
            o.phVy *= k
        }
        if (!o.physicsFinite()) o.resetPhysics()
    }

    private const val GOLDEN_ANGLE = 2.399963229728653
}

/** Where an edge end sits with its physics offset; a missing end is the anchor at the origin. */
private fun OrbPlace?.shownAtX(): Double = if (this == null) 0.0 else x + phOx

private fun OrbPlace?.shownAtY(): Double = if (this == null) 0.0 else y + phOy
