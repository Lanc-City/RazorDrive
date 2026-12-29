package com.razor.drive.ui.map

import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.normalizeBearing

/**
 * Tunable values for the browsing and driving camera behavior.
 *
 * @property enterDrivingSpeedMph Speed at which the camera switches to the 3D heading-up driving view.
 * @property exitDrivingSpeedMph Speed below which the camera returns to the flat 2D browsing view.
 * Lower than [enterDrivingSpeedMph] so the view does not flap around the threshold.
 * @property defaultBrowsingPose Flat, north-up pose used while browsing before any location fix arrives.
 * @property drivingTilt Camera pitch in degrees for the 3D driving view.
 * @property drivingZoom Zoom level for the driving view.
 * @property followTimeConstantSeconds Smoothing time constant for continuous follow updates while driving.
 * @property transitionTimeConstantSeconds Smoothing time constant for browsing/driving transitions and recentering.
 */
data class CameraTuning(
    val enterDrivingSpeedMph: Float = 10f,
    val exitDrivingSpeedMph: Float = 6f,
    val defaultBrowsingPose: CameraPose = CameraPose(
        target = DefaultLocation,
        zoom = 15.5,
        tilt = 0.0,
        bearing = 0.0,
    ),
    val drivingTilt: Double = 55.0,
    val drivingZoom: Double = 17.0,
    val followTimeConstantSeconds: Double = 0.30,
    val transitionTimeConstantSeconds: Double = 0.55,
) {
    init {
        require(enterDrivingSpeedMph > 0f) { "enterDrivingSpeedMph must be positive" }
        require(exitDrivingSpeedMph <= enterDrivingSpeedMph) {
            "exitDrivingSpeedMph must not exceed enterDrivingSpeedMph"
        }
        require(followTimeConstantSeconds > 0.0 && transitionTimeConstantSeconds > 0.0) {
            "time constants must be positive"
        }
    }
}

/**
 * Decides where the map camera should be. Pure Kotlin: it does not touch MapLibre or Android.
 *
 * - Browsing: flat 2D (tilt = 0) and north-up (bearing = 0). While following, the camera sits on the
 *   location. After a user gesture it stays where the user left the map until [recenter].
 * - Driving: 3D heading-up view (tilt = [CameraTuning.drivingTilt], bearing = heading) centered on the
 *   location. It starts when navigating or moving at [CameraTuning.enterDrivingSpeedMph] or faster, and
 *   ends when not navigating and slower than [CameraTuning.exitDrivingSpeedMph].
 * - Overview: a free pose chosen by the app, for example to fit a route preview. It pauses following
 *   until [recenter] or until driving starts.
 *
 * The desired pose is a target only. [MapCameraAnimator] moves the real camera smoothly toward it.
 */
class CameraController(val tuning: CameraTuning = CameraTuning()) {

    /** Current camera mode: [CameraMode.BROWSING] or [CameraMode.DRIVING]. */
    var mode: CameraMode = CameraMode.BROWSING
        private set

    /** True while the camera automatically follows the driver and heading. */
    var isFollowing: Boolean = true
        private set

    /**
     * Increments whenever the camera must make a transition (mode change, first real fix, or recenter)
     * instead of a routine follow update. The animator uses a slower smoothing constant when this value changes.
     */
    var transitionId: Long = 0L
        private set

    private var driveState: DriveState = DriveState()
    private var browsingZoom: Double = tuning.defaultBrowsingPose.zoom
    private var freePose: CameraPose = tuning.defaultBrowsingPose

    /** The pose the camera should move toward now. */
    val desiredPose: CameraPose
        get() {
            if (!isFollowing) return freePose
            val fix = driveState.fix ?: return browsePose(tuning.defaultBrowsingPose.target)
            return when (mode) {
                CameraMode.DRIVING -> CameraPose(
                    target = fix,
                    zoom = tuning.drivingZoom,
                    tilt = tuning.drivingTilt,
                    bearing = normalizeBearing(driveState.headingDegrees.toDouble()),
                )
                CameraMode.BROWSING -> browsePose(fix)
            }
        }

    private fun browsePose(target: GeoPoint): CameraPose = CameraPose(
        target = target,
        zoom = browsingZoom,
        tilt = tuning.defaultBrowsingPose.tilt,
        bearing = tuning.defaultBrowsingPose.bearing,
    )

    /**
     * Feeds a new location and navigation snapshot.
     *
     * The first real fix replaces the default viewing location, so a following camera eases over to
     * the device position. Entering driving mode re-engages following. Leaving driving mode keeps the
     * current follow state: a driver who panned away to browse stays free, a following camera eases
     * into the flat browse view.
     */
    fun onDriveState(state: DriveState) {
        val hadFix = driveState.fix != null
        driveState = state
        val hasFix = state.fix != null
        val nextMode = when {
            !hasFix -> CameraMode.BROWSING
            mode == CameraMode.DRIVING && (state.isNavigating || state.speedMph >= tuning.exitDrivingSpeedMph) ->
                CameraMode.DRIVING
            mode == CameraMode.BROWSING && (state.isNavigating || state.speedMph >= tuning.enterDrivingSpeedMph) ->
                CameraMode.DRIVING
            else -> CameraMode.BROWSING
        }
        if (nextMode != mode) {
            mode = nextMode
            if (nextMode == CameraMode.DRIVING) {
                isFollowing = true
            }
            transitionId++
            return
        }
        if (!hadFix && hasFix && isFollowing) {
            // First real fix: glide from the default view to the device location.
            transitionId++
        }
    }

    /** The user started a map gesture at [pose]. The camera stops following until [recenter]. */
    fun onUserGesture(pose: CameraPose) {
        isFollowing = false
        freePose = pose
        if (mode == CameraMode.BROWSING) {
            browsingZoom = pose.zoom
        }
    }

    /** The map settled after a user gesture. Store the pose so the camera stays there. */
    fun onUserCameraSettled(pose: CameraPose) {
        if (isFollowing) return
        freePose = pose
        if (mode == CameraMode.BROWSING) {
            browsingZoom = pose.zoom
        }
    }

    /**
     * Re-engages following. In browsing mode the camera eases back to the flat 2D pose around the
     * location. In driving mode it eases back to the 3D heading-up view.
     */
    fun recenter() {
        if (isFollowing) return
        isFollowing = true
        transitionId++
    }

    /**
     * Stops following and moves the camera to an overview [pose], for example to fit a route preview.
     * Overviews use the flat, north-up orientation of the browsing pose. [recenter] returns to the driver.
     */
    fun showOverview(pose: CameraPose) {
        isFollowing = false
        freePose = pose.copy(
            tilt = tuning.defaultBrowsingPose.tilt,
            bearing = tuning.defaultBrowsingPose.bearing,
        )
        transitionId++
    }
}
