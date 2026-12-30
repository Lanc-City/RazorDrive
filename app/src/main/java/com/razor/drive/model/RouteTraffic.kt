package com.razor.drive.model

/** One stretch of a route line with slower-than-free traffic, ready to draw with a flow color. */
data class TrafficRouteSegment(
    val flow: TrafficFlow,
    val points: List<GeoPoint>,
)

/**
 * True when [flow] is slower than free flow and the route line should show it.
 * Moderate, slow, heavy, and stopped traffic are drawn; free flow and unknown samples are not.
 */
fun TrafficFlow.isSlowTraffic(): Boolean = when (this) {
    TrafficFlow.MODERATE,
    TrafficFlow.SLOW,
    TrafficFlow.HEAVY,
    TrafficFlow.STOPPED,
    -> true
    TrafficFlow.FREE_FLOW,
    TrafficFlow.UNKNOWN,
    -> false
}

/**
 * Slices [route] into the stretches where corridor traffic samples show slower-than-free flow.
 *
 * Traffic samples are measured in meters from the corridor start. The route line uses the corridor
 * geometry (possibly with extra turn vertices), so each sample is mapped by its share of the route
 * distance. Each returned piece starts and ends on the route line with interpolated points, so
 * colored stretches meet the base route line without gaps. Routes without traffic samples return
 * an empty list.
 *
 * [fromGeometryMeters] cuts off the already passed part of the line, measured in meters along the
 * route geometry from its start (the same distance as [RouteProgressTracker.traveledMeters]). Only
 * the slow stretches ahead of that point are returned.
 */
fun slowTrafficSegments(
    route: DrivingRoute,
    fromGeometryMeters: Double = 0.0,
): List<TrafficRouteSegment> {
    if (route.traffic.isEmpty() || route.geometry.size < 2) return emptyList()
    if (!route.distanceMeters.isFinite() || route.distanceMeters <= 0.0) return emptyList()
    val cumulative = cumulativeGeometryMeters(route.geometry)
    val geometryMeters = cumulative.last()
    if (geometryMeters <= 0.0) return emptyList()
    val routeMeters = route.distanceMeters
    val fromMeters = if (fromGeometryMeters.isFinite()) {
        fromGeometryMeters.coerceIn(0.0, geometryMeters)
    } else {
        0.0
    }
    val segments = ArrayList<TrafficRouteSegment>()
    for (span in route.traffic.sortedBy { it.startMeters }) {
        if (!span.flow.isSlowTraffic()) continue
        if (!span.startMeters.isFinite() || !span.endMeters.isFinite()) continue
        val spanStart = (span.startMeters.coerceIn(0.0, routeMeters)) / routeMeters * geometryMeters
        val spanEnd = (span.endMeters.coerceIn(0.0, routeMeters)) / routeMeters * geometryMeters
        val startMeters = maxOf(spanStart, fromMeters)
        if (spanEnd - startMeters <= MIN_SEGMENT_METERS) continue
        val points = sliceRoutePoints(route.geometry, cumulative, startMeters, spanEnd)
        if (points.size >= 2) segments += TrafficRouteSegment(flow = span.flow, points = points)
    }
    return segments
}

/** Distance from the start to each point of [points], in meters along the line. */
internal fun cumulativeGeometryMeters(points: List<GeoPoint>): DoubleArray {
    val cumulative = DoubleArray(points.size)
    for (index in 1 until points.size) {
        cumulative[index] = cumulative[index - 1] +
            distanceMiles(points[index - 1], points[index]) * DrivingRoute.METERS_PER_MILE
    }
    return cumulative
}

/**
 * Returns the part of [points] between [startMeters] and [endMeters] along the line. The result
 * starts and ends at interpolated points, and keeps every vertex strictly inside the range.
 */
internal fun sliceRoutePoints(
    points: List<GeoPoint>,
    cumulative: DoubleArray,
    startMeters: Double,
    endMeters: Double,
): List<GeoPoint> {
    val total = cumulative.last()
    val start = startMeters.coerceIn(0.0, total)
    val end = endMeters.coerceIn(start, total)
    if (end - start <= MIN_SEGMENT_METERS) return emptyList()
    val sliced = ArrayList<GeoPoint>()
    sliced += routePointAt(points, cumulative, start)
    for (index in points.indices) {
        val along = cumulative[index]
        if (along > start + MIN_SEGMENT_METERS && along < end - MIN_SEGMENT_METERS) {
            sliced += points[index]
        }
    }
    sliced += routePointAt(points, cumulative, end)
    return sliced
}

/** Point on the polyline at [meters] from its start, interpolated on the matching segment. */
internal fun routePointAt(points: List<GeoPoint>, cumulative: DoubleArray, meters: Double): GeoPoint {
    if (meters <= 0.0) return points.first()
    val total = cumulative.last()
    if (meters >= total) return points.last()
    for (index in 0 until points.size - 1) {
        val segmentEnd = cumulative[index + 1]
        if (meters > segmentEnd) continue
        val segmentStart = cumulative[index]
        val segmentMeters = segmentEnd - segmentStart
        if (segmentMeters <= 0.0) return points[index + 1]
        val fraction = ((meters - segmentStart) / segmentMeters).coerceIn(0.0, 1.0)
        val start = points[index]
        val end = points[index + 1]
        return GeoPoint(
            latitude = start.latitude + (end.latitude - start.latitude) * fraction,
            longitude = start.longitude + (end.longitude - start.longitude) * fraction,
        )
    }
    return points.last()
}

private const val MIN_SEGMENT_METERS = 0.05
