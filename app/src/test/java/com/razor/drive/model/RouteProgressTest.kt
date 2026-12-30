package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Banner, clamp, and maneuver-context checks for [RouteProgressTracker].
 *
 * Each case feeds one fix to a fresh tracker, the same way the first fix reaches guidance.
 */
class RouteProgressTest {

    private val start = GeoPoint(37.7749, -122.4194)
    private val firstTurn = offsetNorth(start, 500.0)
    private val destination = offsetNorth(start, 1200.0)

    private fun offsetNorth(origin: GeoPoint, meters: Double): GeoPoint =
        GeoPoint(origin.latitude + meters / 111_194.93, origin.longitude)

    private fun offsetEast(origin: GeoPoint, meters: Double): GeoPoint =
        GeoPoint(
            origin.latitude,
            origin.longitude + meters / (111_194.93 * Math.cos(Math.toRadians(origin.latitude))),
        )

    private val steps = listOf(
        RouteStep("step-0", "Head out on Market Street", ManeuverIcon.STRAIGHT, start, 500.0, 50.0, "Market Street"),
        RouteStep("step-1", "Turn right onto 2nd Street", ManeuverIcon.RIGHT, firstTurn, 700.0, 70.0, "2nd Street"),
        RouteStep("step-2", "Arrive at destination", ManeuverIcon.ARRIVE, destination, 0.0, 0.0, ""),
    )

    private fun route(steps: List<RouteStep> = this.steps) = DrivingRoute(
        id = "route-0",
        distanceMeters = 1200.0,
        durationSeconds = 120.0,
        geometry = listOf(start, firstTurn, destination),
        steps = steps,
    )

    private fun progressAt(
        position: GeoPoint,
        drivingRoute: DrivingRoute = route(),
        speedMph: Float = 0f,
        initialTraveledMeters: Double = 0.0,
    ): RouteProgress = RouteProgressTracker(drivingRoute, initialTraveledMeters).update(position, speedMph)

    @Test
    fun atStart_showsFirstTurnAhead() {
        val progress = progressAt(start)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 2.0)
        assertEquals(120.0, progress.remainingDurationSeconds, 1.0)
        assertEquals(0.0, progress.traveledMeters, 2.0)
    }

    @Test
    fun midwayAlongFirstStep_countsDownToTurn() {
        val progress = progressAt(offsetNorth(start, 250.0))
        assertEquals(1, progress.stepIndex)
        assertEquals(250.0, progress.distanceToStepMeters, 2.0)
        assertEquals(950.0, progress.remainingDistanceMeters, 3.0)
        assertEquals(95.0, progress.remainingDurationSeconds, 1.0)
        assertEquals(250.0, progress.traveledMeters, 3.0)
    }

    @Test
    fun noisyFixBehindTheAnchoredProgress_neverMovesBack() {
        val progress = progressAt(offsetNorth(start, 250.0), initialTraveledMeters = 300.0)
        assertEquals("progress never slips back past the anchored distance", 300.0, progress.traveledMeters, 2.0)
        assertEquals(200.0, progress.distanceToStepMeters, 2.0)
        assertEquals(900.0, progress.remainingDistanceMeters, 3.0)
        assertEquals(1, progress.stepIndex)
    }

    @Test
    fun afterTurn_showsArrivalStepWithDistanceLeft() {
        val progress = progressAt(offsetNorth(start, 700.0))
        assertEquals(2, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
        assertEquals(500.0, progress.remainingDistanceMeters, 3.0)
    }

    @Test
    fun atDestination_remainingIsZero() {
        val progress = progressAt(destination)
        assertEquals(2, progress.stepIndex)
        assertEquals(0.0, progress.distanceToStepMeters, 1.0)
        assertEquals(0.0, progress.remainingDistanceMeters, 1.0)
        assertEquals(0.0, progress.remainingDurationSeconds, 0.1)
    }

    @Test
    fun offRoutePosition_snapsToNearestPointOnRoute() {
        val position = offsetEast(offsetNorth(start, 250.0), 60.0)
        val progress = progressAt(position)
        assertEquals(250.0, progress.traveledMeters, 4.0)
        assertEquals(1, progress.stepIndex)
        assertEquals("distance to the route line is reported", 60.0, progress.distanceFromRouteMeters, 1.0)
    }

    @Test
    fun onRoutePosition_reportsNearZeroDistanceAndRouteHeading() {
        val progress = progressAt(offsetNorth(start, 250.0))
        assertTrue(
            "on-route fix is close to the line, was ${progress.distanceFromRouteMeters} m",
            progress.distanceFromRouteMeters < 0.5,
        )
        assertNotNull(progress.routeHeadingDegrees)
        assertEquals("the first leg runs north", 0.0, progress.routeHeadingDegrees!!, 1.0)
    }

    @Test
    fun routeHeading_followsTheNearestLegDirection() {
        val corner = offsetEast(start, 300.0)
        val end = offsetNorth(corner, 300.0)
        val bent = DrivingRoute(
            id = "route-bend",
            distanceMeters = 600.0,
            durationSeconds = 60.0,
            geometry = listOf(start, corner, end),
        )

        val onEastLeg = progressAt(offsetEast(start, 100.0), bent)
        assertEquals("the first leg runs east", 90.0, onEastLeg.routeHeadingDegrees!!, 1.0)
        assertTrue(onEastLeg.distanceFromRouteMeters < 0.5)

        val onNorthLeg = progressAt(offsetNorth(corner, 100.0), bent)
        assertEquals("the second leg runs north", 0.0, onNorthLeg.routeHeadingDegrees!!, 1.0)
        assertTrue(onNorthLeg.distanceFromRouteMeters < 0.5)
    }

    @Test
    fun positionBeforeStart_clampsToRouteStart() {
        val progress = progressAt(offsetNorth(start, -200.0))
        assertEquals(0.0, progress.traveledMeters, 1.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 2.0)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
    }

    @Test
    fun positionBeyondDestination_clampsToRouteEnd() {
        val progress = progressAt(offsetNorth(destination, 300.0))
        assertEquals(1200.0, progress.traveledMeters, 2.0)
        assertEquals(2, progress.stepIndex)
        assertEquals(0.0, progress.distanceToStepMeters, 1.0)
        assertEquals(0.0, progress.remainingDistanceMeters, 1.0)
    }

    @Test
    fun routeWithoutSteps_reportsRemainingDistanceAndNoStep() {
        val progress = progressAt(offsetNorth(start, 300.0), route(steps = emptyList()))
        assertEquals(-1, progress.stepIndex)
        assertEquals(900.0, progress.distanceToStepMeters, 3.0)
        assertEquals(900.0, progress.remainingDistanceMeters, 3.0)
        assertEquals(90.0, progress.remainingDurationSeconds, 1.0)
    }

    @Test
    fun singleStepRoute_keepsThatStepForWholeRoute() {
        val single = listOf(RouteStep("step-0", "Follow the route", ManeuverIcon.STRAIGHT, start, 1200.0, 120.0, ""))
        val progress = progressAt(offsetNorth(start, 300.0), route(steps = single))
        assertEquals(0, progress.stepIndex)
        assertEquals(900.0, progress.distanceToStepMeters, 3.0)
    }

    @Test
    fun emptyGeometry_onlyReportsRouteTotals() {
        val route = DrivingRoute("route-0", 1200.0, 120.0, geometry = emptyList(), steps = steps)
        val progress = progressAt(start, route)
        assertEquals(0.0, progress.traveledMeters, 0.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 0.0)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 0.0)
    }

    private val corner = offsetNorth(start, 500.0)
    private val eastEnd = offsetEast(corner, 500.0)
    private val bentRoute = DrivingRoute(
        id = "route-bent",
        distanceMeters = 1000.0,
        durationSeconds = 100.0,
        geometry = listOf(start, corner, eastEnd),
        steps = listOf(
            RouteStep("step-0", "Head out on Market Street", ManeuverIcon.STRAIGHT, start, 500.0, 50.0, "Market Street"),
            RouteStep("step-1", "Turn right onto 2nd Street", ManeuverIcon.RIGHT, corner, 500.0, 50.0, "2nd Street"),
            RouteStep("step-2", "Arrive at destination", ManeuverIcon.ARRIVE, eastEnd, 0.0, 0.0, ""),
        ),
    )

    @Test
    fun approachingTurn_reportsNegativeOvershootAndTurnHeadings() {
        val progress = progressAt(offsetNorth(corner, -10.0), bentRoute)
        assertEquals("10 m before the corner is not past it", -10.0, progress.maneuverOvershootMeters, 1.0)
        assertEquals(0.0, progress.maneuverEntryHeadingDegrees!!, 1.0)
        assertEquals(90.0, progress.maneuverExitHeadingDegrees!!, 1.0)
    }

    @Test
    fun pastTurnPoint_reportsOvershootAndTurnHeadings() {
        val progress = progressAt(offsetNorth(corner, 8.0), bentRoute)
        assertEquals(8.0, progress.maneuverOvershootMeters, 0.5)
        assertEquals("the incoming road runs north", 0.0, progress.maneuverEntryHeadingDegrees!!, 1.0)
        assertEquals("the exit road runs east", 90.0, progress.maneuverExitHeadingDegrees!!, 1.0)
    }

    @Test
    fun onOutgoingRoadNearTurn_reportsNoOvershootAndTurnHeadings() {
        val progress = progressAt(offsetEast(corner, 10.0), bentRoute)
        assertEquals(0.0, progress.maneuverOvershootMeters, 0.5)
        assertEquals(0.0, progress.maneuverEntryHeadingDegrees!!, 1.0)
        assertEquals(90.0, progress.maneuverExitHeadingDegrees!!, 1.0)
    }

    @Test
    fun farFromTurn_reportsNoManeuverContext() {
        val progress = progressAt(offsetEast(corner, 25.0), bentRoute)
        assertEquals(0.0, progress.maneuverOvershootMeters, 0.0)
        assertNull(progress.maneuverEntryHeadingDegrees)
        assertNull(progress.maneuverExitHeadingDegrees)
    }

    @Test
    fun straightGeometryThroughStep_reportsEqualEntryAndExitHeadings() {
        val progress = progressAt(offsetNorth(firstTurn, 8.0))
        assertEquals(8.0, progress.maneuverOvershootMeters, 0.5)
        assertEquals(0.0, progress.maneuverEntryHeadingDegrees!!, 1.0)
        assertEquals(0.0, progress.maneuverExitHeadingDegrees!!, 1.0)
    }

    @Test
    fun routeWithoutSteps_reportsNoManeuverContext() {
        val progress = progressAt(corner, route(steps = emptyList()))
        assertEquals(0.0, progress.maneuverOvershootMeters, 0.0)
        assertNull(progress.maneuverEntryHeadingDegrees)
        assertNull(progress.maneuverExitHeadingDegrees)
    }
}
