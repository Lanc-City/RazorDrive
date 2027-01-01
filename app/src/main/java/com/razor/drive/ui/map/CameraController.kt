package com.razor.drive.ui.map

import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.MapViewMode
import com.razor.drive.model.normalizeBearing
import kotlin.math.roundToInt

/**
 * Tunable values for the browsing and driving camera behavior.
 *
 * @property enterDrivingSpeedMph Speed at which free driving counts as driving at speed. Rising
 * past it re-engages camera following, as driving begins. It never changes the driving view: the
 * 3D driving view is already active whenever a location fix exists.
 * @property exitDrivingSpeedMph Speed below which the driving-at-speed state ends, with hysteresis
 * against [enterDrivingSpeedMph]. It never flattens or widens the driving view.
 * @property defaultBrowsingPose Flat, north-up pose used before any location fix arrives.
 * @property drivingTilt Camera pitch in degrees for the 3D driving view. The forward tilt keeps the
 * road ahead visible above the puck.
 * @property drivingZoomSlow Closest driving zoom, used when stopped, slow, or at city turn
 * approaches. This is the Waze-style close-up city view.
 * @property drivingZoomFast Widest driving zoom, used at [drivingZoomSpeedMph] and above. The highway
 * view stays close and never pulls back to an overview.
 * @property drivingZoomSpeedMph Speed at which the driving zoom reaches [drivingZoomFast]. Higher
 * speeds keep [drivingZoomFast], so the zoom-out is capped.
 * @property navigationZoomBoost Extra zoom levels added during active navigation, on top of the
 * driving zoom, so the active route and puck stay slightly closer. Must be between 0.5 and 1.0.
 * @property drivingAnchorFraction Height of the puck's resting place in the driving view, as a
 * fraction of the map height from the top. 0.5 is the middle; 0.72 places the puck low in the
 * viewport, above the trip bar and bottom sheet, with the road ahead filling the upper and middle
 * part of the screen.
 * @property drivingLateralAnchorFraction Horizontal resting place of the puck in the driving view,
 * as a fraction of the map width from the left. 0.5 is the center; 0.46 shifts the puck slightly
 * left so it stays clear of the bottom-right MPH and speed limit cluster.
 * @property autoTiltMinZoom Lowest following zoom where Auto mode still tilts the map. Below this
 * zoom the Auto view stays flat, so a zoomed-out map is easy to read.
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
    val drivingTilt: Double = PhoneNavCameraConfig.DRIVING_TILT_DEGREES,
    val drivingZoomSlow: Double = PhoneNavCameraConfig.DRIVING_ZOOM_SLOW,
    val drivingZoomFast: Double = PhoneNavCameraConfig.DRIVING_ZOOM_FAST,
    val drivingZoomSpeedMph: Float = PhoneNavCameraConfig.DRIVING_ZOOM_SPEED_MPH,
    val navigationZoomBoost: Double = PhoneNavCameraConfig.NAVIGATION_ZOOM_BOOST,
    val drivingAnchorFraction: Double = PhoneNavCameraConfig.DRIVING_ANCHOR_FRACTION,
    val drivingLateralAnchorFraction: Double = PhoneNavCameraConfig.DRIVING_LATERAL_ANCHOR_FRACTION,
    val autoTiltMinZoom: Double = PhoneNavCameraConfig.AUTO_TILT_MIN_ZOOM,
    val followTimeConstantSeconds: Double = 0.30,
    val transitionTimeConstantSeconds: Double = 0.55,
) {
    init {
        require(enterDrivingSpeedMph > 0f) { "enterDrivingSpeedMph must be positive" }
        require(exitDrivingSpeedMph <= enterDrivingSpeedMph) {
            "exitDrivingSpeedMph must not exceed enterDrivingSpeedMph"
        }
        require(drivingZoomFast > 0.0 && drivingZoomSlow >= drivingZoomFast) {
            "drivingZoomSlow must be at least drivingZoomFast, and both must be positive"
        }
        require(drivingZoomFast >= MIN_DRIVING_ZOOM) {
            "drivingZoomFast must stay at least $MIN_DRIVING_ZOOM so highway driving stays close"
        }
        require(drivingZoomSpeedMph > 0f) { "drivingZoomSpeedMph must be positive" }
        require(navigationZoomBoost in 0.5..1.0) {
            "navigationZoomBoost must be between 0.5 and 1.0 zoom levels"
        }
        require(drivingAnchorFraction in 0.5..0.85) {
            "drivingAnchorFraction must keep the puck in the lower half of the map"
        }
        require(drivingLateralAnchorFraction in 0.35..0.5) {
            "drivingLateralAnchorFraction must keep the puck at or left of the horizontal center"
        }
        require(autoTiltMinZoom >= 0.0) { "autoTiltMinZoom must not be negative" }
        require(followTimeConstantSeconds > 0.0 && transitionTimeConstantSeconds > 0.0) {
            "time constants must be positive"
        }
    }

    /**
     * Zoom for the driving view at [speedMph]. It starts at the close-up [drivingZoomSlow] when
     * stopped and widens in a straight line to [drivingZoomFast] at [drivingZoomSpeedMph]. Faster
     * speeds and any value past 100 percent stay at [drivingZoomFast], so the zoom-out is capped
     * and highway driving never pulls back to an overview.
     */
    fun drivingZoomFor(speedMph: Float): Double {
        val fraction = (speedMph / drivingZoomSpeedMph).coerceIn(0f, 1f).toDouble()
        val zoom = drivingZoomSlow + (drivingZoomFast - drivingZoomSlow) * fraction
        return zoom.coerceAtLeast(maxOf(drivingZoomFast, MIN_DRIVING_ZOOM))
    }

    /** Zoom for active navigation at [speedMph]: closer by [navigationZoomBoost] than free driving. */
    fun navigationZoomFor(speedMph: Float): Double = drivingZoomFor(speedMph) + navigationZoomBoost

    companion object {
        /** Widest zoom the driving view may use, even on a highway. Below this the view is an overview. */
        const val MIN_DRIVING_ZOOM = PhoneNavCameraConfig.MIN_DRIVING_ZOOM
    }
}

/**
 * Pixel padding `[left, top, right, bottom]` for the driving viewport that places the camera target
 * (the puck) at [CameraTuning.drivingLateralAnchorFraction] of the width from the left and
 * [CameraTuning.drivingAnchorFraction] of the height from the top.
 *
 * Top padding pushes the target lower on the screen and right padding pushes it left, so the road
 * ahead fills the upper and middle screen and the puck stays clear of the bottom-right speed HUD.
 * The padding is asymmetric: only the top and right sides are padded.
 */
fun drivingViewportPadding(
    widthPx: Int,
    heightPx: Int,
    tuning: CameraTuning = CameraTuning(),
): IntArray {
    if (widthPx <= 0 || heightPx <= 0) return intArrayOf(0, 0, 0, 0)
    val top = (heightPx * (2.0 * tuning.drivingAnchorFraction - 1.0)).roundToInt().coerceAtLeast(0)
    val right = (widthPx * (1.0 - 2.0 * tuning.drivingLateralAnchorFraction)).roundToInt().coerceAtLeast(0)
    return intArrayOf(0, top, right, 0)
}

/**
 * Decides where the map camera should be. Pure Kotlin: it does not touch MapLibre or Android.
 *
 * - Browsing: flat 2D (tilt = 0) and north-up (bearing = 0) before the first location fix. After a
 *   user gesture it stays where the user left the map until [recenter].
 * - Driving: close-up heading-up view centered on the location. It is active whenever a location
 *   fix is known, in free driving and in active navigation. The zoom follows
 *   [CameraTuning.drivingZoomFor] when Auto zoom is on, or stays at the fixed close zoom when Auto
 *   zoom is off. The pitch follows the selected [MapViewMode]: 3D keeps
 *   [CameraTuning.drivingTilt], 2D keeps 0, and Auto tilts only while driving at speed or
 *   navigating and the zoom is not zoomed out. In free driving, crossing
 *   [CameraTuning.enterDrivingSpeedMph] upward re-engages following as driving begins. The camera
 *   animator places the target low in the map while [anchorsPuck] is true, with the road ahead
 *   above it.
 * - Overview: a free pose chosen by the app, for example to fit a route preview. It pauses following
 *   until [recenter] or until driving starts.
 *
 * The desired pose is a target only. [MapCameraAnimator] moves the real camera smoothly toward it.
 */
class CameraController(val tuning: CameraTuning = CameraTuning()) {

    /** Current camera mode: [CameraMode.BROWSING] before the first fix, then [CameraMode.DRIVING]. */
    var mode: CameraMode = CameraMode.BROWSING
        private set

    /** Selected map view mode. Changes the desired pitch on the next pose read. */
    var viewMode: MapViewMode = MapViewMode.THREE_D
        private set

    /** True to change the driving zoom with speed; false keeps the fixed close driving zoom. */
    var autoZoom: Boolean = true
        private set

    /** True while the camera automatically follows the driver and heading. */
    var isFollowing: Boolean = true
        private set

    /**
     * True after [showOverview] until [recenter] or until driving starts again. The camera then
     * shows a free fitted pose instead of the puck, so the driving anchor is not applied.
     */
    var isOverview: Boolean = false
        private set

    /**
     * True while the camera is in the 3D driving view and no overview is shown. This holds in free
     * driving and active navigation once a location fix exists. The camera animator then rests the
     * camera target (the puck) low in the map, at
     * [CameraTuning.drivingAnchorFraction] of the map height and
     * [CameraTuning.drivingLateralAnchorFraction] of its width, instead of the middle.
     */
    val anchorsPuck: Boolean
        get() = mode == CameraMode.DRIVING && !isOverview

    /**
     * Increments whenever the camera must make a transition (first real fix, following re-engaged
     * when driving begins or navigation starts, overview, or recenter) instead of a routine follow
     * update. The animator uses a slower smoothing constant when this value changes.
     */
    var transitionId: Long = 0L
        private set

    private var driveState: DriveState = DriveState()
    private var drivingAtSpeed: Boolean = false
    private var browsingZoom: Double = tuning.defaultBrowsingPose.zoom
    private var freePose: CameraPose = tuning.defaultBrowsingPose

    /** The pose the camera should move toward now. */
    val desiredPose: CameraPose
        get() {
            if (!isFollowing) return freePose
            val fix = driveState.fix ?: return browsePose(tuning.defaultBrowsingPose.target)
            return when (mode) {
                CameraMode.DRIVING -> {
                    val zoom = drivingZoomFor(driveState.speedMph)
                    CameraPose(
                        target = fix,
                        zoom = zoom,
                        tilt = drivingTilt(zoom),
                        bearing = normalizeBearing(driveState.headingDegrees.toDouble()),
                    )
                }
                CameraMode.BROWSING -> browsePose(fix)
            }
        }

    private fun drivingZoomFor(speedMph: Float): Double = when {
        autoZoom && driveState.isNavigating -> tuning.navigationZoomFor(speedMph)
        autoZoom -> tuning.drivingZoomFor(speedMph)
        driveState.isNavigating -> tuning.drivingZoomSlow + tuning.navigationZoomBoost
        else -> tuning.drivingZoomSlow
    }

    private fun drivingTilt(zoom: Double): Double = when (viewMode) {
        MapViewMode.THREE_D -> tuning.drivingTilt
        MapViewMode.TWO_D -> 0.0
        MapViewMode.AUTO -> if (autoTiltActive() && zoom >= tuning.autoTiltMinZoom) {
            tuning.drivingTilt
        } else {
            0.0
        }
    }

    /** Auto mode tilts only while navigating or driving at speed. */
    private fun autoTiltActive(): Boolean = driveState.isNavigating || drivingAtSpeed

    /** Changes the map view mode at once. The camera animates to the new pose on the next update. */
    fun setViewMode(mode: MapViewMode) {
        if (viewMode == mode) return
        viewMode = mode
        transitionId++
    }

    /** Turns speed-based zoom on or off without changing the selected map view mode. */
    fun setAutoZoom(enabled: Boolean) {
        if (autoZoom == enabled) return
        autoZoom = enabled
        transitionId++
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
     * The first real fix switches to the 3D driving view and replaces the default viewing location,
     * so a following camera eases over to the device position. The driving view stays active in free
     * driving and active navigation, whatever the speed, bearing, or follow updates do. Camera
     * following is re-engaged when navigation starts or when free driving begins at
     * [CameraTuning.enterDrivingSpeedMph] after slower driving; a route overview closes then too. A
     * driver who pans away stays free until [recenter].
     */
    fun onDriveState(state: DriveState) {
        val previous = driveState
        driveState = state
        val hasFix = state.fix != null
        val nextMode = if (hasFix) CameraMode.DRIVING else CameraMode.BROWSING
        val modeChanged = nextMode != mode
        mode = nextMode

        // Hysteresis for "driving at speed". It only marks when free driving begins, so that
        // driving off re-engages following and closes a route overview. It never changes the
        // pitch, zoom, bearing, or puck anchor of the driving view.
        val wasDrivingAtSpeed = drivingAtSpeed
        when {
            !hasFix || state.speedMph < tuning.exitDrivingSpeedMph -> drivingAtSpeed = false
            state.speedMph >= tuning.enterDrivingSpeedMph -> drivingAtSpeed = true
        }
        val freeDriveBegan = !state.isNavigating && drivingAtSpeed && !wasDrivingAtSpeed
        val navigationBegan = state.isNavigating && !previous.isNavigating
        // Active guidance never keeps a route overview: the camera always follows the puck.
        val overviewDuringNavigation = state.isNavigating && isOverview
        val reengage = freeDriveBegan || navigationBegan || overviewDuringNavigation
        val changedFollow = reengage && (!isFollowing || isOverview)
        if (reengage) {
            isFollowing = true
            isOverview = false
        }
        if (modeChanged || changedFollow) {
            // First real fix or following re-engaged: glide with the slower transition constant.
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
     * Stops following and moves to a free camera [pose], keeping its tilt and bearing as given.
     * Used when the driver taps a map cluster to zoom in, until [recenter] or driving starts.
     */
    fun browseTo(pose: CameraPose) {
        isFollowing = false
        isOverview = false
        freePose = pose
        transitionId++
    }

    /**
     * Re-engages following. In browsing mode the camera eases back to the flat 2D pose around the
     * location. In driving mode it eases back to the 3D heading-up view with the puck low and
     * slightly left, clear of the bottom-right speed HUD.
     */
    fun recenter() {
        isOverview = false
        if (isFollowing) return
        isFollowing = true
        transitionId++
    }

    /**
     * Stops following and moves the camera to an overview [pose], for example to fit a route preview.
     * Overviews use the flat, north-up orientation of the browsing pose and the plain screen center,
     * without the driving anchor. [recenter] returns to the driver.
     */
    fun showOverview(pose: CameraPose) {
        isFollowing = false
        isOverview = true
        freePose = pose.copy(
            tilt = tuning.defaultBrowsingPose.tilt,
            bearing = tuning.defaultBrowsingPose.bearing,
        )
        transitionId++
    }
}

/**
 * Builds the camera inputs from the raw device drive state and the latest [GlideFrame].
 *
 * The glided puck position and heading go to the camera so it moves smoothly with the puck. Speed
 * stays the raw device speed. The glide pace can spike from GPS jitter at rest, so it must not
 * re-engage camera following or change the driving zoom while the user browses the map.
 */
internal fun cameraDriveState(drive: DriveState, frame: GlideFrame?): DriveState {
    if (frame == null) return drive
    return drive.copy(
        fix = frame.coordinate,
        headingDegrees = frame.headingDegrees ?: drive.headingDegrees,
    )
}
