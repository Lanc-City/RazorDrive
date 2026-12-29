package com.razor.drive.model

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * Progress of an active navigation along a route, from the latest device position.
 *
 * @property stepIndex Index in [DrivingRoute.steps] of the maneuver to show next, or -1 when the route has no steps.
 * @property distanceToStepMeters Distance from the current position to the maneuver at [stepIndex].
 * @property remainingDistanceMeters Distance left to the destination along the route.
 * @property remainingDurationSeconds Estimated time left to the destination.
 * @property traveledMeters Distance covered along the route from its start.
 */
data class RouteProgress(
    val stepIndex: Int,
    val distanceToStepMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val traveledMeters: Double,
)

private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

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
    val steps = route.steps
    if (steps.isEmpty()) {
        return RouteProgress(
            stepIndex = -1,
            distanceToStepMeters = remainingDistance,
            remainingDistanceMeters = remainingDistance,
            remainingDurationSeconds = remainingDuration,
            traveledMeters = traveled,
        )
    }
    if (steps.size == 1) {
        return RouteProgress(
            stepIndex = 0,
            distanceToStepMeters = remainingDistance,
            remainingDistanceMeters = remainingDistance,
            remainingDurationSeconds = remainingDuration,
            traveledMeters = traveled,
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
    return RouteProgress(
        stepIndex = bannerIndex,
        distanceToStepMeters = (stepStarts[bannerIndex] - traveled).coerceAtLeast(0.0),
        remainingDistanceMeters = remainingDistance,
        remainingDurationSeconds = remainingDuration,
        traveledMeters = traveled,
    )
}

private data class PolylineSnap(val distanceAlongMeters: Double, val metersFromLine: Double)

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
    if (geometry.size == 1) return PolylineSnap(0.0, distanceMeters(geometry.first(), position))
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
        )
        if (best == null || candidate.metersFromLine < best.metersFromLine) {
            best = candidate
        }
        traveledBefore += segmentLength
    }
    return best
}
