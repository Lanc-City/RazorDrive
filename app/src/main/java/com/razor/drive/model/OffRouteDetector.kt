package com.razor.drive.model

import kotlin.math.abs

/** Tunable values for [OffRouteDetector]. */
data class OffRouteTuning(
    /**
     * Distance from the route line that counts as off the route, in feet. The default 50 ft is
     * about 15 m and acts as the fallback when the fast turn and heading checks do not fire.
     */
    val offRouteDistanceFeet: Double = 50.0,
    /**
     * Consecutive fixes beyond [offRouteDistanceFeet] needed to confirm the driver is off-route.
     * The default 2 ignores a single noisy fix just past the threshold while the heading still
     * follows the road; the fast turn-miss and heading-divergence checks still confirm at once.
     * Only fixes at [minHeadingSpeedMph] or more count toward it.
     */
    val confirmFixes: Int = 2,
    /**
     * Heading difference from the road the driver should follow, in degrees, that counts as
     * heading away on a fix. Applies while moving at least [minHeadingSpeedMph].
     */
    val headingDivergenceDegrees: Double = 40.0,
    /** Lowest speed in mph at which a device heading is trusted for the fast checks. */
    val minHeadingSpeedMph: Float = 5f,
    /**
     * Distance past a turn point along the incoming road, in meters, above which the driver has
     * left the turn behind instead of still approaching it.
     */
    val maneuverPassMarginMeters: Double = 1.0,
    /**
     * Largest heading difference, in degrees, from the incoming road that still counts as going
     * straight along it past a turn point instead of turning onto the exit road.
     */
    val straightHeadingToleranceDegrees: Double = 30.0,
    /**
     * Smallest increase in the distance from the route over the previous fix, in meters, that
     * counts as moving away from the route.
     */
    val minDistanceIncreaseMeters: Double = 0.5,
    /**
     * Fixes with a worse accuracy radius than this, in meters, are ignored. City fixes after a
     * turn often read 20 to 65 m, so 100 m keeps them and drops only coarse fixes.
     */
    val maxAccuracyMeters: Float = 100f,
) {
    /** [offRouteDistanceFeet] converted to meters. */
    val offRouteDistanceMeters: Double
        get() = offRouteDistanceFeet * FEET_TO_METERS

    /**
     * Distance from the route line, in meters, above which a fix with [accuracyMeters] radius is
     * past the distance rule: [offRouteDistanceMeters], widened to the accuracy radius when the
     * fix is less certain than that. A position inside its own error circle of the route line is
     * not off the route, so a parked car or a weak GPS signal cannot trigger a reroute loop.
     */
    fun offRouteDistanceMetersFor(accuracyMeters: Float): Double =
        maxOf(offRouteDistanceMeters, accuracyMeters.toDouble())

    init {
        require(offRouteDistanceFeet > 0.0) { "offRouteDistanceFeet must be positive" }
        require(confirmFixes >= 1) { "confirmFixes must be at least 1" }
        require(headingDivergenceDegrees > 0.0 && headingDivergenceDegrees <= 180.0) {
            "headingDivergenceDegrees must be in 0 exclusive to 180"
        }
        require(minHeadingSpeedMph >= 0f) { "minHeadingSpeedMph must not be negative" }
        require(maneuverPassMarginMeters >= 0.0) { "maneuverPassMarginMeters must not be negative" }
        require(straightHeadingToleranceDegrees >= 0.0 && straightHeadingToleranceDegrees < headingDivergenceDegrees) {
            "straightHeadingToleranceDegrees must be in 0 until headingDivergenceDegrees"
        }
        require(minDistanceIncreaseMeters >= 0.0) { "minDistanceIncreaseMeters must not be negative" }
        require(maxAccuracyMeters > 0f) { "maxAccuracyMeters must be positive" }
    }

    companion object {
        const val FEET_TO_METERS = 0.3048
    }
}

/**
 * Decides when the driver has left the active route during navigation.
 *
 * The 50 ft distance rule is the fallback and needs [OffRouteTuning.confirmFixes] consecutive good
 * fixes beyond it, so one noisy fix with an aligned heading does not freeze guidance. It counts
 * only fixes at [OffRouteTuning.minHeadingSpeedMph] or more: a still car cannot drive off the
 * route, so a parked car or a car waiting at a light keeps its route line and banner even when
 * its fix drifts or sits beside the line. For a fix with a poor accuracy radius the rule widens to
 * that radius ([OffRouteTuning.offRouteDistanceMetersFor]), so a fix that is only off the line by
 * less than its own error is not counted. On top of it, two fast checks confirm off-route on a single good
 * fix even while the fix is still closer than 50 ft to the old route line:
 * - Turn miss: the raw position has moved past the next turn point along the incoming road while
 *   the driver still heads along that incoming road, at least
 *   [OffRouteTuning.headingDivergenceDegrees] away from the road after the turn, at
 *   [OffRouteTuning.minHeadingSpeedMph] or more. The driver went straight past the turn, so the
 *   puck leaves the old route line before it reaches 50 ft.
 * - Leaving the route: the distance from the route grows over the previous fix while the driver
 *   heads at least [OffRouteTuning.headingDivergenceDegrees] away from the road the route follows,
 *   at [OffRouteTuning.minHeadingSpeedMph] or more. Near a turn point the expected road sweeps from
 *   the incoming to the outgoing road, so a normal turn onto the route is not mistaken for leaving
 *   it, and near U-turns the fast checks stay off.
 *
 * Fixes with a poor accuracy radius are ignored and do not replace the previous good fix. Once
 * confirmed, the detector stays off-route until [reset], which the caller does when a new route is
 * applied or navigation starts again.
 *
 * Pure Kotlin with no Android dependency.
 */
class OffRouteDetector(private val tuning: OffRouteTuning = OffRouteTuning()) {

    /** True after off-route has been confirmed, until [reset]. */
    var isOffRoute: Boolean = false
        private set

    private var consecutiveOver: Int = 0
    private var previousDistanceMeters: Double? = null

    /**
     * Feeds one fix and returns whether the driver is off-route after it.
     *
     * @param distanceFromRouteMeters Distance from the fix to the route polyline.
     * @param headingDegrees Device travel direction clockwise from north, or null when unknown.
     * @param routeHeadingDegrees Route direction at the nearest route point, or null when unknown.
     * @param speedMph Device speed over ground.
     * @param accuracyMeters Horizontal accuracy radius of the fix.
     * @param maneuverOvershootMeters Signed distance past the nearest turn point along the road
     *   before that turn, in meters. Positive after the turn point, negative before it, and 0 when
     *   no turn point is near.
     * @param maneuverEntryHeadingDegrees Direction of the road before that turn point, clockwise
     *   from north, or null when no turn point is near.
     * @param maneuverExitHeadingDegrees Direction of the road after that turn point, clockwise
     *   from north, or null when no turn point is near.
     */
    fun onFix(
        distanceFromRouteMeters: Double,
        headingDegrees: Float? = null,
        routeHeadingDegrees: Double? = null,
        speedMph: Float = 0f,
        accuracyMeters: Float = 0f,
        maneuverOvershootMeters: Double = 0.0,
        maneuverEntryHeadingDegrees: Double? = null,
        maneuverExitHeadingDegrees: Double? = null,
    ): Boolean {
        if (accuracyMeters > tuning.maxAccuracyMeters) return isOffRoute
        if (isOffRoute) return true
        val previousDistance = previousDistanceMeters
        previousDistanceMeters = distanceFromRouteMeters

        val heading = headingDegrees?.toDouble()
        val moving = speedMph >= tuning.minHeadingSpeedMph
        val turnEntry = maneuverEntryHeadingDegrees
        val turnExit = maneuverExitHeadingDegrees
        val nearTurn = turnEntry != null && turnExit != null
        val nearUTurn = nearTurn && abs(shortestAngleDelta(turnEntry, turnExit)) >= U_TURN_DEGREES

        val headingAwayFromRoute = when {
            heading == null || !moving -> false
            nearTurn -> !nearUTurn &&
                degreesOutsideTurnArc(turnEntry, turnExit, heading) >= tuning.headingDivergenceDegrees
            routeHeadingDegrees != null ->
                abs(shortestAngleDelta(heading, routeHeadingDegrees)) >= tuning.headingDivergenceDegrees
            else -> false
        }
        val missedTurn = nearTurn &&
            !nearUTurn &&
            heading != null &&
            speedMph >= tuning.minHeadingSpeedMph &&
            maneuverOvershootMeters > tuning.maneuverPassMarginMeters &&
            abs(shortestAngleDelta(heading, turnEntry)) <= tuning.straightHeadingToleranceDegrees &&
            abs(shortestAngleDelta(heading, turnExit)) >= tuning.headingDivergenceDegrees

        val distanceIncreasing = previousDistance != null &&
            distanceFromRouteMeters > previousDistance + tuning.minDistanceIncreaseMeters
        val leftRouteNearLine = distanceIncreasing && headingAwayFromRoute

        val offRouteDistanceMeters = tuning.offRouteDistanceMetersFor(accuracyMeters)
        if (moving && distanceFromRouteMeters > offRouteDistanceMeters) {
            consecutiveOver++
            if (consecutiveOver >= tuning.confirmFixes || headingAwayFromRoute || missedTurn) {
                isOffRoute = true
            }
        } else {
            consecutiveOver = 0
            if (missedTurn || leftRouteNearLine) {
                isOffRoute = true
            }
        }
        return isOffRoute
    }

    /** Forgets the current off-route state, for example when a fresh route is applied. */
    fun reset() {
        isOffRoute = false
        consecutiveOver = 0
        previousDistanceMeters = null
    }

    private companion object {
        /** Turns at least this wide are near U-turns, whose path sweeps past the turn point. */
        const val U_TURN_DEGREES = 150.0
    }
}

/**
 * Degrees that [headingDegrees] lies outside the turn arc that sweeps from [entryDegrees] to
 * [exitDegrees] on the side of the shorter turn. 0 when the heading is inside the arc, so any
 * heading a normal turn passes through counts as still on the turn.
 */
internal fun degreesOutsideTurnArc(
    entryDegrees: Double,
    exitDegrees: Double,
    headingDegrees: Double,
): Double {
    val sweep = shortestAngleDelta(entryDegrees, exitDegrees)
    val offset = shortestAngleDelta(entryDegrees, headingDegrees)
    val outside = if (sweep >= 0.0) {
        when {
            offset < 0.0 -> -offset
            offset > sweep -> offset - sweep
            else -> 0.0
        }
    } else {
        when {
            offset > 0.0 -> offset
            offset < sweep -> sweep - offset
            else -> 0.0
        }
    }
    return outside.coerceAtMost(180.0)
}
