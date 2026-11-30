package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import kotlin.math.exp

/**
 * The ambient look's own state, apart from the scene's facts: where it lays each orb out and how the orb moves there
 * ([OrbPlace]), and what the node's role, hardware and health make of it ([OrbStyle]). Each orb carries its state in
 * [Orb.visualState], made the first time the look asks for it, so a frame allocates nothing once every orb has one.
 */
internal class AmbientLook {
    private val layout = SceneLayout(this)

    /** [o]'s style, up to date with its facts. */
    fun style(o: Orb): OrbStyle = node(o).also { it.refresh(o) }

    /** Where [o] is laid out and how it moves. */
    fun place(o: Orb): OrbPlace = node(o).place

    private fun node(o: Orb): OrbStyle = o.visualState as? OrbStyle ?: OrbStyle(o).also { o.visualState = it }

    /** Lays [orbs] out again around [origin] in an ellipse of [aspect]: someone joined, left or moved. */
    fun relayout(orbs: Collection<Orb>, origin: GeoPoint?, aspect: Double) = layout.layout(orbs, origin, aspect)

    /** A packet from [o] at [strength] 0..1 nudges it off its ring. */
    fun kick(o: Orb, strength: Float) = OrbitalField.kick(place(o), strength)

    /**
     * Over [dtSeconds]: glides every orb toward its laid-out place and depth, runs its low-battery flicker, then moves
     * the orbital field along the scene's fresh edges.
     */
    fun step(scene: SceneModel, dtSeconds: Double) {
        val ease = 1 - exp(-dtSeconds / SceneModel.DEPTH_EASE_SECONDS)
        val glide = 1 - exp(-dtSeconds / SceneModel.RELAYOUT_GLIDE_SECONDS)
        val refAltitude = scene.meanAltitude
        for (o in scene.orbs) {
            val st = node(o)
            st.place.ease(ease, glide, refAltitude)
            st.step(o, dtSeconds)
        }
        if (OrbitalField.canStep(dtSeconds)) {
            val g = scene.gravity
            val edges = scene.edgeSet
            OrbitalField.pullAlongEdges(
                edges.values,
                { edges.glow(it, scene.lastFrame) },
                { node -> scene.orb(node)?.let(::place) },
                scene.anchor?.node,
                g,
            )
            OrbitalField.advance(dtSeconds, scene.orbs, this, scene.rotation.direction, g)
        }
    }
}

/**
 * Where the ambient look puts [orb]: laid out in the unit disc around our node ([x] right, [y] down, [z] depth -1..1),
 * the place it is drawn at as it glides there, its orbital motion, its depth offset and its last projection.
 */
internal class OrbPlace(val orb: Orb) {
    var x = 0.0
    var y = 0.0

    /** Depth -1..1 across the cloud, from the node number and the radius in the plane; see [SceneModel.depthFor]. */
    var z = 0.0

    /** Where the orb is drawn: eased toward [x], [y], [z] so a relayout glides; a new orb starts at its place. */
    var shownX = 0.0
    var shownY = 0.0
    var shownZ = 0.0
    var placed = false

    /** Physics offset from the laid-out place and its speed, in unit-disc units; see [OrbitalField]. */
    var phOx = 0.0
    var phOy = 0.0
    var phVx = 0.0
    var phVy = 0.0
    var phAx = 0.0
    var phAy = 0.0
    var phPhase = 0.0
    var phKicks = 0

    /** Eased depth offset from signal strength and altitude; negative is toward the camera. */
    var zOffset = 0.0

    /** The last projected screen offset, scale and depth, written by the flat scene each frame. */
    var projX = 0.0
    var projY = 0.0
    var projScale = 1.0
    var projDepth = 0.0

    fun resetPhysics() {
        phOx = 0.0
        phOy = 0.0
        phVx = 0.0
        phVy = 0.0
    }

    fun physicsFinite(): Boolean = phOx.isFinite() && phOy.isFinite() && phVx.isFinite() && phVy.isFinite()

    /**
     * Eases the drawn place toward the laid-out one by [glide] and the depth offset toward signal and altitude by
     * [ease]; [refAltitude] is the mean altitude of the nodes.
     */
    fun ease(ease: Double, glide: Double, refAltitude: Int?) {
        shownX += (x - shownX) * glide
        shownY += (y - shownY) * glide
        shownZ += (z - shownZ) * glide
        val target = EventLook.rssiDepthBias(orb.rssi) + EventLook.altitudeLift(orb.position?.altitudeM, refAltitude)
        zOffset += (target - zOffset) * ease
    }
}

/** How one node's facts shape its orb in the ambient look; every value is neutral until a fact says otherwise. */
internal class OrbStyle(orb: Orb) {
    val place = OrbPlace(orb)

    /** Core radius and opacity multipliers from the role. */
    var coreSize = 1.0
        private set
    var coreAlpha = 1.0
        private set

    /** Halo tint offset in degrees from the hardware model. */
    var haloHueDegrees = 0
        private set

    /** Halo size multiplier from uptime and brightness multiplier from voltage. */
    var haloScale = 1.0
        private set
    var brightness = 1.0
        private set

    /** Brightness multiplier of the low-battery flicker now, 1.0 when not flickering; see [BatteryFlicker]. */
    var flicker = 1.0
        private set

    private var flickerPhase = 0.0
    private var version = -1

    fun refresh(o: Orb) {
        if (o.factsVersion == version) return
        version = o.factsVersion
        coreSize = EventLook.coreSize(o.role)
        coreAlpha = EventLook.coreAlpha(o.role)
        haloHueDegrees = EventLook.hardwareHueDegrees(o.hardware)
        brightness = EventLook.brightness(o.voltage, o.batteryPct)
        haloScale = EventLook.haloScale(o.uptimeSeconds)
    }

    fun step(o: Orb, dtSeconds: Double) {
        val hz = BatteryFlicker.flickerHz(o.batteryPct)
        if (hz > 0.0) {
            flickerPhase = BatteryFlicker.advanceFlicker(flickerPhase, hz, dtSeconds)
            flicker = BatteryFlicker.flickerFactor(o.batteryPct, flickerPhase)
        } else {
            flicker = 1.0
        }
    }
}
