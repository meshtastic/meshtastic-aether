package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Where the cloud sits around a viewer who stands on the anchor, in metres. The axes are the ones WebXR, ARKit and
 * ARCore share: x right, y up, z toward the viewer's back, with the floor at y 0 and the anchor at the origin. East is
 * +x and north is -z, so a node due north is straight ahead as a session starts.
 */
object SpatialLayout {
    /** A node at the layout's centre stands this far from the viewer, never inside their head... */
    const val NEAR_METERS = 1.2

    /** ...and one at its rim this far. */
    const val FAR_METERS = 4.5

    /** The height the cloud's plane floats at. */
    const val EYE_METERS = 1.4

    /** How far above or below that plane an orb with depth 1 sits. */
    const val HEIGHT_REACH_METERS = 1.0

    /** No orb sinks closer to the floor than this. */
    const val MIN_HEIGHT_METERS = 0.2

    /** One scene radius of the flat view, for sprite sizes. */
    const val SIZE_METERS = 2.0

    /** The anchor ring's radius on the floor around the viewer, breathing from 0.9 to 1.1 of it. */
    const val ANCHOR_RING_METERS = 0.3

    /** The ring is drawn as this many straight segments. */
    const val RING_SEGMENTS = 48

    /**
     * The flat scene's radius on a typical window, in dp; it turns the flat scene's dp stroke widths into metres at the
     * same share of the cloud, [SIZE_METERS] for one scene radius.
     */
    private const val FLAT_RADIUS_DP = 360.0

    const val METERS_PER_DP = SIZE_METERS / FLAT_RADIUS_DP

    /**
     * The haze is a band of this many halos at eye height around the viewer, [FAR_METERS] out behind the cloud, close
     * enough that neighbours overlap and the band reads as one glow.
     */
    const val HAZE_SPRITES = 8

    /**
     * Nothing a spatial view draws sits farther than this from the viewer's eyes: the cloud's rim with room for its
     * breath and its height, and a dome of stars of about that radius. A sprite's or ring's own size may reach past it.
     */
    const val REACH_METERS = 5.0

    /** A point a spatial view draws at is finite, on or above the floor and within [REACH_METERS] of the eyes. */
    fun inReach(x: Float, y: Float, z: Float): Boolean {
        val dy = y - EYE_METERS
        val squared = x * x + dy * dy + z * z
        // NaN fails every comparison and infinity is past any reach, so this one test also asks for finite values.
        return y >= 0f && squared <= REACH_METERS * REACH_METERS
    }

    /** A layout point this close to the centre has no bearing and is placed due north. */
    private const val NO_BEARING = 1e-9

    /**
     * Degrees to turn the frame about +y (counter-clockwise seen from above) so its -z, north, points along a viewer's
     * horizontal facing ([forwardX], [forwardZ]).
     */
    fun facingYawDegrees(forwardX: Float, forwardZ: Float): Float =
        (atan2(-forwardX.toDouble(), -forwardZ.toDouble()) * DEGREES_PER_RADIAN).toFloat()

    private const val DEGREES_PER_RADIAN = 180.0 / PI

    /** Metres from the viewer for a point [layoutRadius] (0..1) from the layout's centre. */
    fun distance(layoutRadius: Double): Double =
        NEAR_METERS + (FAR_METERS - NEAR_METERS) * layoutRadius.coerceIn(0.0, 1.0)

    /**
     * Writes the place of the layout point ([x] east, [y] south, [z] toward the flat view's camera when negative) into
     * [out] as x, y, z metres; [breath] swells the distance. Returns the layout radius, clamped to 0..1.
     */
    fun place(x: Double, y: Double, z: Double, breath: Double, out: FloatArray): Double {
        val r = hypot(x, y)
        val d = distance(r) * breath
        val east = if (r < NO_BEARING) 0.0 else x / r
        val south = if (r < NO_BEARING) -1.0 else y / r
        out[0] = (east * d).toFloat()
        out[1] = (EYE_METERS - z * HEIGHT_REACH_METERS).coerceAtLeast(MIN_HEIGHT_METERS).toFloat()
        out[2] = (south * d).toFloat()
        return r.coerceIn(0.0, 1.0)
    }
}
