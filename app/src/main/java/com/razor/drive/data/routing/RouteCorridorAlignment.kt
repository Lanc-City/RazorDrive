package com.razor.drive.data.routing

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.model.TrafficCorridor
import com.razor.drive.model.distanceMiles
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** Lowest average distance in meters between a corridor and a turn route that still counts as a match. */
internal const val CORRIDOR_MATCH_MAX_DEVIATION_METERS = 120.0

/** Highest average deviation allowed for a long corridor, which can drift more between map providers. */
internal const val CORRIDOR_MATCH_MAX_RELAXED_DEVIATION_METERS = 500.0

/** Extra average deviation allowed per meter of corridor length. */
private const val CORRIDOR_MATCH_DEVIATION_RATIO = 0.008

/** Lowest average deviation that still counts as the same option when merging route sources. */
internal const val NEAR_IDENTICAL_MIN_DEVIATION_METERS = 60.0

/** Highest average deviation that still counts as the same option on a long route. */
internal const val NEAR_IDENTICAL_MAX_DEVIATION_METERS = 250.0

/** Extra average deviation allowed per meter of route length when merging route sources. */
private const val NEAR_IDENTICAL_DEVIATION_RATIO = 0.005

/**
 * Average distance in meters between a live corridor and a turn route that still counts as the
 * same path. Short routes use a fixed limit; long routes allow a little more drift between map
 * providers, up to a cap.
 */
internal fun corridorMatchMaxDeviationMeters(distanceMeters: Double): Double =
    (distanceMeters * CORRIDOR_MATCH_DEVIATION_RATIO).coerceIn(
        CORRIDOR_MATCH_MAX_DEVIATION_METERS,
        CORRIDOR_MATCH_MAX_RELAXED_DEVIATION_METERS,
    )

/**
 * Average distance in meters within which two routes count as the same option. Short routes use
 * a tighter limit than corridor matching so nearby parallel streets stay distinct; long routes
 * allow a little more drift between map providers, up to a cap.
 */
internal fun nearIdenticalThresholdMeters(distanceMeters: Double): Double =
    (distanceMeters * NEAR_IDENTICAL_DEVIATION_RATIO).coerceIn(
        NEAR_IDENTICAL_MIN_DEVIATION_METERS,
        NEAR_IDENTICAL_MAX_DEVIATION_METERS,
    )

/**
 * True when both lines stay within [nearIdenticalThresholdMeters] on average of each other.
 * Both directions are checked so a short detour on one route cannot hide behind a shared start
 * and end.
 */
internal fun areNearIdenticalGeometries(
    first: List<GeoPoint>,
    second: List<GeoPoint>,
    distanceMeters: Double,
): Boolean {
    val threshold = nearIdenticalThresholdMeters(distanceMeters)
    return averageDeviationMeters(first, second) <= threshold &&
        averageDeviationMeters(second, first) <= threshold
}

/** Distance from a maneuver to a corridor vertex that snaps the maneuver onto that vertex. */
private const val STEP_VERTEX_SNAP_METERS = 20.0

private const val MAX_DEVIATION_SAMPLES = 96
private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

/** Turns a live corridor into a route without turn-by-turn steps. */
internal fun corridorRoute(corridor: TrafficCorridor): DrivingRoute = DrivingRoute(
    id = corridor.id,
    distanceMeters = corridor.distanceMeters,
    durationSeconds = corridor.durationSeconds,
    geometry = corridor.geometry,
    steps = emptyList(),
    traffic = corridor.traffic,
    restrictions = corridor.restrictions,
    trafficAware = true,
)

/**
 * Overlays the steps of [route] onto the corridor geometry of [corridor].
 *
 * Every maneuver location is projected onto the corridor line, in travel order. Projected turn
 * points become vertices of the route geometry, and each step length is measured along the
 * corridor between its maneuver and the next one. The banner distance, spoken callouts, and
 * off-route turn checks therefore follow the corridor path.
 */
internal fun alignCorridorWithRoute(corridor: TrafficCorridor, route: DrivingRoute): DrivingRoute {
    val geometry = corridor.geometry
    if (geometry.size < 2) return corridorRoute(corridor)
    val totalMeters = polylineLengthMeters(geometry)
    if (totalMeters <= 0.0 || corridor.distanceMeters <= 0.0) return corridorRoute(corridor)
    val steps = normalizedSteps(route.steps, geometry.last())
    if (steps.isEmpty()) return corridorRoute(corridor)
    val cumulative = cumulativeDistances(geometry)
    val projections = ArrayList<StepProjection>(steps.size)
    var minAlong = 0.0
    for (index in steps.indices) {
        val step = steps[index]
        val projection = when {
            index == steps.lastIndex && step.icon == ManeuverIcon.ARRIVE -> StepProjection(
                segmentIndex = geometry.lastIndex - 1,
                fraction = 1.0,
                alongMeters = cumulative.last(),
                point = geometry.last(),
                vertexIndex = geometry.lastIndex,
            )
            index == 0 -> StepProjection(
                segmentIndex = 0,
                fraction = 0.0,
                alongMeters = 0.0,
                point = geometry.first(),
                vertexIndex = 0,
            )
            else -> projectStep(geometry, cumulative, step.location, minAlong)
        }
        projections += projection
        minAlong = max(minAlong, projection.alongMeters)
    }
    val alignedGeometry = mergeProjections(geometry, projections)
    val alignedSteps = ArrayList<RouteStep>(steps.size)
    for (index in steps.indices) {
        val current = projections[index]
        val step = steps[index]
        if (step.icon == ManeuverIcon.ARRIVE) {
            alignedSteps += step.copy(
                location = current.point,
                distanceMeters = 0.0,
                durationSeconds = 0.0,
            )
            continue
        }
        val nextAlong = if (index < steps.lastIndex) projections[index + 1].alongMeters else totalMeters
        val stepMeters = (nextAlong - current.alongMeters).coerceAtLeast(0.0)
        alignedSteps += step.copy(
            location = current.point,
            distanceMeters = stepMeters,
            durationSeconds = corridor.durationSeconds * (stepMeters / totalMeters),
        )
    }
    return DrivingRoute(
        id = corridor.id,
        distanceMeters = corridor.distanceMeters,
        durationSeconds = corridor.durationSeconds,
        geometry = alignedGeometry,
        steps = alignedSteps,
        traffic = corridor.traffic,
        restrictions = corridor.restrictions,
        trafficAware = true,
    )
}

/**
 * Average distance in meters from points of [from] to the nearest point of [to]. Returns
 * [Double.MAX_VALUE] when either list is empty. A small average means both lines follow the
 * same roads, which is what allows maneuvers from one source to overlay the other's corridor.
 */
internal fun averageDeviationMeters(from: List<GeoPoint>, to: List<GeoPoint>): Double {
    if (from.isEmpty() || to.isEmpty()) return Double.MAX_VALUE
    if (to.size == 1) {
        return from.indices.sumOf { distanceMeters(from[it], to.first()) } / from.size
    }
    val stride = max(1, from.size / MAX_DEVIATION_SAMPLES)
    var total = 0.0
    var samples = 0
    var index = 0
    while (index < from.size) {
        total += distanceToPolylineMeters(from[index], to)
        samples++
        index += stride
    }
    if ((from.size - 1) % stride != 0) {
        total += distanceToPolylineMeters(from.last(), to)
        samples++
    }
    return total / samples
}

private data class StepProjection(
    val segmentIndex: Int,
    val fraction: Double,
    val alongMeters: Double,
    val point: GeoPoint,
    val vertexIndex: Int = -1,
)

private fun normalizedSteps(steps: List<RouteStep>, destination: GeoPoint): List<RouteStep> {
    if (steps.isEmpty()) return emptyList()
    val result = ArrayList<RouteStep>(steps.size + 1)
    result.addAll(steps)
    if (result.last().icon != ManeuverIcon.ARRIVE) {
        result += RouteStep(
            id = "step-arrive",
            instruction = "Arrive at destination",
            icon = ManeuverIcon.ARRIVE,
            location = destination,
            distanceMeters = 0.0,
            durationSeconds = 0.0,
            roadName = "",
        )
    }
    return result
}

/** Projects a maneuver onto the corridor, preferring a nearby corridor corner as the turn point. */
private fun projectStep(
    geometry: List<GeoPoint>,
    cumulative: DoubleArray,
    location: GeoPoint,
    minAlong: Double,
): StepProjection {
    var bestVertex = -1
    var bestVertexMeters = Double.MAX_VALUE
    for (index in geometry.indices) {
        if (cumulative[index] + 0.5 < minAlong) continue
        val meters = distanceMeters(location, geometry[index])
        if (meters < bestVertexMeters) {
            bestVertexMeters = meters
            bestVertex = index
        }
    }
    if (bestVertex >= 0 && bestVertexMeters <= STEP_VERTEX_SNAP_METERS) {
        return StepProjection(
            segmentIndex = minOf(bestVertex, geometry.lastIndex - 1),
            fraction = if (bestVertex == geometry.lastIndex) 1.0 else 0.0,
            alongMeters = cumulative[bestVertex],
            point = geometry[bestVertex],
            vertexIndex = bestVertex,
        )
    }
    return projectForward(geometry, cumulative, location, minAlong)
}

/** Nearest point on the part of the corridor at or after [minAlong], so maneuvers stay in order. */
private fun projectForward(
    geometry: List<GeoPoint>,
    cumulative: DoubleArray,
    location: GeoPoint,
    minAlong: Double,
): StepProjection {
    val lonScale = cos(Math.toRadians(location.latitude)) * METERS_PER_DEGREE_LATITUDE
    var best: StepProjection? = null
    var bestOffset = Double.MAX_VALUE
    for (index in 0 until geometry.size - 1) {
        if (cumulative[index + 1] < minAlong) continue
        val start = geometry[index]
        val end = geometry[index + 1]
        val segmentMeters = cumulative[index + 1] - cumulative[index]
        val ax = (start.longitude - location.longitude) * lonScale
        val ay = (start.latitude - location.latitude) * METERS_PER_DEGREE_LATITUDE
        val bx = (end.longitude - location.longitude) * lonScale
        val by = (end.latitude - location.latitude) * METERS_PER_DEGREE_LATITUDE
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        var fraction = if (lengthSquared > 0.0) {
            (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        var along = cumulative[index] + fraction * segmentMeters
        if (along + 0.5 < minAlong) {
            fraction = if (segmentMeters > 0.0) {
                ((minAlong - cumulative[index]) / segmentMeters).coerceIn(0.0, 1.0)
            } else {
                1.0
            }
            along = cumulative[index] + fraction * segmentMeters
        }
        val offset = hypot(ax + dx * fraction, ay + dy * fraction)
        if (offset < bestOffset) {
            bestOffset = offset
            val point = when {
                fraction <= 0.0 -> start
                fraction >= 1.0 -> end
                else -> GeoPoint(
                    latitude = start.latitude + (end.latitude - start.latitude) * fraction,
                    longitude = start.longitude + (end.longitude - start.longitude) * fraction,
                )
            }
            best = StepProjection(
                segmentIndex = index,
                fraction = fraction,
                alongMeters = along,
                point = point,
            )
        }
    }
    return best ?: StepProjection(
        segmentIndex = 0,
        fraction = 0.0,
        alongMeters = 0.0,
        point = geometry.first(),
        vertexIndex = 0,
    )
}

/** Adds projected turn points that fell inside a corridor segment as new corridor vertices. */
private fun mergeProjections(
    geometry: List<GeoPoint>,
    projections: List<StepProjection>,
): List<GeoPoint> {
    val extras = projections
        .filter { it.vertexIndex < 0 && it.fraction > 0.0 && it.fraction < 1.0 }
        .groupBy { it.segmentIndex }
    if (extras.isEmpty()) return geometry
    val merged = ArrayList<GeoPoint>(geometry.size + projections.size)
    for (index in 0 until geometry.size - 1) {
        merged += geometry[index]
        extras[index]?.sortedBy { it.fraction }?.forEach { projection ->
            if (distanceMeters(merged.last(), projection.point) > 0.05) merged += projection.point
        }
    }
    merged += geometry.last()
    return merged
}

private fun cumulativeDistances(geometry: List<GeoPoint>): DoubleArray {
    val cumulative = DoubleArray(geometry.size)
    for (index in 1 until geometry.size) {
        cumulative[index] = cumulative[index - 1] + distanceMeters(geometry[index - 1], geometry[index])
    }
    return cumulative
}

private fun polylineLengthMeters(geometry: List<GeoPoint>): Double {
    var total = 0.0
    for (index in 0 until geometry.size - 1) {
        total += distanceMeters(geometry[index], geometry[index + 1])
    }
    return total
}

private fun distanceToPolylineMeters(point: GeoPoint, polyline: List<GeoPoint>): Double {
    if (polyline.isEmpty()) return Double.MAX_VALUE
    if (polyline.size == 1) return distanceMeters(point, polyline.first())
    val lonScale = cos(Math.toRadians(point.latitude)) * METERS_PER_DEGREE_LATITUDE
    var best = Double.MAX_VALUE
    for (index in 0 until polyline.size - 1) {
        val start = polyline[index]
        val end = polyline[index + 1]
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
        val meters = hypot(ax + dx * fraction, ay + dy * fraction)
        if (meters < best) best = meters
    }
    return best
}

private fun distanceMeters(from: GeoPoint, to: GeoPoint): Double =
    distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE
