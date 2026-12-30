package com.razor.drive.ui.map

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.UserLocation
import com.razor.drive.model.distanceMiles
import com.razor.drive.model.normalizeAngleDelta
import com.razor.drive.model.normalizeBearing
import com.razor.drive.model.shortestAngleDelta
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Tunable values for [NavGlide].
 *
 * @property defaultFixIntervalSeconds Fix spacing assumed before two fixes have been seen.
 * @property minFixIntervalSeconds Lower clamp for a measured fix interval.
 * @property maxFixIntervalSeconds Upper clamp for a measured fix interval.
 * @property intervalSmoothing Weight of the newest measured fix interval in the running average.
 * @property arrivalSlack Extra time the puck may take to reach the newest fix, so it rarely stops.
 * @property headingTimeConstantSeconds Smoothing time constant for heading changes.
 * @property minMoveMeters Smallest movement between fixes that counts as driving.
 * @property stationaryMoveMeters Smallest movement that counts while the device reports a very low speed.
 * @property slowSpeedMph Speed below which the stationary move threshold applies.
 * @property stopBelowMeters Remaining distance under which the puck rests instead of creeping.
 * @property snapDistanceMeters A single fix farther than this snaps the puck instead of gliding.
 * @property maxSpeedMph Highest pace the puck may use to catch up.
 * @property maxAccuracyMeters Fixes with a worse accuracy radius are ignored while gliding.
 * @property maxFrameSeconds Longest frame step applied. It is large enough that a slow frame
 *   keeps its full motion, so the puck does not step or skip ahead after a dropped frame.
 */
data class NavGlideTuning(
    val defaultFixIntervalSeconds: Double = 1.0,
    val minFixIntervalSeconds: Double = 0.25,
    val maxFixIntervalSeconds: Double = 2.5,
    val intervalSmoothing: Double = 0.35,
    val arrivalSlack: Double = 1.05,
    val headingTimeConstantSeconds: Double = 0.3,
    val minMoveMeters: Double = 0.75,
    val stationaryMoveMeters: Double = 2.5,
    val slowSpeedMph: Float = 2f,
    val stopBelowMeters: Double = 0.05,
    val snapDistanceMeters: Double = 200.0,
    val maxSpeedMph: Double = 120.0,
    val maxAccuracyMeters: Float = 100f,
    val maxFrameSeconds: Double = 0.25,
) {
    init {
        require(defaultFixIntervalSeconds > 0.0) { "defaultFixIntervalSeconds must be positive" }
        require(minFixIntervalSeconds > 0.0 && maxFixIntervalSeconds >= minFixIntervalSeconds) {
            "fix interval bounds are invalid"
        }
        require(intervalSmoothing in 0.0..1.0) { "intervalSmoothing must be in 0 until 1" }
        require(arrivalSlack > 0.0) { "arrivalSlack must be positive" }
        require(headingTimeConstantSeconds > 0.0) { "headingTimeConstantSeconds must be positive" }
        require(maxFrameSeconds > 0.0) { "maxFrameSeconds must be positive" }
    }
}

/**
 * Where the puck is drawn and how it faces after the latest glide step.
 *
 * @property speedMph Steady pace chosen at the latest fix, in miles per hour. It stays at that
 *   value between fixes, even after the puck reaches the last fix early, and drops to 0 only when
 *   the latest fix did not move. The camera uses it to keep the 3D driving view while moving.
 */
data class GlideFrame(
    val coordinate: GeoPoint,
    val headingDegrees: Float?,
    val speedMph: Float,
)

/**
 * Turns raw device fixes into a steady on-screen position and heading.
 *
 * Raw GPS fixes arrive about once a second and jump at each report. Drawing the puck and the camera
 * at the raw fix makes the map rush forward after each fix, slow down, and almost stop before the
 * next one arrives. [NavGlide] keeps the puck and the camera moving at an even pace instead:
 *
 * - Free driving: the puck rolls along a short trail of the recent fixes. After every fix the pace
 *   is set so the puck reaches that fix about when the next one arrives, and it never leaves the
 *   recorded road to cut a corner.
 * - Active route: the puck rolls along the route line itself, snapped to the nearest point of the
 *   route at every fix, so it stays on the drawn route through bends and never cuts corners.
 * - Off-route: once the driver leaves the route, [leaveRoute] switches the puck from the old route
 *   line to the trail of real fixes, so it follows the street the driver actually took. While off
 *   the route and moving, the heading follows the reported device heading, so the puck and the
 *   camera turn the way the driver turns without waiting for the recorded trail to bend.
 * - The heading follows the trail, device, or route direction and eases into turns at a bounded
 *   turn rate, so a new direction never snaps or spins the puck and the camera.
 *
 * The class is pure Kotlin with no Android dependency. The caller feeds it with [onFix] and
 * [setRoute], and calls [advance] on every display frame. Times are in seconds on any monotonic
 * clock.
 */
class NavGlide(private val tuning: NavGlideTuning = NavGlideTuning()) {

    private var raw: UserLocation? = null
    private var displayed: GlideFrame? = null

    private var fixIntervalSeconds: Double = tuning.defaultFixIntervalSeconds
    private var lastFixTimeSeconds: Double? = null
    private var lastFrameTimeSeconds: Double? = null

    private var smoothedHeading: Double? = null
    private var targetHeadingDegrees: Double? = null

    private var activeRoute: DrivingRoute? = null
    private var routePath: Polyline? = null
    private var trailPath: Polyline? = null
    // True from [leaveRoute] until a route guides the puck again. While off the route the puck
    // faces the reported device heading as soon as it moves, so turns show at once.
    private var offRouteMode: Boolean = false
    // Fixes in a row that sit behind the newest trail point. One is treated as GPS noise; two in
    // a row mean the driver really turned around.
    private var trailBackwardFixes: Int = 0

    // Distance along the current path (route or trail) where the puck is drawn, and where it is
    // heading. On a trail, [targetMeters] is the end of the recorded road and [paceMetersPerSecond]
    // is the steady pace that gets there. On an active route it is the latest measured route
    // progress, and [routeSpeedMetersPerSecond] is the filtered forward speed used to dead-reckon
    // between fixes.
    private var progressMeters: Double = 0.0
    private var targetMeters: Double = 0.0
    private var paceMetersPerSecond: Double = 0.0
    // Steady speed of the latest fix. Unlike the pace, it is not cleared when the puck reaches
    // its target early, so the camera keeps seeing the driving speed until the next fix.
    private var cruiseMetersPerSecond: Double = 0.0
    // Forward-only progress along the active route from the navigation tracker, when the
    // navigation layer feeds it. The puck target uses this same value as the banner.
    private var fedTraveledMeters: Double? = null

    // Active route motion between fixes. The puck rolls at a filtered speed and is pulled toward
    // the latest measured route progress with a bounded rate.
    private var routeSpeedMetersPerSecond: Double = 0.0
    private var routeSpeedKnown: Boolean = false
    private var routeStandingStill: Boolean = false
    private var routeFixAlongMeters: Double? = null
    private var routeFixTimeSeconds: Double? = null
    private var routePreviousFixAlongMeters: Double? = null
    private var routePreviousFixTimeSeconds: Double? = null
    // Snapshot of the speed before the current fix, so a second measurement for the same fix (the
    // tracker progress that lands right after the fix) refines the speed without blending twice.
    private var routeSpeedSampleFixTimeSeconds: Double? = null
    private var routeSpeedBeforeFix: Double = 0.0
    // Speed used for the current display frames. It eases toward the target speed while moving, so
    // a speed change or a GPS jump ramps instead of lurching.
    private var routeFrameSpeedMetersPerSecond: Double = 0.0

    private val path: Polyline?
        get() = routePath ?: trailPath

    /** True once a fix has been received. */
    val hasFix: Boolean
        get() = raw != null

    /** Current on-screen frame, or null before the first fix. */
    val current: GlideFrame?
        get() = displayed

    /**
     * True while the puck still has ground to cover before the next fix arrives, is settling on
     * the latest fix, or while its heading is still easing toward the road direction.
     */
    val isMoving: Boolean
        get() = hasGroundToMove || headingPending

    private val hasGroundToMove: Boolean
        get() {
            if (paceMetersPerSecond <= 0.0) return false
            val route = routePath
            return if (route != null) progressMeters < route.length else progressMeters < targetMeters
        }

    private val headingPending: Boolean
        get() {
            val heading = smoothedHeading ?: return false
            val target = targetHeadingDegrees ?: return false
            return abs(shortestAngleDelta(heading, target)) > HEADING_SETTLED_DEGREES
        }

    /** Drops every fix, route, and motion state. The next fix starts a fresh glide. */
    fun reset() {
        raw = null
        displayed = null
        fixIntervalSeconds = tuning.defaultFixIntervalSeconds
        lastFixTimeSeconds = null
        lastFrameTimeSeconds = null
        smoothedHeading = null
        targetHeadingDegrees = null
        activeRoute = null
        routePath = null
        trailPath = null
        offRouteMode = false
        trailBackwardFixes = 0
        progressMeters = 0.0
        targetMeters = 0.0
        paceMetersPerSecond = 0.0
        cruiseMetersPerSecond = 0.0
        fedTraveledMeters = null
        clearRouteMotion()
    }

    /**
     * Feeds a new device fix reported at [nowSeconds] and returns the on-screen frame right after
     * it. Fixes that are much less accurate than [NavGlideTuning.maxAccuracyMeters] are ignored while
     * a good fix is already known, because they would throw the puck off the road.
     */
    fun onFix(location: UserLocation, nowSeconds: Double): GlideFrame? {
        val previous = raw
        if (previous != null && location.accuracyMeters > tuning.maxAccuracyMeters) return displayed
        lastFixTimeSeconds?.let { previousTime ->
            val sample = nowSeconds - previousTime
            if (sample > 0.0) {
                val clamped = sample.coerceIn(tuning.minFixIntervalSeconds, tuning.maxFixIntervalSeconds)
                fixIntervalSeconds += (clamped - fixIntervalSeconds) * tuning.intervalSmoothing
            }
        }
        raw = location

        if (previous == null) {
            lastFrameTimeSeconds = nowSeconds
            lastFixTimeSeconds = nowSeconds
            startAt(location)
            val route = routePath
            if (route != null) {
                routePreviousFixAlongMeters = null
                routePreviousFixTimeSeconds = null
                routeFixTimeSeconds = nowSeconds
                val measured = (fedTraveledMeters ?: route.project(location.coordinate).alongMeters)
                    .coerceIn(0.0, route.length)
                progressMeters = measured
                targetMeters = measured
                applyRouteFixMeasurement(route, measured, location)
                displayed = buildFrame(location, dtSeconds = 0.0)
            }
            return displayed
        }
        val route = routePath
        if (route != null) {
            // Keep the last route fix for the speed estimate, then mark this fix as current.
            routePreviousFixAlongMeters = routeFixAlongMeters
            routePreviousFixTimeSeconds = routeFixTimeSeconds
            routeFixTimeSeconds = nowSeconds
        }
        // Cover the time since the previous display frame before the new fix moves the target, so
        // the puck never loses a frame of motion when a fix arrives. The last fix time is still
        // the previous one here, so dead reckoning stops at the window limit when a fix is late.
        val dtSinceFrame = advanceProgress(nowSeconds)
        lastFixTimeSeconds = nowSeconds
        if (route != null) {
            followRouteFix(route, location)
        } else {
            followTrailFix(location)
        }
        displayed = buildFrame(location, dtSinceFrame)
        return displayed
    }

    /**
     * Sets the active route line, or null when no navigation is active.
     *
     * With a route the puck rolls along the route line, starting at the nearest route point to the
     * puck. Without one it rolls along the trail of recent fixes again, starting from where the puck
     * is now. After [leaveRoute], setting a route again snaps the puck onto the new route.
     */
    fun setRoute(route: DrivingRoute?) {
        offRouteMode = false
        trailBackwardFixes = 0
        if (route === activeRoute) return
        fedTraveledMeters = null
        clearRouteMotion()
        activeRoute = route
        val geometry = route?.geometry
        if (route == null || geometry == null || geometry.size < 2) {
            routePath = null
            if (trailPath == null) {
                val start = displayed?.coordinate ?: raw?.coordinate
                if (start != null) {
                    trailPath = Polyline(listOf(start))
                    progressMeters = 0.0
                    targetMeters = 0.0
                    paceMetersPerSecond = 0.0
                    cruiseMetersPerSecond = 0.0
                }
            }
            return
        }
        val polyline = Polyline(geometry)
        routePath = polyline
        trailPath = null
        val from = displayed?.coordinate ?: raw?.coordinate
        progressMeters = if (from != null) {
            polyline.project(from).alongMeters.coerceIn(0.0, polyline.length)
        } else {
            0.0
        }
        targetMeters = progressMeters
        paceMetersPerSecond = 0.0
        cruiseMetersPerSecond = 0.0
        raw?.let { location -> displayed = buildFrame(location, dtSeconds = 0.0) }
    }

    /**
     * Feeds forward-only progress along the active route from the navigation tracker, in meters.
     *
     * With a fed value the puck is pulled toward this progress with bounded correction instead of
     * its own projection of the fix, so the puck and the banner share the same route progress.
     * Values that do not move forward are ignored. Starting, changing, or leaving a route drops
     * the fed value.
     */
    fun setRouteTraveled(traveledMeters: Double) {
        val route = routePath ?: return
        val fed = traveledMeters.coerceIn(0.0, route.length)
        val previous = fedTraveledMeters
        if (previous != null && fed <= previous) return
        fedTraveledMeters = fed
        val location = raw ?: return
        if (routeFixTimeSeconds == null) {
            routeFixTimeSeconds = lastFixTimeSeconds ?: lastFrameTimeSeconds ?: 0.0
        }
        applyRouteFixMeasurement(route, fed, location)
    }

    /**
     * Stops snapping the puck to the active route line after the driver has left the route.
     *
     * The puck moves from the old route line to the newest real fix at once, takes the device
     * heading when it is known, and then rolls along the trail of real fixes. It therefore tracks
     * the street the driver actually took instead of staying glued to the old polyline. While the
     * puck is off-route and moving, its heading follows the device heading, so it turns the way
     * the driver turns right away. Calling it again while already off the route does nothing. A
     * later [setRoute] with the new route snaps the puck back onto guidance.
     */
    fun leaveRoute() {
        if (routePath == null) return
        val location = raw
        val start = location?.coordinate ?: displayed?.coordinate ?: return
        routePath = null
        activeRoute = null
        fedTraveledMeters = null
        clearRouteMotion()
        offRouteMode = true
        trailBackwardFixes = 0
        trailPath = Polyline(listOf(start))
        progressMeters = 0.0
        targetMeters = 0.0
        paceMetersPerSecond = 0.0
        cruiseMetersPerSecond = 0.0
        location?.headingDegrees?.let { heading ->
            smoothedHeading = normalizeBearing(heading.toDouble())
        }
        if (location != null) {
            displayed = buildFrame(location, dtSeconds = 0.0)
        }
    }

    /**
     * Advances the glide to [nowSeconds], a monotonic clock in seconds, and returns the new frame.
     * Returns null before the first fix.
     */
    fun advance(nowSeconds: Double): GlideFrame? {
        val location = raw ?: return null
        val dt = advanceProgress(nowSeconds)
        val frame = buildFrame(location, dt)
        displayed = frame
        return frame
    }

    /** Moves the puck up to [nowSeconds]. Returns the elapsed frame time. */
    private fun advanceProgress(nowSeconds: Double): Double {
        val previousTime = lastFrameTimeSeconds
        val dt = if (previousTime == null) {
            0.0
        } else {
            (nowSeconds - previousTime).coerceIn(0.0, tuning.maxFrameSeconds)
        }
        val frameEndSeconds = if (previousTime == null) nowSeconds else max(previousTime, nowSeconds)
        lastFrameTimeSeconds = frameEndSeconds
        if (dt > 0.0) {
            val route = routePath
            if (route != null) {
                advanceRouteProgress(route, dt, frameEndSeconds)
            } else {
                advanceTrailProgress(dt)
            }
        }
        return dt
    }

    /** Free driving: rolls along the fix trail toward its newest point. */
    private fun advanceTrailProgress(dt: Double) {
        if (paceMetersPerSecond <= 0.0) return
        val next = progressMeters + paceMetersPerSecond * dt
        if (next >= targetMeters) {
            progressMeters = targetMeters
            paceMetersPerSecond = 0.0
        } else {
            progressMeters = next
        }
    }

    /**
     * Active route: rolls at the filtered route speed plus a bounded correction toward the latest
     * measured progress. Dead reckoning stops at the route end, while standing still, or
     * [ROUTE_DEAD_RECKON_MAX_SECONDS] after the last fix.
     */
    private fun advanceRouteProgress(route: Polyline, dt: Double, frameEndSeconds: Double) {
        if (progressMeters >= route.length) {
            paceMetersPerSecond = 0.0
            routeFrameSpeedMetersPerSecond = 0.0
            return
        }
        val fixTime = lastFixTimeSeconds ?: return
        val frameStartAge = (frameEndSeconds - dt - fixTime).coerceAtLeast(0.0)
        if (frameStartAge >= ROUTE_DEAD_RECKON_MAX_SECONDS) {
            paceMetersPerSecond = 0.0
            routeFrameSpeedMetersPerSecond = 0.0
            return
        }
        val usableDt = dt.coerceAtMost(ROUTE_DEAD_RECKON_MAX_SECONDS - frameStartAge)
        val speed = dampedFrameSpeed(currentRouteSpeedMetersPerSecond(), usableDt)
        val clamped = (progressMeters + speed * usableDt).coerceIn(0.0, route.length)
        if (clamped >= route.length) {
            progressMeters = route.length
            paceMetersPerSecond = 0.0
            cruiseMetersPerSecond = 0.0
            routeFrameSpeedMetersPerSecond = 0.0
            return
        }
        val base = if (routeStandingStill) 0.0 else routeSpeedMetersPerSecond
        if (base <= 0.0 && abs(targetMeters - clamped) <= ROUTE_STOP_EPSILON_METERS) {
            progressMeters = targetMeters.coerceIn(0.0, route.length)
            paceMetersPerSecond = 0.0
            routeFrameSpeedMetersPerSecond = 0.0
            return
        }
        progressMeters = clamped
        paceMetersPerSecond = abs(speed)
    }

    /**
     * Eases the speed used for this frame toward [desiredSpeed]. While the puck is moving, the
     * change per second is capped by [ROUTE_FRAME_ACCELERATION_MPS2], so speed changes and GPS
     * jumps ramp smoothly instead of lurching. Standing still settles at once, and a puck that
     * starts from rest takes the desired speed right away so it never waits to get going.
     */
    private fun dampedFrameSpeed(desiredSpeed: Double, dt: Double): Double {
        val previous = routeFrameSpeedMetersPerSecond
        val next = when {
            routeStandingStill -> desiredSpeed
            dt <= 0.0 -> previous
            previous == 0.0 -> desiredSpeed
            else -> {
                val maxChange = ROUTE_FRAME_ACCELERATION_MPS2 * dt
                previous + (desiredSpeed - previous).coerceIn(-maxChange, maxChange)
            }
        }
        routeFrameSpeedMetersPerSecond = next
        return next
    }

    /** Starts the first fix exactly at the reported position. */
    private fun startAt(location: UserLocation) {
        val route = routePath
        clearRouteMotion()
        trailPath = if (route == null) Polyline(listOf(location.coordinate)) else null
        progressMeters = if (route == null) {
            0.0
        } else {
            route.project(location.coordinate).alongMeters.coerceIn(0.0, route.length)
        }
        targetMeters = progressMeters
        paceMetersPerSecond = 0.0
        cruiseMetersPerSecond = 0.0
        smoothedHeading = null
        trailBackwardFixes = 0
        displayed = buildFrame(location, dtSeconds = 0.0)
    }

    /** Active route: records the measured progress and updates the route speed estimate. */
    private fun followRouteFix(route: Polyline, location: UserLocation) {
        val projected = fedTraveledMeters ?: route.project(location.coordinate).alongMeters
        applyRouteFixMeasurement(route, projected, location)
    }

    /**
     * Applies one route measurement: the tracker progress when fed, or the fix projection. Sets
     * the target that the bounded correction pulls toward, updates the filtered route speed, and
     * notes whether the latest fix shows a standstill.
     */
    private fun applyRouteFixMeasurement(route: Polyline, measuredAlongMeters: Double, location: UserLocation) {
        val measured = measuredAlongMeters.coerceIn(0.0, route.length)
        val maxSpeed = tuning.maxSpeedMph / METERS_PER_SECOND_TO_MPH
        val previousAlong = routePreviousFixAlongMeters
        val previousTime = routePreviousFixTimeSeconds
        val fixTime = routeFixTimeSeconds
        val fixDt = if (previousTime != null && fixTime != null) fixTime - previousTime else null
        val movedAlong = if (previousAlong != null) measured - previousAlong else null
        val deviceSpeed: Double = location.speedMph.coerceAtLeast(0f) / METERS_PER_SECOND_TO_MPH
        val lowReportedSpeed = location.speedMph < tuning.slowSpeedMph
        val littleMove = movedAlong == null || abs(movedAlong) < tuning.stationaryMoveMeters
        val stationary = lowReportedSpeed && littleMove
        if (stationary) {
            routeStandingStill = true
            routeSpeedMetersPerSecond = 0.0
            routeSpeedKnown = true
            routeFrameSpeedMetersPerSecond = 0.0
        } else {
            val deltaSpeed = if (fixDt != null && fixDt > 0.0 && movedAlong != null) {
                (movedAlong / fixDt).coerceIn(0.0, maxSpeed)
            } else {
                null
            }
            val observed = when {
                lowReportedSpeed && deltaSpeed != null && deltaSpeed > 0.0 -> deltaSpeed
                deviceSpeed > ROUTE_MIN_DEVICE_SPEED_MPS -> deviceSpeed
                deltaSpeed != null && deltaSpeed > 0.0 -> deltaSpeed
                else -> deviceSpeed
            }.coerceAtMost(maxSpeed)
            // The tracker progress for a fix can land right after the fix itself. Refine the same
            // fix from the speed before it, so its speed is not blended twice.
            val sameFix = fixTime != null && fixTime == routeSpeedSampleFixTimeSeconds
            val base = if (sameFix) routeSpeedBeforeFix else routeSpeedMetersPerSecond
            val restart = !routeSpeedKnown || routeStandingStill || base <= 0.0
            if (!sameFix && fixTime != null) {
                routeSpeedBeforeFix = base
                routeSpeedSampleFixTimeSeconds = fixTime
            }
            routeStandingStill = false
            routeSpeedMetersPerSecond = if (restart) {
                observed
            } else {
                dampedRouteSpeed(base, observed, fixDt, maxSpeed)
            }
            routeSpeedKnown = true
        }
        targetMeters = measured
        routeFixAlongMeters = measured
        cruiseMetersPerSecond = routeSpeedMetersPerSecond
        paceMetersPerSecond = if (progressMeters >= route.length) {
            0.0
        } else {
            abs(currentRouteSpeedMetersPerSecond())
        }
    }

    /**
     * Eases the route speed toward [observed], limited by [ROUTE_SPEED_TIME_CONSTANT_SECONDS] and
     * [ROUTE_MAX_ACCELERATION_MPS2] over the fix interval [fixDt]. A missing or zero interval keeps
     * [base], so two measurements of the same fix do not step the speed.
     */
    private fun dampedRouteSpeed(base: Double, observed: Double, fixDt: Double?, maxSpeed: Double): Double {
        if (fixDt == null || fixDt <= 0.0) return base.coerceIn(0.0, maxSpeed)
        val alpha = 1.0 - exp(-fixDt / ROUTE_SPEED_TIME_CONSTANT_SECONDS)
        val damped = base + (observed - base) * alpha
        val maxChange = maxOf(ROUTE_MIN_SPEED_CHANGE_MPS, ROUTE_MAX_ACCELERATION_MPS2 * fixDt)
        return (base + (damped - base).coerceIn(-maxChange, maxChange)).coerceIn(0.0, maxSpeed)
    }

    /**
     * Current along-route speed for one frame: the filtered base speed plus a bounded correction
     * toward where the latest measurement puts the puck now (the measured progress advanced by the
     * base speed since that fix). While moving, the puck keeps at least about 75% of its speed
     * when it is ahead of that estimate and never rolls backwards. While standing still, it
     * settles onto the measured position with a bounded rate and then stops.
     */
    private fun currentRouteSpeedMetersPerSecond(): Double {
        val base = if (routeStandingStill) 0.0 else routeSpeedMetersPerSecond
        val frameTime = lastFrameTimeSeconds
        val fixTime = lastFixTimeSeconds
        val age = if (frameTime != null && fixTime != null) {
            (frameTime - fixTime).coerceIn(0.0, ROUTE_DEAD_RECKON_MAX_SECONDS)
        } else {
            0.0
        }
        val predicted = targetMeters + base * age
        val error = predicted - progressMeters
        val maxCorrection = base * 1.5 + 2.0
        val minCorrection = if (base > 0.0) -(base * 0.25 + 0.5) else -ROUTE_STANDSTILL_SETTLE_SPEED_MPS
        val correction = (error / ROUTE_CORRECTION_TIME_SECONDS).coerceIn(minCorrection, maxCorrection)
        val maxSpeed = tuning.maxSpeedMph / METERS_PER_SECOND_TO_MPH
        return if (base > 0.0) {
            (base + correction).coerceIn(0.0, maxSpeed)
        } else {
            correction.coerceIn(-ROUTE_STANDSTILL_SETTLE_SPEED_MPS, 2.0)
        }
    }

    /** Resets active-route motion state when a route starts, changes, or is left. */
    private fun clearRouteMotion() {
        routeSpeedMetersPerSecond = 0.0
        routeSpeedKnown = false
        routeStandingStill = false
        routeFixAlongMeters = null
        routeFixTimeSeconds = null
        routePreviousFixAlongMeters = null
        routePreviousFixTimeSeconds = null
        routeSpeedSampleFixTimeSeconds = null
        routeSpeedBeforeFix = 0.0
        routeFrameSpeedMetersPerSecond = 0.0
    }

    /** Free driving: append the fix to the trail ahead and roll the puck along the recorded road. */
    private fun followTrailFix(location: UserLocation) {
        val currentTrail = trailPath
        if (currentTrail == null) {
            trailPath = Polyline(listOf(location.coordinate))
            progressMeters = 0.0
            targetMeters = 0.0
            paceMetersPerSecond = 0.0
            cruiseMetersPerSecond = 0.0
            trailBackwardFixes = 0
            return
        }
        val tail = currentTrail.points.last()
        val moved = metersBetween(tail, location.coordinate)
        if (moved > tuning.snapDistanceMeters) {
            // A jump this large is a new position, not driving. Snap instead of gliding across the map.
            trailPath = Polyline(listOf(location.coordinate))
            progressMeters = 0.0
            targetMeters = 0.0
            paceMetersPerSecond = 0.0
            cruiseMetersPerSecond = 0.0
            smoothedHeading = location.headingDegrees?.toDouble()
            trailBackwardFixes = 0
            return
        }
        val points = currentTrail.points.toMutableList()
        val threshold = if (location.speedMph < tuning.slowSpeedMph) {
            tuning.stationaryMoveMeters
        } else {
            tuning.minMoveMeters
        }
        if (moved >= threshold) {
            val beforeTail = currentTrail.points.getOrNull(currentTrail.points.size - 2)
            val backward = beforeTail != null && isBackwardStep(beforeTail, tail, location.coordinate)
            if (backward) {
                trailBackwardFixes++
                if (trailBackwardFixes < BACKWARD_FIXES_BEFORE_REVERSAL) {
                    // One fix behind the recorded road is GPS noise. Keep rolling on the trail
                    // already there instead of folding the trail back on itself.
                    return
                }
                // Two fixes in a row behind the road mean a real turn-around. Start a fresh trail
                // at the old tail so the puck follows the driver the new way.
                val reversal = Polyline(listOf(tail, location.coordinate))
                trailPath = reversal
                progressMeters = 0.0
                targetMeters = reversal.length
                paceMetersPerSecond = paceFor(targetMeters)
                cruiseMetersPerSecond = paceMetersPerSecond
                trailBackwardFixes = 0
                return
            }
            trailBackwardFixes = 0
            points.add(location.coordinate)
        }

        // Drop every trail point the puck has already passed. What remains is the short piece of
        // road still ahead of the puck, through the newest fix.
        val cumulative = currentTrail.cumulative
        var passed = 0
        while (passed < currentTrail.points.size - 1 && progressMeters >= cumulative[passed + 1] - EPSILON) {
            passed++
        }
        val offset = if (passed > 0) cumulative[passed] else 0.0
        val remaining = if (passed > 0) points.drop(passed) else points
        val rebuilt = Polyline(remaining)
        trailPath = rebuilt
        progressMeters = (progressMeters - offset).coerceIn(0.0, rebuilt.length)
        targetMeters = rebuilt.length
        paceMetersPerSecond = paceFor(targetMeters - progressMeters)
        cruiseMetersPerSecond = paceMetersPerSecond
    }

    /** Steady pace that covers [remainingMeters] in about one fix interval. */
    private fun paceFor(remainingMeters: Double): Double {
        if (remainingMeters < tuning.stopBelowMeters) return 0.0
        val seconds = (fixIntervalSeconds * tuning.arrivalSlack).coerceAtLeast(MIN_PACE_SECONDS)
        val maxMetersPerSecond = tuning.maxSpeedMph / METERS_PER_SECOND_TO_MPH
        return (remainingMeters / seconds).coerceAtMost(maxMetersPerSecond)
    }

    private fun buildFrame(location: UserLocation, dtSeconds: Double): GlideFrame {
        val currentPath = path
        val spot = currentPath?.spotAt(progressMeters)
        // On an active route the heading target is the chord from the puck to a point a short way
        // ahead on the route, so bends ease in without a heading jump at each vertex.
        val lineHeading = if (routePath != null && currentPath != null) {
            currentPath.chordBearing(progressMeters, ROUTE_HEADING_CHORD_METERS)
        } else {
            spot?.bearingDegrees
        }
        val deviceHeading = location.headingDegrees?.toDouble()
        // Off the route, turn the way the driver turns as soon as the device reports it. The trail
        // bearing only shows a turn one fix late, when the recorded road bends. At walking pace
        // the device bearing is noisy, so the trail direction is kept there. Without a line
        // segment (first fix or after the trail is fully passed) the puck keeps its current
        // heading instead of snapping to a possibly noisy device bearing.
        val followDeviceHeading = offRouteMode &&
            deviceHeading != null &&
            location.speedMph >= OFF_ROUTE_HEADING_MIN_SPEED_MPH
        val targetHeading = when {
            followDeviceHeading -> deviceHeading
            else -> lineHeading ?: smoothedHeading ?: deviceHeading
        }
        targetHeadingDegrees = targetHeading
        if (targetHeading != null) {
            val heading = smoothedHeading
            if (heading == null) {
                smoothedHeading = normalizeBearing(targetHeading)
            } else if (dtSeconds > 0.0) {
                val alpha = 1.0 - exp(-dtSeconds / tuning.headingTimeConstantSeconds)
                val wanted = shortestAngleDelta(heading, targetHeading) * alpha
                val maxTurn = HEADING_MAX_TURN_RATE_DEGREES_PER_SECOND * dtSeconds
                smoothedHeading = normalizeBearing(heading + wanted.coerceIn(-maxTurn, maxTurn))
            }
        }
        return GlideFrame(
            coordinate = spot?.coordinate ?: location.coordinate,
            headingDegrees = smoothedHeading?.toFloat() ?: location.headingDegrees,
            speedMph = (cruiseMetersPerSecond * METERS_PER_SECOND_TO_MPH).toFloat(),
        )
    }

    private companion object {
        const val EPSILON = 1e-6
        const val MIN_PACE_SECONDS = 0.1
        const val HEADING_SETTLED_DEGREES = 0.25
        const val METERS_PER_SECOND_TO_MPH = 2.2369363

        // Active route motion tuning.
        const val ROUTE_DEAD_RECKON_MAX_SECONDS = 3.0
        const val ROUTE_CORRECTION_TIME_SECONDS = 0.6
        const val ROUTE_SPEED_TIME_CONSTANT_SECONDS = 0.8
        const val ROUTE_MAX_ACCELERATION_MPS2 = 4.0
        const val ROUTE_MIN_SPEED_CHANGE_MPS = 0.35
        const val ROUTE_FRAME_ACCELERATION_MPS2 = 6.0
        const val ROUTE_MIN_DEVICE_SPEED_MPS = 0.5
        const val ROUTE_STANDSTILL_SETTLE_SPEED_MPS = 4.0
        const val ROUTE_STOP_EPSILON_METERS = 0.05
        const val ROUTE_HEADING_CHORD_METERS = 10.0

        // Off-route and trail stability tuning.
        const val OFF_ROUTE_HEADING_MIN_SPEED_MPH = 3f
        const val HEADING_MAX_TURN_RATE_DEGREES_PER_SECOND = 240.0
        const val BACKWARD_FIXES_BEFORE_REVERSAL = 2
    }
}

private const val METERS_PER_DEGREE_LATITUDE = 111_194.93
private const val MIN_CHORD_METERS = 0.5

/** Cosine of the largest angle between steps that still counts as forward driving (120 degrees). */
private const val BACKWARD_STEP_COSINE = -0.5

private fun metersBetween(from: GeoPoint, to: GeoPoint): Double =
    distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

/**
 * True when the step from [tail] to [next] points more than 120 degrees away from the previous
 * step [from] to [tail]. A normal bend, even a sharp city turn, stays forward; only a clear step
 * back along the road counts as backward.
 */
private fun isBackwardStep(from: GeoPoint, tail: GeoPoint, next: GeoPoint): Boolean {
    val cosLat = cos(Math.toRadians(tail.latitude))
    val ax = normalizeAngleDelta(tail.longitude - from.longitude) * cosLat
    val ay = tail.latitude - from.latitude
    val bx = normalizeAngleDelta(next.longitude - tail.longitude) * cosLat
    val by = next.latitude - tail.latitude
    val aLength = hypot(ax, ay)
    val bLength = hypot(bx, by)
    if (aLength <= 0.0 || bLength <= 0.0) return false
    return (ax * bx + ay * by) / (aLength * bLength) < BACKWARD_STEP_COSINE
}

/** Bearing in degrees clockwise from north when leaving [from] toward [to]. */
private fun bearingBetween(from: GeoPoint, to: GeoPoint): Double {
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val deltaLon = Math.toRadians(normalizeAngleDelta(to.longitude - from.longitude))
    val y = sin(deltaLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
    return normalizeBearing(Math.toDegrees(atan2(y, x)))
}

private fun normalizeLongitude(longitude: Double): Double {
    val wrapped = normalizeAngleDelta(longitude)
    return if (wrapped == -180.0 && longitude > 0.0) 180.0 else wrapped
}

/** An ordered line of coordinates with arc-length lookup and point projection in meters. */
private class Polyline(val points: List<GeoPoint>) {

    /** Distance from the start to each point, in meters. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { distances ->
        for (index in 1 until points.size) {
            distances[index] = distances[index - 1] + metersBetween(points[index - 1], points[index])
        }
    }

    /** Total length in meters. */
    val length: Double = cumulative.lastOrNull() ?: 0.0

    /** A coordinate and travel bearing at one spot on the line. */
    data class Spot(val coordinate: GeoPoint, val bearingDegrees: Double?)

    /** A point snapped onto the line. */
    data class Projection(val alongMeters: Double, val coordinate: GeoPoint)

    /**
     * Direction in degrees clockwise from north of the chord from [alongMeters] to a point
     * [windowMeters] farther along the line. Near the end of the line the chord shortens; when
     * there is no length left it falls back to the local segment bearing.
     */
    fun chordBearing(alongMeters: Double, windowMeters: Double): Double? {
        if (points.size < 2) return null
        val along = alongMeters.coerceIn(0.0, length)
        val ahead = (along + windowMeters).coerceAtMost(length)
        if (ahead - along < MIN_CHORD_METERS) return spotAt(along).bearingDegrees
        val from = spotAt(along).coordinate
        val to = spotAt(ahead).coordinate
        if (metersBetween(from, to) < MIN_CHORD_METERS) return spotAt(along).bearingDegrees
        return bearingBetween(from, to)
    }

    /** The spot [alongMeters] from the start, clamped to the line. */
    fun spotAt(alongMeters: Double): Spot {
        val first = points.first()
        if (points.size == 1) return Spot(first, null)
        val along = alongMeters.coerceIn(0.0, length)
        var index = 0
        while (index < points.size - 2 && cumulative[index + 1] < along) index++
        return spotInSegment(index, along)
    }

    /** The point of the line nearest to [point], and its distance along the line. */
    fun project(point: GeoPoint): Projection {
        val first = points.first()
        if (points.size == 1) return Projection(0.0, first)
        val lonScale = cos(Math.toRadians(point.latitude)) * METERS_PER_DEGREE_LATITUDE
        var bestAlong = 0.0
        var bestDistance = Double.MAX_VALUE
        for (index in 0 until points.size - 1) {
            val start = points[index]
            val end = points[index + 1]
            val ax = (start.longitude - point.longitude) * lonScale
            val ay = (start.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE
            val bx = (end.longitude - point.longitude) * lonScale
            val by = (end.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE
            val dx = bx - ax
            val dy = by - ay
            val lengthSquared = dx * dx + dy * dy
            val fraction = if (lengthSquared > 0.0) {
                (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val distance = hypot(ax + dx * fraction, ay + dy * fraction)
            if (distance < bestDistance) {
                bestDistance = distance
                bestAlong = cumulative[index] + fraction * (cumulative[index + 1] - cumulative[index])
            }
        }
        return Projection(bestAlong, spotAt(bestAlong).coordinate)
    }

    private fun spotInSegment(index: Int, along: Double): Spot {
        val start = points[index]
        val end = points[index + 1]
        val segment = cumulative[index + 1] - cumulative[index]
        val fraction = if (segment > 0.0) ((along - cumulative[index]) / segment).coerceIn(0.0, 1.0) else 0.0
        val coordinate = GeoPoint(
            latitude = start.latitude + (end.latitude - start.latitude) * fraction,
            longitude = normalizeLongitude(
                start.longitude + normalizeAngleDelta(end.longitude - start.longitude) * fraction,
            ),
        )
        return Spot(coordinate, if (segment > 0.0) bearingBetween(start, end) else null)
    }
}
