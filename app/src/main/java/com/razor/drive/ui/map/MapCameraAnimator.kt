package com.razor.drive.ui.map

import android.view.Choreographer
import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.approach
import com.razor.drive.model.isCloseTo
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
 * and route overviews use the plain center.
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

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos -> onFrame(frameTimeNanos) }

    /** Call after the drive state changes. */
    fun onDriveStateChanged() = retarget()

    /** Call after a recenter request. */
    fun onRecenterRequested() = retarget()

    /** Call after the map view mode or Auto zoom setting changes. */
    fun onCameraSettingsChanged() = retarget()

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
        applyViewportPadding()
        if (running) return
        if (current.isCloseTo(target)) {
            current = target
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
        val arrived = current.isCloseTo(target)
        val pose = if (arrived) target else current
        current = pose
        map.moveCamera(CameraUpdateFactory.newCameraPosition(pose.toMapLibre()))

        if (arrived) {
            running = false
        } else {
            running = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    /**
     * Pads the viewport in the driving view so the camera target (the puck) sits low on the screen
     * and left of the bottom-right speed HUD: top padding moves the target down and right padding
     * moves it left. Any other view keeps zero padding, so the target stays in the middle of the map.
     */
    @Suppress("DEPRECATION") // MapLibre 13 still ships only this int-based setPadding; it has no replacement yet.
    private fun applyViewportPadding() {
        val padding = if (controller.anchorsPuck) {
            drivingViewportPadding(
                widthPx = map.width.roundToInt(),
                heightPx = map.height.roundToInt(),
                tuning = controller.tuning,
            )
        } else {
            intArrayOf(0, 0, 0, 0)
        }
        if (padding.contentEquals(appliedPadding)) return
        appliedPadding = padding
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
        const val MAX_FRAME_SECONDS = 0.1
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
