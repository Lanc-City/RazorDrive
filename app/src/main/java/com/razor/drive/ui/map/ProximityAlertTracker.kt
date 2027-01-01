package com.razor.drive.ui.map

import com.razor.drive.model.AlertDistance
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.cumulativeGeometryMeters
import com.razor.drive.model.distanceMiles
import com.razor.drive.model.normalizeBearing
import com.razor.drive.model.shortestAngleDelta
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Driver state used for one alert approach check.
 *
 * @property position Current driver position.
 * @property speedMph Speed over ground in miles per hour.
 * @property headingDegrees Device travel direction clockwise from north, or null when unknown.
 * @property routePath Active route line while turn-by-turn guidance follows a route, or null in
 *   free driving.
 * @property traveledMeters Distance already covered along [routePath], in meters.
 * @property offRoute True while the driver is off the active route and a reroute is in progress.
 *   The old route line is then ignored and the free-driving heading check applies.
 */
data class AlertApproachContext(
    val position: GeoPoint,
    val speedMph: Float,
    val headingDegrees: Float? = null,
    val routePath: AlertRoutePath? = null,
    val traveledMeters: Double = 0.0,
    val offRoute: Boolean = false,
)

/** Projection of one point onto an active route line. */
data class AlertRouteProjection(
    val alongMeters: Double,
    val lateralMeters: Double,
)

/**
 * Active route line with projection for alert checks. Pure Kotlin.
 *
 * [project] returns how far along the line the nearest point lies and how far the query point is
 * from the line. Alerts on a parallel or crossing road have a large lateral distance and are
 * rejected by [AlertApproachPolicy.approachScoreMeters].
 */
class AlertRoutePath(val geometry: List<GeoPoint>) {
    private val cumulative: DoubleArray = cumulativeGeometryMeters(geometry)

    /** Total length of the route line, in meters. */
    val lengthMeters: Double = cumulative.lastOrNull() ?: 0.0

    /** Nearest point on this route line to [point], or null when the line has no usable segment. */
    fun project(point: GeoPoint): AlertRouteProjection? {
        if (geometry.size < 2 || lengthMeters <= 0.0) return null
        val lonScale = cos(Math.toRadians(point.latitude)) * METERS_PER_DEGREE_LATITUDE
        var best: AlertRouteProjection? = null
        var bestDistance = Double.MAX_VALUE
        for (index in 0 until geometry.size - 1) {
            val segmentMeters = cumulative[index + 1] - cumulative[index]
            if (segmentMeters <= 0.0) continue
            val start = geometry[index]
            val end = geometry[index + 1]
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
                best = AlertRouteProjection(
                    alongMeters = cumulative[index] + fraction * segmentMeters,
                    lateralMeters = distance,
                )
            }
        }
        return best
    }

    private companion object {
        /** Same local projection constant as route progress, accurate over a route corridor. */
        const val METERS_PER_DEGREE_LATITUDE = 111_194.93
    }
}

/**
 * Shared approach rules for Waze alerts and DeFlock cameras in free driving and navigation.
 *
 * - A fix below [MIN_SPEED_MPH] never warns. A stationary car or a 1 mph GPS drift cannot fire an
 *   alert at start-up or while waiting.
 * - The lead distance is [AlertDistance.leadSeconds] at the current speed, clamped to
 *   [MIN_LEAD_METERS]..[MAX_LEAD_METERS]. Alerts farther ahead than that wait until the car gets
 *   close instead of warning blocks away.
 * - Free driving: the alert must lie within the lead distance and, when the device has a valid
 *   heading, within [HEADING_TOLERANCE_DEGREES] of the direction of travel. A camera or report on
 *   a cross street or behind the car is ignored.
 * - Active route: the alert is projected onto the route line. It must lie within
 *   [ROUTE_CORRIDOR_METERS] of the line and ahead of the driver's route progress, up to the lead
 *   distance. A camera or report on a parallel or crossing road outside the corridor is ignored.
 * - Off-route: the old route line no longer leads where the car is, so the free-driving heading
 *   check applies until the reroute puts a new route in place.
 */
object AlertApproachPolicy {
    /** Lowest speed in mph at which a nearby alert or camera may warn. */
    const val MIN_SPEED_MPH = 5f

    /** Shortest lead distance in meters, so a slow car still gets a brief warning. */
    const val MIN_LEAD_METERS = 100.0

    /** Longest lead distance in meters, so an alert never fires blocks away. */
    const val MAX_LEAD_METERS = 250.0

    /** Largest angle between the car heading and the alert direction in free driving. */
    const val HEADING_TOLERANCE_DEGREES = 35.0

    /** Largest side distance from the active route line for an on-route alert. */
    const val ROUTE_CORRIDOR_METERS = 30.0

    /** Quiet period after the first fix of a location or navigation session. */
    const val STARTUP_GUARD_MILLIS = 3_000L

    private const val METERS_PER_SECOND_PER_MPH = 0.44704

    /** Speed-scaled lead distance for [speedMph] and the chosen [preference], clamped to bounds. */
    fun leadMeters(speedMph: Float, preference: AlertDistance): Double {
        val speedMps = speedMph.coerceAtLeast(0f) * METERS_PER_SECOND_PER_MPH
        return (speedMps * preference.leadSeconds).coerceIn(MIN_LEAD_METERS, MAX_LEAD_METERS)
    }

    /**
     * Returns the distance score for [target] when it is a valid approach under [context], or null
     * when it is stationary, outside [leadMeters], behind the car, off the active route corridor,
     * or outside the heading cone in free driving. Lower scores win.
     */
    fun approachScoreMeters(
        context: AlertApproachContext,
        target: GeoPoint,
        leadMeters: Double,
    ): Double? {
        if (!context.speedMph.isFinite() || context.speedMph < MIN_SPEED_MPH) return null
        val route = context.routePath
        if (route != null && !context.offRoute) {
            val projection = route.project(target) ?: return null
            if (projection.lateralMeters > ROUTE_CORRIDOR_METERS) return null
            val ahead = projection.alongMeters - context.traveledMeters
            if (!ahead.isFinite() || ahead < 0.0 || ahead > leadMeters) return null
            return ahead
        }
        val distance = distanceMeters(context.position, target)
        if (distance > leadMeters) return null
        val heading = context.headingDegrees
        if (heading != null && heading.isFinite()) {
            val bearing = bearingDegrees(context.position, target)
            if (abs(shortestAngleDelta(heading.toDouble(), bearing)) > HEADING_TOLERANCE_DEGREES) return null
        }
        return distance
    }

    /** Direct ground distance from [from] to [to], in meters. */
    internal fun distanceMeters(from: GeoPoint, to: GeoPoint): Double =
        distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

    /** Initial great-circle bearing from [from] to [to], clockwise from north in degrees. */
    internal fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLon = Math.toRadians(to.longitude - from.longitude)
        val y = sin(deltaLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
        return normalizeBearing(Math.toDegrees(atan2(y, x)))
    }
}

/**
 * Decides when an approaching map item (a Waze alert or a DeFlock camera) earns a voice alert.
 *
 * Every item that was announced is remembered by its id with the time of the alert. A remembered
 * item is skipped on later location updates, so one approach never repeats the warning. The memory
 * of an item is dropped when the driver is farther than the leave-behind distance from it, when the
 * item is no longer among the candidates, or when [COOLDOWN_MILLIS] has passed since the alert, so
 * a later approach can warn again.
 *
 * Approach checks use [AlertApproachPolicy] so Waze alerts and cameras follow the same speed,
 * lead-distance, heading, and active-route corridor rules.
 */
class ProximityAlertTracker(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val notifiedAtMillis = mutableMapOf<String, Long>()

    /**
     * Checks [candidates] against the driver state in [approach]. Returns the nearest eligible
     * candidate that was not announced yet and records its [idOf] id, or null when none qualifies.
     * [candidates] must already be filtered by the matching map switches.
     */
    fun <T> nextAlert(
        approach: AlertApproachContext,
        candidates: List<T>,
        distancePreference: AlertDistance,
        idOf: (T) -> String,
        locationOf: (T) -> GeoPoint,
        nowMillis: Long = clock(),
    ): T? {
        notifiedAtMillis.entries.removeAll { (_, notifiedAt) -> nowMillis - notifiedAt >= COOLDOWN_MILLIS }
        if (!approach.speedMph.isFinite() || approach.speedMph < AlertApproachPolicy.MIN_SPEED_MPH) return null
        val leadMeters = AlertApproachPolicy.leadMeters(approach.speedMph, distancePreference)
        val leaveBehindMeters = max(LEAVE_BEHIND_MIN_METERS, leadMeters * LEAVE_BEHIND_FACTOR)
        val nearby = candidates
            .map { candidate ->
                val location = locationOf(candidate)
                NearbyCandidate(
                    id = idOf(candidate),
                    candidate = candidate,
                    distanceMeters = AlertApproachPolicy.distanceMeters(approach.position, location),
                    location = location,
                )
            }
            .filter { it.distanceMeters <= leaveBehindMeters }
        val nearbyIds = nearby.mapTo(HashSet()) { it.id }
        // Forget items the driver has passed, left far behind, or that are no longer shown.
        notifiedAtMillis.keys.retainAll(nearbyIds)
        val target = nearby
            .asSequence()
            .filter { it.id !in notifiedAtMillis }
            .mapNotNull { item ->
                val score = AlertApproachPolicy.approachScoreMeters(approach, item.location, leadMeters)
                    ?: return@mapNotNull null
                item.candidate to score
            }
            .minByOrNull { (_, score) -> score }
            ?.first
            ?: return null
        notifiedAtMillis[idOf(target)] = nowMillis
        return target
    }

    /** Forgets every announced item. */
    fun clear() {
        notifiedAtMillis.clear()
    }

    private data class NearbyCandidate<T>(
        val id: String,
        val candidate: T,
        val distanceMeters: Double,
        val location: GeoPoint,
    )

    companion object {
        /** How long an announced item stays in the notified set at most. */
        const val COOLDOWN_MILLIS = 15 * 60_000L
        private const val LEAVE_BEHIND_MIN_METERS = 600.0
        private const val LEAVE_BEHIND_FACTOR = 2.5
    }
}
