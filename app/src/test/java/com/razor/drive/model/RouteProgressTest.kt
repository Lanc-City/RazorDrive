package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Test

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

    @Test
    fun atStart_showsFirstTurnAhead() {
        val progress = computeRouteProgress(route(), start)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 2.0)
        assertEquals(120.0, progress.remainingDurationSeconds, 1.0)
        assertEquals(0.0, progress.traveledMeters, 2.0)
    }

    @Test
    fun midwayAlongFirstStep_countsDownToTurn() {
        val position = offsetNorth(start, 250.0)
        val progress = computeRouteProgress(route(), position)
        assertEquals(1, progress.stepIndex)
        assertEquals(250.0, progress.distanceToStepMeters, 2.0)
        assertEquals(950.0, progress.remainingDistanceMeters, 3.0)
        assertEquals(95.0, progress.remainingDurationSeconds, 1.0)
        assertEquals(250.0, progress.traveledMeters, 3.0)
    }

    @Test
    fun afterTurn_showsArrivalStepWithDistanceLeft() {
        val progress = computeRouteProgress(route(), offsetNorth(start, 700.0))
        assertEquals(2, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
        assertEquals(500.0, progress.remainingDistanceMeters, 3.0)
    }

    @Test
    fun atDestination_remainingIsZero() {
        val progress = computeRouteProgress(route(), destination)
        assertEquals(2, progress.stepIndex)
        assertEquals(0.0, progress.distanceToStepMeters, 1.0)
        assertEquals(0.0, progress.remainingDistanceMeters, 1.0)
        assertEquals(0.0, progress.remainingDurationSeconds, 0.1)
    }

    @Test
    fun offRoutePosition_snapsToNearestPointOnRoute() {
        val position = offsetEast(offsetNorth(start, 250.0), 60.0)
        val progress = computeRouteProgress(route(), position)
        assertEquals(250.0, progress.traveledMeters, 4.0)
        assertEquals(1, progress.stepIndex)
    }

    @Test
    fun positionBeforeStart_clampsToRouteStart() {
        val progress = computeRouteProgress(route(), offsetNorth(start, -200.0))
        assertEquals(0.0, progress.traveledMeters, 1.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 2.0)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 2.0)
    }

    @Test
    fun positionBeyondDestination_clampsToRouteEnd() {
        val progress = computeRouteProgress(route(), offsetNorth(destination, 300.0))
        assertEquals(2, progress.stepIndex)
        assertEquals(0.0, progress.distanceToStepMeters, 1.0)
        assertEquals(0.0, progress.remainingDistanceMeters, 1.0)
    }

    @Test
    fun routeWithoutSteps_reportsRemainingDistanceAndNoStep() {
        val progress = computeRouteProgress(route(steps = emptyList()), offsetNorth(start, 300.0))
        assertEquals(-1, progress.stepIndex)
        assertEquals(900.0, progress.distanceToStepMeters, 3.0)
        assertEquals(900.0, progress.remainingDistanceMeters, 3.0)
        assertEquals(90.0, progress.remainingDurationSeconds, 1.0)
    }

    @Test
    fun singleStepRoute_keepsThatStepForWholeRoute() {
        val single = listOf(RouteStep("step-0", "Follow the route", ManeuverIcon.STRAIGHT, start, 1200.0, 120.0, ""))
        val progress = computeRouteProgress(route(steps = single), offsetNorth(start, 300.0))
        assertEquals(0, progress.stepIndex)
        assertEquals(900.0, progress.distanceToStepMeters, 3.0)
    }

    @Test
    fun emptyGeometry_onlyReportsRouteTotals() {
        val route = DrivingRoute("route-0", 1200.0, 120.0, geometry = emptyList(), steps = steps)
        val progress = computeRouteProgress(route, start)
        assertEquals(0.0, progress.traveledMeters, 0.0)
        assertEquals(1200.0, progress.remainingDistanceMeters, 0.0)
        assertEquals(1, progress.stepIndex)
        assertEquals(500.0, progress.distanceToStepMeters, 0.0)
    }
}
