package com.razor.drive.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Progress of an active navigation along a route, from the latest device position.
 *
 * @property stepIndex Index in [DrivingRoute.steps] of the maneuver to show next, or -1 when the route has no steps.
 * @property distanceToStepMeters Distance from the current position to the maneuver at [stepIndex].
 * @property remainingDistanceMeters Distance left to the destination along the route.
 * @property remainingDurationSeconds Estimated time left to the destination.
 * @property traveledMeters Distance covered along the route from its start.
 * @property distanceFromRouteMeters Distance from the device position to the nearest point of the
 *   route line. Small while the driver follows the route; larger after leaving it.
 * @property routeHeadingDegrees Travel direction of the route at that nearest point, clockwise from
 *   north, or null when the route has no direction there.
 * @property maneuverOvershootMeters Signed distance past the nearest turn point along the road
 *   before that turn, in meters. Positive after the driver has gone past the turn point, negative
 *   while still on the approach, and 0 when no turn point is near the position.
 * @property maneuverEntryHeadingDegrees Travel direction of the road before that turn point,
 *   clockwise from north, or null when no turn point is near the position.
 * @property maneuverExitHeadingDegrees Travel direction of the road after that turn point,
 *   clockwise from north, or null when no turn point is near the position.
 * @property projectedRemainingDistanceMeters Distance left to the destination from the fix's
 *   projection on the route, even when [traveledMeters] is frozen (advanceTraveled false).
 */
data class RouteProgress(
    val stepIndex: Int,
    val distanceToStepMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val traveledMeters: Double,
    val distanceFromRouteMeters: Double = 0.0,
    val routeHeadingDegrees: Double? = null,
    val maneuverOvershootMeters: Double = 0.0,
    val maneuverEntryHeadingDegrees: Double? = null,
    val maneuverExitHeadingDegrees: Double? = null,
    val projectedRemainingDistanceMeters: Double = remainingDistanceMeters,
)

private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

/** How near the position must be to a turn point to report its entry and exit headings. */
private const val MANEUVER_ZONE_METERS = 20.0

/** How close a step location must be to a geometry vertex to count as that vertex. */
private const val TURN_VERTEX_MATCH_METERS = 1.0

/**
 * Tracks progress along one active route from a stream of fixes.
 *
 * The tracker is the single source of truth for guidance progress. The banner distance, step,
 * remaining distance, and ETA, and the puck target all come from the same forward-only
 * [traveledMeters]. Each update projects the fix onto a short window of the route around the last
 * position: [WINDOW_BEHIND_METERS] behind to [WINDOW_AHEAD_METERS] ahead. A small penalty for
 * distance from the anchor keeps a loop from matching a later pass. When the best match lies at
 * the front edge of the window and is far from the fix (for example after a long gap with no
 * fixes), the tracker searches the rest of the route forward from that edge. Progress never
 * moves backwards.
 *
 * Step starts are placed sequentially on the route geometry, not summed from the step distance
 * fields, so the banner distance stays correct even when provider step distances are rounded. The
 * banner moves to the next step only after progress passes the maneuver by
 * [stepAdvanceMarginMeters], so it does not flip while the driver is still in the junction.
 *
 * Pure Kotlin with no Android dependency. Create a new tracker for each route.
 */
class RouteProgressTracker(
    private val route: DrivingRoute,
    initialTraveledMeters: Double = 0.0,
) {
    private val geometry = route.geometry
    private val cumulative: DoubleArray = DoubleArray(geometry.size).also { distances ->
        for (index in 1 until geometry.size) {
            distances[index] = distances[index - 1] + distanceMeters(geometry[index - 1], geometry[index])
        }
    }
    private val geometryLength: Double = cumulative.lastOrNull() ?: 0.0
    private val longestPossible: Double = max(geometryLength, route.distanceMeters)
    private val stepStarts: DoubleArray = placeStepStarts()

    /** Distance along the route reached so far, in meters. Never decreases. */
    var traveledMeters: Double = initialTraveledMeters.coerceIn(0.0, longestPossible)
        private set

    /**
     * Applies one fix at [position], moving at [speedMph]. Returns the progress and the step to
     * show in the banner after this fix.
     *
     * With [advanceTraveled] false the fix is matched against the route window around the current
     * [traveledMeters] and its distance, heading, and maneuver values are reported, but
     * [traveledMeters] itself does not move. Off-route checks use this to keep progress frozen
     * while the driver is away from the line, so a detour cannot push the old route ahead.
     */
    fun update(
        position: GeoPoint,
        speedMph: Float = 0f,
        advanceTraveled: Boolean = true,
    ): RouteProgress {
        if (geometry.size < 2) {
            return buildProgress(
                traveled = traveledMeters,
                projectedTraveled = traveledMeters,
                distanceFromRoute = 0.0,
                routeHeading = null,
                position = position,
                speedMph = speedMph,
            )
        }
        val anchor = traveledMeters
        val windowStart = (anchor - WINDOW_BEHIND_METERS).coerceAtLeast(0.0)
        val windowEnd = (anchor + WINDOW_AHEAD_METERS).coerceAtMost(longestPossible)
        var match = projectOnRange(position, windowStart, windowEnd, anchor, PROJECTION_PENALTY_PER_METER)
        val atFrontEdge = match != null && match.alongMeters >= windowEnd - WINDOW_EDGE_EPSILON_METERS
        if (match == null || (atFrontEdge && windowEnd < longestPossible)) {
            // The best match sits at the front edge of the window, so the fix may lie farther along
            // the route (for example after a gap with no fixes). Search forward only, never back
            // behind the anchor, and keep the window match when nothing ahead is closer.
            val ahead = projectOnRange(position, windowEnd, longestPossible, anchor, PROJECTION_PENALTY_PER_METER)
            if (ahead != null && (match == null || ahead.distanceMeters < match.distanceMeters)) {
                match = ahead
            }
        }
        val projected = match ?: return buildProgress(
            traveled = traveledMeters,
            projectedTraveled = traveledMeters,
            distanceFromRoute = 0.0,
            routeHeading = null,
            position = position,
            speedMph = speedMph,
        )
        val projectedTraveled = max(traveledMeters, projected.alongMeters)
        if (advanceTraveled && projected.alongMeters > traveledMeters) {
            traveledMeters = projected.alongMeters.coerceAtMost(longestPossible)
        }
        return buildProgress(
            traveled = traveledMeters,
            projectedTraveled = projectedTraveled,
            distanceFromRoute = projected.distanceMeters,
            routeHeading = projected.bearingDegrees,
            position = position,
            speedMph = speedMph,
        )
    }

    /**
     * Places every step at its maneuver point along the geometry, in travel order. Each step is
     * matched at or after the previous step, so a loop never matches an earlier pass.
     */
    private fun placeStepStarts(): DoubleArray {
        val steps = route.steps
        if (steps.isEmpty()) return DoubleArray(0)
        val starts = DoubleArray(steps.size)
        if (geometry.size < 2) {
            var along = 0.0
            for (index in steps.indices) {
                starts[index] = along.coerceAtMost(longestPossible)
                along += steps[index].distanceMeters.coerceAtLeast(0.0)
            }
            return starts
        }
        var minimumAlong = 0.0
        for (index in steps.indices) {
            val placed = projectOnRange(
                point = steps[index].location,
                minAlong = minimumAlong,
                maxAlong = longestPossible,
                anchorAlong = minimumAlong,
                penaltyPerMeter = 0.0,
            )
            val along = (placed?.alongMeters ?: minimumAlong).coerceIn(minimumAlong, longestPossible)
            starts[index] = along
            minimumAlong = along
        }
        return starts
    }

    /**
     * Projects [point] onto the part of the route between [minAlong] and [maxAlong]. Returns the
     * match with the lowest cost, where cost is the distance to the line plus
     * [penaltyPerMeter] times the distance from [anchorAlong]. Ties keep the earlier point.
     */
    private fun projectOnRange(
        point: GeoPoint,
        minAlong: Double,
        maxAlong: Double,
        anchorAlong: Double,
        penaltyPerMeter: Double,
    ): RouteMatch? {
        if (geometry.size < 2 || maxAlong < minAlong) return null
        val lonScale = cos(Math.toRadians(point.latitude)) * METERS_PER_DEGREE_LATITUDE
        var best: RouteMatch? = null
        var bestCost = Double.MAX_VALUE
        for (index in 0 until geometry.size - 1) {
            val segmentStart = cumulative[index]
            val segmentEnd = cumulative[index + 1]
            val segmentLength = segmentEnd - segmentStart
            if (segmentLength <= 0.0) continue
            if (segmentEnd < minAlong - SNAP_EPSILON_METERS || segmentStart > maxAlong + SNAP_EPSILON_METERS) continue
            val start = geometry[index]
            val end = geometry[index + 1]
            val ax = (start.longitude - point.longitude) * lonScale
            val ay = (start.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE
            val bx = (end.longitude - point.longitude) * lonScale
            val by = (end.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE
            val dx = bx - ax
            val dy = by - ay
            val lengthSquared = dx * dx + dy * dy
            val rawFraction = if (lengthSquared > 0.0) {
                (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val minFraction = ((minAlong - segmentStart) / segmentLength).coerceIn(0.0, 1.0)
            val maxFraction = ((maxAlong - segmentStart) / segmentLength).coerceIn(0.0, 1.0)
            val fraction = rawFraction.coerceIn(minFraction, maxFraction)
            val along = segmentStart + fraction * segmentLength
            val distance = hypot(ax + dx * fraction, ay + dy * fraction)
            val cost = distance + penaltyPerMeter * abs(along - anchorAlong)
            if (cost < bestCost - TIE_EPSILON) {
                bestCost = cost
                best = RouteMatch(
                    alongMeters = along,
                    distanceMeters = distance,
                    bearingDegrees = bearingBetween(start, end),
                )
            }
        }
        return best
    }

    private fun buildProgress(
        traveled: Double,
        projectedTraveled: Double,
        distanceFromRoute: Double,
        routeHeading: Double?,
        position: GeoPoint,
        speedMph: Float,
    ): RouteProgress {
        val remainingDistance = (route.distanceMeters - traveled).coerceAtLeast(0.0)
        val projectedRemainingDistance = (route.distanceMeters - projectedTraveled).coerceAtLeast(0.0)
        val remainingDuration = if (route.distanceMeters > 0.0) {
            route.durationSeconds * (remainingDistance / route.distanceMeters)
        } else {
            0.0
        }
        val steps = route.steps
        if (steps.isEmpty()) {
            return RouteProgress(
                stepIndex = -1,
                distanceToStepMeters = remainingDistance,
                remainingDistanceMeters = remainingDistance,
                remainingDurationSeconds = remainingDuration,
                traveledMeters = traveled,
                distanceFromRouteMeters = distanceFromRoute,
                routeHeadingDegrees = routeHeading,
                projectedRemainingDistanceMeters = projectedRemainingDistance,
            )
        }
        val margin = stepAdvanceMarginMeters(speedMph)
        var current = 0
        while (current + 1 < steps.size && traveled >= stepStarts[current + 1] + margin) {
            current++
        }
        val bannerIndex = if (steps.size == 1) 0 else minOf(current + 1, steps.lastIndex)
        val distanceToStep = if (steps.size == 1) {
            remainingDistance
        } else {
            (stepStarts[bannerIndex] - traveled).coerceAtLeast(0.0)
        }
        val maneuver = nearestManeuver(geometry, steps, current, bannerIndex, position)
        return RouteProgress(
            stepIndex = bannerIndex,
            distanceToStepMeters = distanceToStep,
            remainingDistanceMeters = remainingDistance,
            remainingDurationSeconds = remainingDuration,
            traveledMeters = traveled,
            distanceFromRouteMeters = distanceFromRoute,
            routeHeadingDegrees = routeHeading,
            maneuverOvershootMeters = maneuver?.overshootMeters ?: 0.0,
            maneuverEntryHeadingDegrees = maneuver?.entryHeadingDegrees,
            maneuverExitHeadingDegrees = maneuver?.exitHeadingDegrees,
            projectedRemainingDistanceMeters = projectedRemainingDistance,
        )
    }

    private data class RouteMatch(
        val alongMeters: Double,
        val distanceMeters: Double,
        val bearingDegrees: Double?,
    )
}

/** Geometry of one turn point: where it is, and the road direction before and after it. */
private data class TurnGeometry(
    val location: GeoPoint,
    val entryHeadingDegrees: Double,
    val exitHeadingDegrees: Double,
)

/** The turn point nearest to one fix, with how far the fix lies past it along the incoming road. */
private data class ActiveManeuver(
    val distanceMeters: Double,
    val entryHeadingDegrees: Double,
    val exitHeadingDegrees: Double,
    val overshootMeters: Double,
)

/**
 * Finds the turn point nearest to [position] among the current step's start and the next step's
 * start, when it lies within [MANEUVER_ZONE_METERS]. The departure point and the destination are
 * not turn points: they have no road before or after them.
 */
private fun nearestManeuver(
    geometry: List<GeoPoint>,
    steps: List<RouteStep>,
    current: Int,
    bannerIndex: Int,
    position: GeoPoint,
): ActiveManeuver? {
    var best: ActiveManeuver? = null
    for (index in intArrayOf(current, bannerIndex).distinct()) {
        val step = steps.getOrNull(index) ?: continue
        val turn = turnGeometryAt(geometry, step.location) ?: continue
        val distance = distanceMeters(position, turn.location)
        if (distance > MANEUVER_ZONE_METERS) continue
        if (best == null || distance < best.distanceMeters) {
            best = ActiveManeuver(
                distanceMeters = distance,
                entryHeadingDegrees = turn.entryHeadingDegrees,
                exitHeadingDegrees = turn.exitHeadingDegrees,
                overshootMeters = overshootMeters(position, turn.location, turn.entryHeadingDegrees),
            )
        }
    }
    return best
}

/** The interior geometry vertex of [location], with the road headings into and out of it. */
private fun turnGeometryAt(geometry: List<GeoPoint>, location: GeoPoint): TurnGeometry? {
    if (geometry.size < 3) return null
    var vertex = -1
    var nearest = Double.MAX_VALUE
    for (index in 1 until geometry.lastIndex) {
        val distance = distanceMeters(geometry[index], location)
        if (distance < nearest) {
            nearest = distance
            vertex = index
        }
    }
    if (vertex < 0 || nearest > TURN_VERTEX_MATCH_METERS) return null
    return TurnGeometry(
        location = geometry[vertex],
        entryHeadingDegrees = bearingBetween(geometry[vertex - 1], geometry[vertex]),
        exitHeadingDegrees = bearingBetween(geometry[vertex], geometry[vertex + 1]),
    )
}

/** Signed meters that [position] lies past [location] along [headingDegrees] (positive is past). */
private fun overshootMeters(position: GeoPoint, location: GeoPoint, headingDegrees: Double): Double {
    val lonScale = cos(Math.toRadians(location.latitude)) * METERS_PER_DEGREE_LATITUDE
    val east = (position.longitude - location.longitude) * lonScale
    val north = (position.latitude - location.latitude) * METERS_PER_DEGREE_LATITUDE
    val heading = Math.toRadians(headingDegrees)
    return east * sin(heading) + north * cos(heading)
}

private fun distanceMeters(from: GeoPoint, to: GeoPoint): Double =
    distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

private const val SNAP_EPSILON_METERS = 1e-6

/** Bearing in degrees clockwise from north when leaving [from] toward [to]. */
private fun bearingBetween(from: GeoPoint, to: GeoPoint): Double {
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val deltaLon = Math.toRadians(to.longitude - from.longitude)
    val y = sin(deltaLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
    return normalizeBearing(Math.toDegrees(atan2(y, x)))
}

/**
 * Distance past a maneuver point at which the banner moves to the next step, in meters. It grows
 * with speed so the current instruction stays up while the driver crosses the junction.
 */
private fun stepAdvanceMarginMeters(speedMph: Float): Double {
    val speedMetersPerSecond = speedMph.coerceAtLeast(0f) * METERS_PER_SECOND_PER_MPH
    return (speedMetersPerSecond * STEP_ADVANCE_SECONDS)
        .coerceIn(STEP_ADVANCE_MIN_METERS, STEP_ADVANCE_MAX_METERS)
}

// RouteProgressTracker tuning.
private const val WINDOW_BEHIND_METERS = 60.0
private const val WINDOW_AHEAD_METERS = 600.0
private const val WINDOW_EDGE_EPSILON_METERS = 1e-6
private const val PROJECTION_PENALTY_PER_METER = 0.02
private const val STEP_ADVANCE_SECONDS = 2.5
private const val STEP_ADVANCE_MIN_METERS = 5.0
private const val STEP_ADVANCE_MAX_METERS = 90.0
private const val METERS_PER_SECOND_PER_MPH = 0.44704
private const val TIE_EPSILON = 1e-9
