package org.meshtastic.aether

import android.opengl.Matrix
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.visual.OrientationHold
import org.meshtastic.aether.visual.SpatialLayout
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "phonear"

/** A tracked upward plane at least this far under the camera is taken as the floor. */
private const val FLOOR_BELOW_CAMERA_METERS = 0.5f

/**
 * Frames to look for the floor before keeping the assumed eye height. Plane finding stays on: reconfiguring the session
 * pauses every anchor for seconds while it relocalizes.
 */
private const val FLOOR_SEARCH_FRAMES = 900

/**
 * While the camera tracks but the anchor waits to be found again, the cloud is held this long before it is anchored
 * afresh where the hold shows it.
 */
private const val ANCHOR_REGAIN_NANOS = 2_000_000_000L

/** A camera forward with less horizontal reach than this (looking at the floor or the sky) has no usable heading. */
private const val MIN_HEADING_REACH = 0.2f

/** A 4 by 4 matrix, column-major: [cell] reads it by row and column. */
private const val MATRIX_DIM = 4
private const val MATRIX_SIZE = MATRIX_DIM * MATRIX_DIM
private const val TRANSLATION_COL = 3

private fun FloatArray.cell(row: Int, col: Int): Float = this[col * MATRIX_DIM + row]

/** An upright pose at ([x], [y], [z]) turned [yawDegrees] about the vertical. */
private fun uprightPose(x: Float, y: Float, z: Float, yawDegrees: Float): Pose {
    val half = Math.toRadians(yawDegrees.toDouble()) / 2
    return Pose(floatArrayOf(x, y, z), floatArrayOf(0f, sin(half).toFloat(), 0f, cos(half).toFloat()))
}

/**
 * An anchor pose under the [camera] (world from camera, column-major) at [floorY], turned so the frame's -z (north) is
 * where the phone faces. Pointed at the floor or the sky, the top of the screen points where the person faces.
 */
private fun placementPose(camera: FloatArray, floorY: Float): Pose {
    var fx = -camera.cell(0, 2)
    var fz = -camera.cell(2, 2)
    if (hypot(fx, fz) < MIN_HEADING_REACH) {
        val sign = if (camera.cell(1, 2) < 0f) 1f else -1f
        fx = sign * camera.cell(0, 1)
        fz = sign * camera.cell(2, 1)
    }
    val yaw = SpatialLayout.facingYawDegrees(fx, fz)
    return uprightPose(camera.cell(0, TRANSLATION_COL), floorY, camera.cell(2, TRANSLATION_COL), yaw)
}

/**
 * Radians clockwise from the cloud's north that the phone faces, from [viewModel] (camera from cloud, column-major),
 * so the music turns with the room. Pointed at the floor or the sky, the top of the screen is where the person faces.
 */
internal fun headingOf(viewModel: FloatArray): Float {
    var fx = -viewModel.cell(2, 0)
    var fz = -viewModel.cell(2, 2)
    if (hypot(fx, fz) < MIN_HEADING_REACH) {
        val sign = if (viewModel.cell(2, 1) > 0f) 1f else -1f
        fx = sign * viewModel.cell(1, 0)
        fz = sign * viewModel.cell(1, 2)
    }
    return atan2(fx, -fz)
}

/** A tracked upward-facing plane that no larger plane has swallowed. */
private val Plane.isFloorCandidate: Boolean
    get() = type == Plane.Type.HORIZONTAL_UPWARD_FACING && trackingState == TrackingState.TRACKING && subsumedBy == null

/** Looks once for the floor under the phone, giving up after [FLOOR_SEARCH_FRAMES]. */
internal class FloorSearch {
    var locked = false
        private set
    private var frames = 0

    fun reset() {
        locked = false
        frames = 0
    }

    /** The height of the first tracked floor under a camera at [cameraY]; null while searching and after giving up. */
    fun scan(frame: Frame, cameraY: Float): Float? {
        var floor = Float.NaN
        for (plane in frame.getUpdatedTrackables(Plane::class.java)) {
            if (!plane.isFloorCandidate) continue
            val y = plane.centerPose.ty()
            if (y <= cameraY - FLOOR_BELOW_CAMERA_METERS && (floor.isNaN() || y < floor)) floor = y
        }
        if (floor.isNaN() && ++frames < FLOOR_SEARCH_FRAMES) return null
        locked = true
        return floor.takeUnless { it.isNaN() }
    }
}

/**
 * Where the cloud hangs: an ARCore anchor under the phone on the first tracked frame, moved to the floor once it is
 * found, and an [OrientationHold] that keeps the cloud in view on the phone's rotation sensor while ARCore can't track.
 * The anchor is set again where the hold left the cloud once tracking returns.
 */
internal class ArPlacement(private val session: Session, private val rotation: ArRotation) {
    private val hold = OrientationHold()
    private val sensorOnly = OrientationHold()
    private val floorSearch = FloorSearch()
    private var anchor: Anchor? = null
    private var anchorLostAt = 0L
    private var hasShown = false
    private var last = ArShown.NONE
    private var loggedCamera: TrackingState? = null
    private var loggedAnchor: TrackingState? = null

    /** The camera and the cloud's model matrix last drawn, in one world: a new anchor keeps the cloud there. */
    private val shownCamera = FloatArray(MATRIX_SIZE)
    private val shownModel = FloatArray(MATRIX_SIZE)
    private val view = FloatArray(MATRIX_SIZE)
    private val tilt = FloatArray(MATRIX_SIZE)
    private val anchorWorld = FloatArray(MATRIX_SIZE)
    private val carryInverse = FloatArray(MATRIX_SIZE)
    private val carryRelative = FloatArray(MATRIX_SIZE)
    private val carryWorld = FloatArray(MATRIX_SIZE)

    /** The cloud in the camera's frame after [advance] returns something other than [ArShown.NONE]. */
    val viewModel = FloatArray(MATRIX_SIZE)

    /**
     * Moves the cloud for this [frame] and says what it is drawn from. After a pause ([restart]) the cloud is placed
     * again around the phone as it is now rather than waiting for the old anchor to relocalize; when ARCore stops the
     * anchor for good, a new one keeps the cloud where it was.
     */
    fun advance(frame: Frame, camera: Camera, turns: Int, restart: Boolean): ArShown {
        val anchorState = anchor?.trackingState
        if (camera.trackingState != loggedCamera || anchorState != loggedAnchor) {
            loggedCamera = camera.trackingState
            loggedAnchor = anchorState
            Log.i(TAG, "camera ${camera.trackingState} (${camera.trackingFailureReason}), anchor $anchorState")
        }
        if (restart) {
            hold.reset()
            hasShown = false
            dropAnchor()
        } else if (anchorState == TrackingState.STOPPED) {
            dropAnchor()
        }
        val sensed = rotation.read()
        val tracked = camera.trackingState == TrackingState.TRACKING && followTracked(frame, camera, turns, sensed)
        val state = if (tracked) ArShown.TRACKED else held(camera, turns, sensed)
        if (state != ArShown.NONE) Matrix.multiplyMM(viewModel, 0, view, 0, shownModel, 0)
        last = state
        return state
    }

    /** True when the anchor tracks and the cloud is drawn from it. */
    private fun followTracked(frame: Frame, camera: Camera, turns: Int, sensed: Boolean): Boolean {
        val pose = camera.displayOrientedPose
        if (anchor == null) anchorAt(pose)
        val placed = anchor
        if (placed != null && placed.trackingState == TrackingState.TRACKING) {
            if (!floorSearch.locked) settleFloor(frame, pose, placed)
            val current = anchor ?: placed
            if (current.trackingState == TrackingState.TRACKING) {
                anchorLostAt = 0L
                current.pose.toMatrix(shownModel, 0)
                pose.toMatrix(shownCamera, 0)
                if (sensed) hold.tracked(shownCamera, rotation.device, turns)
                hasShown = true
                camera.getViewMatrix(view, 0)
                if (sensed && last != ArShown.TRACKED) logTilt(turns)
                return true
            }
        }
        // The camera tracks but the anchor waits to be found again: hold the cloud, then anchor it afresh.
        if (anchorLostAt == 0L) {
            anchorLostAt = frame.timestamp
        } else if (hasShown && frame.timestamp - anchorLostAt > ANCHOR_REGAIN_NANOS) {
            Log.i(TAG, "anchor not found again; placing it where the cloud is held")
            dropAnchor()
        }
        return false
    }

    /** The cloud held on the phone's turn alone, or [ArShown.NONE] until the rotation sensor has reported. */
    private fun held(camera: Camera, turns: Int, sensed: Boolean): ArShown {
        if (!sensed) return ArShown.NONE
        hold.held(rotation.device, turns, shownCamera)
        if (!hasShown) {
            val floorY = shownCamera.cell(1, TRANSLATION_COL) - SpatialLayout.EYE_METERS.toFloat()
            placementPose(shownCamera, floorY).toMatrix(shownModel, 0)
            hasShown = true
        }
        Matrix.invertM(view, 0, shownCamera, 0)
        return when (camera.trackingFailureReason) {
            TrackingFailureReason.NONE -> ArShown.SETTLING
            TrackingFailureReason.INSUFFICIENT_LIGHT -> ArShown.HELD_DARK
            else -> ArShown.HELD
        }
    }

    private fun dropAnchor() {
        anchor?.detach()
        anchor = null
        anchorLostAt = 0L
        floorSearch.reset()
    }

    /**
     * An anchor pose for the tracked [camera] (world from camera, column-major) that keeps the cloud where it was last
     * drawn relative to the phone, kept upright.
     */
    private fun carriedPose(camera: FloatArray): Pose {
        Matrix.invertM(carryInverse, 0, shownCamera, 0)
        Matrix.multiplyMM(carryRelative, 0, carryInverse, 0, shownModel, 0)
        Matrix.multiplyMM(carryWorld, 0, camera, 0, carryRelative, 0)
        val yaw = SpatialLayout.facingYawDegrees(-carryWorld.cell(0, 2), -carryWorld.cell(2, 2))
        val at = TRANSLATION_COL
        return uprightPose(carryWorld.cell(0, at), carryWorld.cell(1, at), carryWorld.cell(2, at), yaw)
    }

    private fun anchorAt(pose: Pose) {
        val world = anchorWorld
        pose.toMatrix(world, 0)
        val at = if (hasShown) {
            carriedPose(world)
        } else {
            placementPose(world, pose.ty() - SpatialLayout.EYE_METERS.toFloat())
        }
        anchor = createAnchor(at, "anchor creation")
    }

    /** ARCore refuses an anchor while the session is paused or the camera is not tracking, or when it has too many. */
    private fun createAnchor(pose: Pose, what: String): Anchor? = try {
        session.createAnchor(pose)
    } catch (e: IllegalStateException) {
        failedAnchor(what, e)
    } catch (e: NotTrackingException) {
        failedAnchor(what, e)
    } catch (e: ResourceExhaustedException) {
        failedAnchor(what, e)
    } catch (e: FatalException) {
        failedAnchor(what, e)
    }

    private fun failedAnchor(what: String, e: Exception): Anchor? {
        Log.w(TAG, "$what failed: $e")
        return null
    }

    /** Moves the cloud onto the first tracked floor under the phone, once. */
    private fun settleFloor(frame: Frame, pose: Pose, placed: Anchor) {
        val floor = floorSearch.scan(frame, pose.ty())
        if (floor == null) {
            if (floorSearch.locked) Log.i(TAG, "no floor found; keeping the assumed eye height")
            return
        }
        val at = placed.pose
        val moved = createAnchor(Pose(floatArrayOf(at.tx(), floor, at.tz()), at.rotationQuaternion), "floor anchor")
        if (moved != null) {
            anchor = moved
            placed.detach()
            Log.i(TAG, "floor at ${pose.ty() - floor} m under the phone")
        }
    }

    /** How far the sensor's idea of up strays from ARCore's in the camera's axes as tracking starts. */
    private fun logTilt(turns: Int) {
        sensorOnly.held(rotation.device, turns, tilt)
        Log.d(TAG) {
            var strayed = 0f
            for (axis in 0..2) {
                val d = tilt.cell(1, axis) - shownCamera.cell(1, axis)
                strayed += d * d
            }
            "sensor up strays ${"%.3f".format(sqrt(strayed))} from tracking (turns $turns)"
        }
    }
}
