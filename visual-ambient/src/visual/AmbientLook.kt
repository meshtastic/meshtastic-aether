package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mood.RotationState
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

private const val UNLINKED_SATURATION = 0.2
private const val SATURATION_TAU_SECONDS = 3.0
private const val HUE_TAU_SECONDS = 40.0

/** Sway speed: [SWAY_RATE] times [SWAY_MOVE] plus [SWAY_MOVE_PER_TEXTURE] per unit of detune and noise. */
private const val SWAY_RATE = 0.021
private const val SWAY_MOVE = 0.4
private const val SWAY_MOVE_PER_TEXTURE = 1.2

/** The move at the synth's neutral texture (detune 0.2, noise 0.1), before the first texture arrives. */
private const val NEUTRAL_SWAY_MOVE = SWAY_MOVE + SWAY_MOVE_PER_TEXTURE * (0.2 + 0.1)
private const val PAD_TAU_SECONDS = 6.0
private const val HUE_SPAN = 24.0
private const val BRIGHTNESS_HUE = 20.0
private const val NEUTRAL_BRIGHTNESS = 0.5
private const val MIDDLE_C_HZ = 261.6255653005986
private const val SEMITONES_PER_OCTAVE = 12.0

/**
 * The ambient look's own state, apart from the scene's facts. Scene-wide: the cloud's turning and pull, its slow
 * clocks, the field's hue, sway, pad breath and saturation, each easing toward what the mood and the music ask for so
 * the picture never jumps. Per node: where it lays each orb out and how the orb moves there ([OrbPlace]), and what the
 * node's role, hardware and health make of it ([OrbStyle]). Each orb carries it as [visual]'s state
 * ([Orb.visualState]), made the first time the look asks for it, so a frame allocates nothing once every orb has one.
 */
internal class AmbientLook(private val visual: SceneVisual = AmbientVisual) {
    private val layout = SceneLayout(this)
    private val turning = SceneRotation()
    private val clocks = SceneClocks()

    /** The integrated rotation as of the last [step]: yaw is the unwrapped angle, pitch is tilt plus wobble. */
    val rotation: RotationState get() = turning.rotation

    /** The eased pull of the rings, 0..1. */
    val gravity: Double get() = turning.gravity

    val driftClock: PhaseClock get() = clocks.drift
    val orbBreathClock: PhaseClock get() = clocks.orbBreath

    /**
     * Multipliers on the period of the cloud breathing, the orb drift and the orb breath, easing toward the mood's
     * ([org.meshtastic.aether.mood.ParamValues.breathPeriodScale], its driftPeriodScale); 1.0 is neutral. A change
     * never jumps a phase.
     */
    val cloudBreathPeriodScale: Double get() = clocks.cloud.scale
    val driftPeriodScale: Double get() = clocks.drift.scale
    val orbBreathPeriodScale: Double get() = clocks.orbBreath.scale

    /** Anchor ring breath period scale, easing toward the mood's; it multiplies both periods. */
    val anchorPeriodScale: Double get() = clocks.anchorScale

    /** Multiplier near 1.0 for every coordinate of the cloud: 3 percent over a minute, from its own clock. */
    val cloudBreath: Double
        get() = CloudMotion.breathing(2 * PI * clocks.cloud.seconds / CloudMotion.BREATH_PERIOD_SECONDS)

    /** The anchor ring's breath 0..1: a calm 8 s cycle while linked, a slower, longer one while not. */
    val anchorBreath: Double get() = (1 + sin(clocks.anchorPhase)) / 2

    /** 1.0 fully colored, easing toward [UNLINKED_SATURATION] while the radio link is down. */
    var saturation = 1.0
        private set

    /** Degrees the background hue is shifted by the sounding key and brightness, easing slowly toward its target. */
    var hueShift = 0.0
        private set

    /** The pad layer's level 0..1, eased; it breathes the field. */
    var padLevel = 0.0
        private set

    private var hueTarget = 0.0
    private var padTarget = 0.0

    // The background gradient sways around the centre, faster with a rougher texture; the rate eases and the phase
    // integrates, so a texture change bends the motion and never jumps it.
    private var swayRate = NEUTRAL_SWAY_MOVE
    private var swayTarget = NEUTRAL_SWAY_MOVE
    private var swayPhase = 0.0

    /** The gradient's horizontal sway, -[SWAY_WIDTH]..[SWAY_WIDTH] of the screen width. */
    val sway: Double get() = sin(swayPhase) * SWAY_WIDTH

    /** Shifts the hue toward the texture's key and brightness, the field's breathing toward its pad level. */
    fun onTexture(texture: Texture) {
        val octaves = if (texture.rootHz > 0.0) ln(texture.rootHz / MIDDLE_C_HZ) / ln(2.0) else 0.0
        val pitchClass = (octaves * SEMITONES_PER_OCTAVE).mod(SEMITONES_PER_OCTAVE)
        hueTarget = HUE_SPAN * sin(2 * PI * pitchClass / SEMITONES_PER_OCTAVE) +
            (texture.brightness - NEUTRAL_BRIGHTNESS) * BRIGHTNESS_HUE
        padTarget = (texture.layerLevels[Voice.Pad] ?: 0f).toDouble().coerceIn(0.0, 1.0)
        swayTarget = SWAY_MOVE + SWAY_MOVE_PER_TEXTURE * (texture.detune + texture.noise)
    }

    /** [o]'s style, up to date with its facts. */
    fun style(o: Orb): OrbStyle = node(o).also { it.refresh(o) }

    /** Where [o] is laid out and how it moves. */
    fun place(o: Orb): OrbPlace = node(o).place

    private fun node(o: Orb): OrbStyle =
        o.visualState(visual) as? OrbStyle ?: OrbStyle(o).also { o.setVisualState(visual, it) }

    /** Lays [orbs] out again around [origin] in an ellipse of [aspect]: someone joined, left or moved. */
    fun relayout(orbs: Collection<Orb>, origin: GeoPoint?, aspect: Double) = layout.layout(orbs, origin, aspect)

    /** A packet sounds: it nudges the cloud's turning, and its sender [o], when known, off its ring. */
    fun kick(o: Orb?, strength: Float) {
        if (o != null) OrbitalField.kick(place(o), strength)
        turning.kick()
    }

    /**
     * Over [dtSeconds]: eases the scene-wide state toward the mood and the music, glides every orb toward its laid-out
     * place and depth, runs its low-battery flicker, then moves the orbital field along the scene's fresh edges.
     */
    fun step(scene: SceneModel, dtSeconds: Double) {
        stepField(scene, dtSeconds)
        val ease = 1 - exp(-dtSeconds / DEPTH_EASE_SECONDS)
        val glide = 1 - exp(-dtSeconds / RELAYOUT_GLIDE_SECONDS)
        val refAltitude = scene.meanAltitude
        for (o in scene.orbs) {
            val st = node(o)
            st.place.ease(ease, glide, refAltitude)
            st.step(o, dtSeconds)
        }
        if (OrbitalField.canStep(dtSeconds)) {
            val g = gravity
            OrbitalField.pullAlongEdges(
                scene.edges,
                { scene.edgeStrength(it) },
                { node -> scene.orb(node)?.let(::place) },
                scene.anchor?.node,
                g,
            )
            OrbitalField.advance(dtSeconds, scene.orbs, this, rotation.direction, g)
        }
    }

    private fun stepField(scene: SceneModel, dtSeconds: Double) {
        hueShift += (hueTarget - hueShift) * (1 - exp(-dtSeconds / HUE_TAU_SECONDS))
        padLevel += (padTarget - padLevel) * (1 - exp(-dtSeconds / PAD_TAU_SECONDS))
        swayRate += (swayTarget - swayRate) * (1 - exp(-dtSeconds / HUE_TAU_SECONDS))
        swayPhase = (swayPhase + SWAY_RATE * swayRate * dtSeconds).mod(2 * PI)
        val satTarget = if (scene.linked) 1.0 else UNLINKED_SATURATION
        saturation += (satTarget - saturation) * (1 - exp(-dtSeconds / SATURATION_TAU_SECONDS))
        clocks.step(dtSeconds, scene.params, scene.linked)
        turning.step(dtSeconds, scene.params, scene.turnScale)
        turning.easeGravity(dtSeconds, scene.params.gravity)
    }

    companion object {
        /** The gradient's sway reaches this share of the screen width either side of centre. */
        const val SWAY_WIDTH = 0.15

        /** Time constant of an orb's depth offset easing toward its signal and altitude. */
        const val DEPTH_EASE_SECONDS = 5.0

        /** Time constant of an orb gliding to a new laid-out place when another node joins or leaves. */
        const val RELAYOUT_GLIDE_SECONDS = 2.5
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
