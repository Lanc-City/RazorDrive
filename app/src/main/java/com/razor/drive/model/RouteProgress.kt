package com.razor.drive.model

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
)

private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

/** How near the position must be to a turn point to report its entry and exit headings. */
private const val MANEUVER_ZONE_METERS = 20.0

/** How close a step location must be to a geometry vertex to count as that vertex. */
private const val TURN_VERTEX_MATCH_METERS = 1.0

/**
 * Computes navigation progress for [route] from the device [position].
 *
 * The position is first snapped to the nearest point of the route line. The banner step is the next
 * maneuver ahead of that point, so at the start of the route it shows the first turn instead of the
 * departure step. When the route has no steps, [RouteProgress.stepIndex] is -1.
 */
fun computeRouteProgress(route: DrivingRoute, position: GeoPoint): RouteProgress {
    val geometry = route.geometry
    val snapped = snapToPolyline(geometry, position)
    val longestPossible = max(geometryLengthMeters(geometry), route.distanceMeters)
    val traveled = snapped?.distanceAlongMeters?.coerceIn(0.0, longestPossible) ?: 0.0
    val remainingDistance = (route.distanceMeters - traveled).coerceAtLeast(0.0)
    val remainingDuration = if (route.distanceMeters > 0.0) {
        route.durationSeconds * (remainingDistance / route.distanceMeters)
    } else {
        0.0
    }
    val distanceFromRoute = snapped?.metersFromLine ?: 0.0
    val routeHeading = snapped?.bearingDegrees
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
        )
    }
    if (steps.size == 1) {
        return RouteProgress(
            stepIndex = 0,
            distanceToStepMeters = remainingDistance,
            remainingDistanceMeters = remainingDistance,
            remainingDurationSeconds = remainingDuration,
            traveledMeters = traveled,
            distanceFromRouteMeters = distanceFromRoute,
            routeHeadingDegrees = routeHeading,
        )
    }

    // Distance from the route origin to the start of each step.
    val stepStarts = DoubleArray(steps.size)
    var accumulated = 0.0
    for (index in steps.indices) {
        stepStarts[index] = accumulated
        accumulated += steps[index].distanceMeters.coerceAtLeast(0.0)
    }
    // Current step: the last step that has already started.
    var current = 0
    for (index in steps.indices) {
        if (stepStarts[index] <= traveled) current = index
    }
    // The banner shows the next maneuver. OSRM routes end with an "arrive" step, so the last step
    // is the arrival itself.
    val bannerIndex = minOf(current + 1, steps.lastIndex)
    val maneuver = nearestManeuver(geometry, steps, current, bannerIndex, position)
    return RouteProgress(
        stepIndex = bannerIndex,
        distanceToStepMeters = (stepStarts[bannerIndex] - traveled).coerceAtLeast(0.0),
        remainingDistanceMeters = remainingDistance,
        remainingDurationSeconds = remainingDuration,
        traveledMeters = traveled,
        distanceFromRouteMeters = distanceFromRoute,
        routeHeadingDegrees = routeHeading,
        maneuverOvershootMeters = maneuver?.overshootMeters ?: 0.0,
        maneuverEntryHeadingDegrees = maneuver?.entryHeadingDegrees,
        maneuverExitHeadingDegrees = maneuver?.exitHeadingDegrees,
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

private data class PolylineSnap(
    val distanceAlongMeters: Double,
    val metersFromLine: Double,
    val bearingDegrees: Double?,
)

private fun geometryLengthMeters(geometry: List<GeoPoint>): Double {
    var total = 0.0
    for (index in 0 until geometry.size - 1) {
        total += distanceMeters(geometry[index], geometry[index + 1])
    }
    return total
}

private fun distanceMeters(from: GeoPoint, to: GeoPoint): Double =
    distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

/** Snaps [position] to the nearest point of the polyline [geometry]. Returns null for an empty polyline. */
private fun snapToPolyline(geometry: List<GeoPoint>, position: GeoPoint): PolylineSnap? {
    if (geometry.isEmpty()) return null
    if (geometry.size == 1) return PolylineSnap(0.0, distanceMeters(geometry.first(), position), null)
    val lonScale = cos(Math.toRadians(position.latitude)) * METERS_PER_DEGREE_LATITUDE
    var traveledBefore = 0.0
    var best: PolylineSnap? = null
    for (index in 0 until geometry.size - 1) {
        val start = geometry[index]
        val end = geometry[index + 1]
        val segmentLength = distanceMeters(start, end)
        // Flat coordinates in meters around [position]. Accurate at road scale.
        val ax = (start.longitude - position.longitude) * lonScale
        val ay = (start.latitude - position.latitude) * METERS_PER_DEGREE_LATITUDE
        val bx = (end.longitude - position.longitude) * lonScale
        val by = (end.latitude - position.latitude) * METERS_PER_DEGREE_LATITUDE
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val fraction = if (lengthSquared > 0.0) {
            (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val distanceFromLine = hypot(ax + dx * fraction, ay + dy * fraction)
        val candidate = PolylineSnap(
            distanceAlongMeters = traveledBefore + fraction * segmentLength,
            metersFromLine = distanceFromLine,
            bearingDegrees = if (segmentLength > 0.0) bearingBetween(start, end) else null,
        )
        if (best == null || candidate.metersFromLine < best.metersFromLine) {
            best = candidate
        }
        traveledBefore += segmentLength
    }
    return best
}

/** Bearing in degrees clockwise from north when leaving [from] toward [to]. */
private fun bearingBetween(from: GeoPoint, to: GeoPoint): Double {
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val deltaLon = Math.toRadians(to.longitude - from.longitude)
    val y = sin(deltaLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
    return normalizeBearing(Math.toDegrees(atan2(y, x)))
}
