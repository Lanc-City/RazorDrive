package com.razor.drive.ui.map

import android.view.Choreographer
import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.approach
import com.razor.drive.model.isCloseTo
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/**
 * Moves the MapLibre camera smoothly toward [CameraController.desiredPose].
 *
 * Every display frame the camera covers a fixed fraction of the remaining distance (exponential
 * smoothing). Motion therefore starts immediately, eases out, and turns headings the short way. The
 * frame loop stops by itself when the camera reaches the target pose.
 *
 * In the driving view the map viewport gets asymmetric top and right padding from
 * [drivingViewportPadding], so the camera target (the location puck) rests low on the screen at
 * [CameraTuning.drivingAnchorFraction] of its height and slightly left of center. The road ahead
 * fills the upper and middle screen, clear of the trip bar and the bottom-right speed HUD. Browsing
 * and route overviews use the plain center. A padding change is eased with the same smoothing as
 * the camera pose, so switching from a route overview into active guidance does not jump the map.
 */
class MapCameraAnimator(
    private val map: MapLibreMap,
    private val controller: CameraController,
) {
    private val choreographer = Choreographer.getInstance()

    private var current: CameraPose = map.cameraPose()
    private var target: CameraPose = current
    private var timeConstantSeconds: Double = controller.tuning.followTimeConstantSeconds
    private var lastTransitionId: Long = controller.transitionId
    private var lastFrameNanos: Long = 0L
    private var running: Boolean = false
    private var appliedPadding: IntArray = intArrayOf(0, 0, 0, 0)
    private var targetPadding: IntArray = intArrayOf(0, 0, 0, 0)
    private var currentPadding: DoubleArray = DoubleArray(4)

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos -> onFrame(frameTimeNanos) }

    /** Call after the drive state changes. */
    fun onDriveStateChanged() = retarget()

    /** Call after a recenter request. */
    fun onRecenterRequested() = retarget()

    /** Call after the map view mode or Auto zoom setting changes. */
    fun onCameraSettingsChanged() = retarget()

    /** Call when the map view changes size, so the driving viewport padding is recalculated. */
    fun onViewportChanged() = retarget()

    /**
     * Call after [CameraController.showOverview] set a new overview pose. The camera animates to the
     * overview even though following is paused for it.
     */
    fun onOverviewRequested() = retarget()

    /** Call when MapLibre reports the start of a user gesture. Cancels any running motion. */
    fun onUserGestureStarted() {
        stop()
        val pose = map.cameraPose()
        controller.onUserGesture(pose)
        current = pose
        target = pose
        lastTransitionId = controller.transitionId
    }

    /** Call when MapLibre becomes idle. Stores the camera pose after a user gesture. */
    fun onCameraIdle() {
        // Ignore idle events while an animation is in flight, so a stale idle cannot retarget it.
        if (running || controller.isFollowing) return
        val pose = map.cameraPose()
        controller.onUserCameraSettled(pose)
        current = pose
        target = pose
    }

    /** Moves the animation baseline to [pose] without animating. Use after placing the camera directly. */
    fun resetTo(pose: CameraPose) {
        stop()
        current = pose
        target = pose
        lastTransitionId = controller.transitionId
        targetPadding = desiredViewportPadding()
        for (index in 0 until PADDING_SIDES) currentPadding[index] = targetPadding[index].toDouble()
        applyPadding(targetPadding.copyOf())
    }

    /** Stops the frame loop. Call before the MapView is destroyed. */
    fun release() = stop()

    private fun retarget() {
        val transitioned = controller.transitionId != lastTransitionId
        lastTransitionId = controller.transitionId
        target = controller.desiredPose
        timeConstantSeconds = if (transitioned) {
            controller.tuning.transitionTimeConstantSeconds
        } else {
            controller.tuning.followTimeConstantSeconds
        }
        targetPadding = desiredViewportPadding()
        if (running) return
        if (poseSettled(current) && paddingSettled()) {
            current = target
            snapPadding()
            return
        }
        lastFrameNanos = 0L
        running = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun onFrame(frameTimeNanos: Long) {
        // A running animation always heads to [target]. Following pauses (user gesture) stop the loop
        // in [onUserGestureStarted], and overview poses animate while following stays paused.
        val dtSeconds = if (lastFrameNanos == 0L) {
            DEFAULT_FIRST_FRAME_SECONDS
        } else {
            ((frameTimeNanos - lastFrameNanos) / NANOS_PER_SECOND)
                .coerceIn(MIN_FRAME_SECONDS, MAX_FRAME_SECONDS)
        }
        lastFrameNanos = frameTimeNanos

        val alpha = (1.0 - exp(-dtSeconds / timeConstantSeconds)).toFloat()
        current = current.approach(target, alpha)
        val poseArrived = poseSettled(current)
        val pose = if (poseArrived) target else current
        current = pose
        val paddingArrived = approachPadding(alpha.toDouble())
        applyPadding(currentPaddingInts())
        map.moveCamera(CameraUpdateFactory.newCameraPosition(pose.toMapLibre()))

        if (poseArrived && paddingArrived) {
            running = false
        } else {
            running = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    /**
     * True when [pose] has reached [target] closely enough to stop animating. The thresholds are
     * much tighter than [isCloseTo] defaults: at low speed the puck moves only a few centimeters
     * per frame, and the looser default would snap the camera forward in small steps instead of
     * easing after the puck.
     */
    private fun poseSettled(pose: CameraPose): Boolean = pose.isCloseTo(
        target,
        positionEpsilon = POSITION_SETTLE_DEGREES,
        zoomEpsilon = ZOOM_SETTLE_EPSILON,
        angleEpsilon = ANGLE_SETTLE_DEGREES,
    )

    /**
     * Viewport padding for the current camera mode: top and right padding in the driving view so
     * the puck sits low and left of the bottom-right speed HUD, and zero elsewhere so the target
     * stays in the middle of the map.
     */
    private fun desiredViewportPadding(): IntArray =
        if (controller.anchorsPuck) {
            drivingViewportPadding(
                widthPx = map.width.roundToInt(),
                heightPx = map.height.roundToInt(),
                tuning = controller.tuning,
            )
        } else {
            intArrayOf(0, 0, 0, 0)
        }

    /** Eases the current padding toward [targetPadding] by [alpha]. Returns true when settled. */
    private fun approachPadding(alpha: Double): Boolean {
        var arrived = true
        for (index in 0 until PADDING_SIDES) {
            val goal = targetPadding[index].toDouble()
            val next = currentPadding[index] + (goal - currentPadding[index]) * alpha
            if (abs(goal - next) < PADDING_SETTLE_PX) {
                currentPadding[index] = goal
            } else {
                currentPadding[index] = next
                arrived = false
            }
        }
        return arrived
    }

    private fun currentPaddingInts(): IntArray =
        IntArray(PADDING_SIDES) { index -> currentPadding[index].roundToInt().coerceAtLeast(0) }

    private fun paddingSettled(): Boolean {
        if (!appliedPadding.contentEquals(targetPadding)) return false
        for (index in 0 until PADDING_SIDES) {
            if (currentPadding[index] != targetPadding[index].toDouble()) return false
        }
        return true
    }

    private fun snapPadding() {
        for (index in 0 until PADDING_SIDES) currentPadding[index] = targetPadding[index].toDouble()
        applyPadding(targetPadding.copyOf())
    }

    @Suppress("DEPRECATION") // MapLibre 13 still ships only this int-based setPadding; it has no replacement yet.
    private fun applyPadding(padding: IntArray) {
        if (padding.contentEquals(appliedPadding)) return
        appliedPadding = padding.copyOf()
        map.setPadding(padding[0], padding[1], padding[2], padding[3])
    }

    private fun stop() {
        if (!running) return
        choreographer.removeFrameCallback(frameCallback)
        running = false
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val DEFAULT_FIRST_FRAME_SECONDS = 0.008
        const val MIN_FRAME_SECONDS = 0.001
        // Large enough for a slow frame, so the camera keeps its full motion and does not step.
        const val MAX_FRAME_SECONDS = 0.25
        const val POSITION_SETTLE_DEGREES = 1e-7
        const val ZOOM_SETTLE_EPSILON = 1e-5
        const val ANGLE_SETTLE_DEGREES = 0.005
        const val PADDING_SIDES = 4
        const val PADDING_SETTLE_PX = 0.5
    }
}

/** Converts a MapLibre camera position to a [CameraPose]. A missing target maps to (0, 0). */
fun CameraPosition.toCameraPose(): CameraPose {
    val center = target ?: LatLng(0.0, 0.0)
    return CameraPose(
        target = GeoPoint(latitude = center.latitude, longitude = center.longitude),
        zoom = zoom,
        tilt = tilt,
        bearing = bearing,
    )
}

/** Converts a [CameraPose] to a MapLibre [CameraPosition]. */
fun CameraPose.toMapLibre(): CameraPosition = CameraPosition.Builder()
    .target(LatLng(target.latitude, target.longitude))
    .zoom(zoom)
    .tilt(tilt)
    .bearing(bearing)
    .build()

private fun MapLibreMap.cameraPose(): CameraPose = cameraPosition.toCameraPose()
