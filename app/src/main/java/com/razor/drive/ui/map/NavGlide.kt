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
 * @property maxFrameSeconds Longest frame step applied.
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
    val maxFrameSeconds: Double = 0.1,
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
 *   line to the trail of real fixes, so it follows the street the driver actually took.
 * - The heading follows the trail or route direction and is smoothed over time, so turns ease in.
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

    // Distance along the current path (route or trail) where the puck is drawn, and where it is
    // heading. Pace is the steady speed chosen at the last fix to get there on time.
    private var progressMeters: Double = 0.0
    private var targetMeters: Double = 0.0
    private var paceMetersPerSecond: Double = 0.0
    // Steady speed of the latest fix. Unlike the pace, it is not cleared when the puck reaches
    // its target early, so the camera keeps seeing the driving speed until the next fix.
    private var cruiseMetersPerSecond: Double = 0.0

    private val path: Polyline?
        get() = routePath ?: trailPath

    /** True once a fix has been received. */
    val hasFix: Boolean
        get() = raw != null

    /** Current on-screen frame, or null before the first fix. */
    val current: GlideFrame?
        get() = displayed

    /**
     * True while the puck still has ground to cover before the next fix arrives, or while its
     * heading is still easing toward the road direction.
     */
    val isMoving: Boolean
        get() = (paceMetersPerSecond > 0.0 && progressMeters < targetMeters) || headingPending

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
        progressMeters = 0.0
        targetMeters = 0.0
        paceMetersPerSecond = 0.0
        cruiseMetersPerSecond = 0.0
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
        lastFixTimeSeconds = nowSeconds
        raw = location

        if (previous == null) {
            lastFrameTimeSeconds = nowSeconds
            startAt(location)
            return displayed
        }
        // Cover the time since the previous display frame before the new fix moves the target, so
        // the puck never loses a frame of motion when a fix arrives.
        val dtSinceFrame = advanceProgress(nowSeconds)
        val route = routePath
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
        if (route === activeRoute) return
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
     * Stops snapping the puck to the active route line after the driver has left the route.
     *
     * The puck moves from the old route line to the newest real fix at once, takes the device
     * heading when it is known, and then rolls along the trail of real fixes. It therefore tracks
     * the street the driver actually took instead of staying glued to the old polyline. Calling it
     * again while already off the route does nothing. A later [setRoute] with the new route snaps
     * the puck back onto guidance.
     */
    fun leaveRoute() {
        if (routePath == null) return
        val location = raw
        val start = location?.coordinate ?: displayed?.coordinate ?: return
        routePath = null
        activeRoute = null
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

    /** Moves the puck toward the current target up to [nowSeconds]. Returns the elapsed frame time. */
    private fun advanceProgress(nowSeconds: Double): Double {
        val previousTime = lastFrameTimeSeconds
        val dt = if (previousTime == null) {
            0.0
        } else {
            (nowSeconds - previousTime).coerceIn(0.0, tuning.maxFrameSeconds)
        }
        lastFrameTimeSeconds = if (previousTime == null) nowSeconds else max(previousTime, nowSeconds)
        if (dt > 0.0 && paceMetersPerSecond > 0.0) {
            val next = progressMeters + paceMetersPerSecond * dt
            if (next >= targetMeters) {
                progressMeters = targetMeters
                paceMetersPerSecond = 0.0
            } else {
                progressMeters = next
            }
        }
        return dt
    }

    /** Starts the first fix exactly at the reported position. */
    private fun startAt(location: UserLocation) {
        val route = routePath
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
        displayed = buildFrame(location, dtSeconds = 0.0)
    }

    /** Active route: snap the fix onto the route line and roll the puck forward along it. */
    private fun followRouteFix(route: Polyline, location: UserLocation) {
        val projected = route.project(location.coordinate).alongMeters
        // Route progress never moves backwards; a fix that snaps behind the puck is ignored.
        targetMeters = projected.coerceIn(progressMeters, route.length)
        paceMetersPerSecond = paceFor(targetMeters - progressMeters)
        cruiseMetersPerSecond = paceMetersPerSecond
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
            return
        }
        val moved = metersBetween(currentTrail.points.last(), location.coordinate)
        if (moved > tuning.snapDistanceMeters) {
            // A jump this large is a new position, not driving. Snap instead of gliding across the map.
            trailPath = Polyline(listOf(location.coordinate))
            progressMeters = 0.0
            targetMeters = 0.0
            paceMetersPerSecond = 0.0
            cruiseMetersPerSecond = 0.0
            smoothedHeading = location.headingDegrees?.toDouble()
            return
        }
        val points = currentTrail.points.toMutableList()
        val threshold = if (location.speedMph < tuning.slowSpeedMph) {
            tuning.stationaryMoveMeters
        } else {
            tuning.minMoveMeters
        }
        if (moved >= threshold) points.add(location.coordinate)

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
        val spot = path?.spotAt(progressMeters)
        // Without a line segment (first fix or after the trail is fully passed) the puck keeps its
        // current heading instead of snapping to a possibly noisy device bearing.
        val targetHeading = spot?.bearingDegrees ?: smoothedHeading ?: location.headingDegrees?.toDouble()
        targetHeadingDegrees = targetHeading
        if (targetHeading != null) {
            val heading = smoothedHeading
            if (heading == null) {
                smoothedHeading = normalizeBearing(targetHeading)
            } else if (dtSeconds > 0.0) {
                val alpha = 1.0 - exp(-dtSeconds / tuning.headingTimeConstantSeconds)
                smoothedHeading = normalizeBearing(heading + shortestAngleDelta(heading, targetHeading) * alpha)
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
    }
}

private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

private fun metersBetween(from: GeoPoint, to: GeoPoint): Double =
    distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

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
