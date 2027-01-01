package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProgressTrackerTest {

    private val start = GeoPoint(37.7749, -122.4194)
    private val corner = north(500.0, from = start)
    private val destination = east(500.0, from = corner)

    private fun north(meters: Double, from: GeoPoint = start): GeoPoint =
        GeoPoint(from.latitude + meters / 111_194.93, from.longitude)

    private fun east(meters: Double, from: GeoPoint = start): GeoPoint =
        GeoPoint(
            from.latitude,
            from.longitude + meters / (111_194.93 * Math.cos(Math.toRadians(from.latitude))),
        )

    private fun steps(): List<RouteStep> = listOf(
        RouteStep("step-0", "Head out on Market Street", ManeuverIcon.STRAIGHT, start, 500.0, 50.0, "Market Street"),
        RouteStep("step-1", "Turn right onto 2nd Street", ManeuverIcon.RIGHT, corner, 500.0, 50.0, "2nd Street"),
        RouteStep("step-2", "Arrive at destination", ManeuverIcon.ARRIVE, destination, 0.0, 0.0, ""),
    )

    /** A 1000 m route that runs 500 m north and then turns right for 500 m east. */
    private fun route(steps: List<RouteStep> = steps()): DrivingRoute = DrivingRoute(
        id = "route-0",
        distanceMeters = 1000.0,
        durationSeconds = 100.0,
        geometry = listOf(start, corner, destination),
        steps = steps,
    )

    @Test
    fun update_advancesAndCountsDownToTheNextStep() {
        val tracker = RouteProgressTracker(route())

        val first = tracker.update(north(200.0), speedMph = 0f)
        assertEquals(200.0, first.traveledMeters, 0.5)
        assertEquals(1, first.stepIndex)
        assertEquals(300.0, first.distanceToStepMeters, 0.5)
        assertEquals(800.0, first.remainingDistanceMeters, 1.0)
        assertEquals(80.0, first.remainingDurationSeconds, 0.2)

        val second = tracker.update(east(100.0, from = corner), speedMph = 0f)
        assertEquals(600.0, second.traveledMeters, 0.5)
        assertEquals(2, second.stepIndex)
        assertEquals(400.0, second.distanceToStepMeters, 0.5)
        assertEquals(400.0, second.remainingDistanceMeters, 1.0)
    }

    @Test
    fun update_neverMovesBackwardsOnANoisyFix() {
        val tracker = RouteProgressTracker(route())
        tracker.update(north(300.0), speedMph = 0f)

        val held = tracker.update(north(260.0), speedMph = 0f)

        assertEquals("progress stays at the furthest point", 300.0, held.traveledMeters, 0.5)
        assertEquals(1, held.stepIndex)
        assertEquals(200.0, held.distanceToStepMeters, 0.5)
        assertEquals(700.0, held.remainingDistanceMeters, 1.0)
        assertTrue("the fix still lies near the route line", held.distanceFromRouteMeters < 0.5)
    }

    @Test
    fun largeForwardJump_reacquiresTheRouteAhead() {
        val tracker = RouteProgressTracker(route())
        tracker.update(start, speedMph = 0f)

        // The fix lies 900 m along the route, far past the 600 m window edge.
        val jumped = tracker.update(east(400.0, from = corner), speedMph = 0f)

        assertEquals(900.0, jumped.traveledMeters, 1.0)
        assertEquals(0.0, jumped.distanceFromRouteMeters, 0.5)
        assertEquals(2, jumped.stepIndex)
        assertEquals(100.0, jumped.distanceToStepMeters, 1.0)
    }

    @Test
    fun bannerStep_holdsThroughTheJunctionUntilTheAdvanceMargin() {
        val tracker = RouteProgressTracker(route())
        val before = tracker.update(north(480.0), speedMph = 20f)
        assertEquals(1, before.stepIndex)
        assertEquals(20.0, before.distanceToStepMeters, 0.5)

        // 5 m past the turn at 20 mph: the 2.5 s margin is about 22 m, so the turn stays shown.
        val justPast = tracker.update(east(5.0, from = corner), speedMph = 20f)
        assertEquals(1, justPast.stepIndex)
        assertEquals(0.0, justPast.distanceToStepMeters, 0.1)

        // 25 m past the turn the margin is cleared, so the banner moves to the arrival.
        val cleared = tracker.update(east(25.0, from = corner), speedMph = 20f)
        assertEquals(2, cleared.stepIndex)
        assertEquals(475.0, cleared.distanceToStepMeters, 0.6)

        // At a stop the margin is only 5 m, so the step changes right after the turn.
        val slow = RouteProgressTracker(route()).update(east(8.0, from = corner), speedMph = 0f)
        assertEquals(2, slow.stepIndex)
        assertEquals(492.0, slow.distanceToStepMeters, 0.6)
    }

    @Test
    fun stepPositions_comeFromGeometryNotFromStepDistanceFields() {
        val misleadingSteps = listOf(
            steps()[0].copy(distanceMeters = 100.0),
            steps()[1].copy(distanceMeters = 100.0),
            steps()[2],
        )
        val tracker = RouteProgressTracker(route(steps = misleadingSteps))

        val progress = tracker.update(north(450.0), speedMph = 0f)

        // The step fields add up to 200 m, but the turn vertex sits at 500 m on the geometry.
        assertEquals(1, progress.stepIndex)
        assertEquals(50.0, progress.distanceToStepMeters, 0.5)
    }

    @Test
    fun stepsOnAStraightLine_arePlacedByProjection() {
        val end = north(1500.0)
        val straight = DrivingRoute(
            id = "straight",
            distanceMeters = 1500.0,
            durationSeconds = 150.0,
            geometry = listOf(start, end),
            steps = listOf(
                RouteStep("step-0", "Head out", ManeuverIcon.STRAIGHT, start, 600.0, 60.0, ""),
                RouteStep("step-1", "Turn right", ManeuverIcon.RIGHT, north(600.0), 450.0, 45.0, ""),
                RouteStep("step-2", "Turn left", ManeuverIcon.LEFT, north(1050.0), 450.0, 45.0, ""),
                RouteStep("step-3", "Arrive", ManeuverIcon.ARRIVE, end, 0.0, 0.0, ""),
            ),
        )
        val tracker = RouteProgressTracker(straight)

        val atStart = tracker.update(start, speedMph = 0f)
        assertEquals(1, atStart.stepIndex)
        assertEquals(600.0, atStart.distanceToStepMeters, 1.0)

        val pastFirst = tracker.update(north(620.0), speedMph = 0f)
        assertEquals(2, pastFirst.stepIndex)
        assertEquals(430.0, pastFirst.distanceToStepMeters, 1.0)
        assertEquals(880.0, pastFirst.remainingDistanceMeters, 1.0)
    }

    @Test
    fun loopRoute_doesNotJumpToTheClosingLeg() {
        // A square loop: 400 m north, 400 m east, 400 m south, and 400 m west back to the start.
        val a = start
        val b = north(400.0, from = a)
        val c = east(400.0, from = b)
        val d = GeoPoint(c.latitude - 400.0 / 111_194.93, c.longitude)
        val loop = DrivingRoute(
            id = "loop",
            distanceMeters = 1600.0,
            durationSeconds = 160.0,
            geometry = listOf(a, b, c, d, a),
        )
        fun onLoop(along: Double): GeoPoint = when {
            along <= 400.0 -> north(along, from = a)
            along <= 800.0 -> east(along - 400.0, from = b)
            along <= 1200.0 -> GeoPoint(c.latitude - (along - 800.0) / 111_194.93, c.longitude)
            else -> east(-(along - 1200.0), from = d)
        }
        val tracker = RouteProgressTracker(loop)
        assertEquals(0.0, tracker.update(a, speedMph = 25f).traveledMeters, 0.5)
        tracker.update(onLoop(200.0), speedMph = 25f)
        val atCorner = tracker.update(b, speedMph = 25f)
        assertEquals(400.0, atCorner.traveledMeters, 1.0)

        // The same coordinate lies again at the closing leg at 1600 m. A stray fix there must not
        // pull progress forward to the end of the loop.
        val stray = tracker.update(a, speedMph = 25f)
        assertEquals("progress stays on the first pass", 400.0, stray.traveledMeters, 1.0)
        assertTrue("the stray fix is far from the route window", stray.distanceFromRouteMeters > 100.0)

        // Normal fixes around the loop follow the forward pass.
        for (along in listOf(600.0, 800.0, 1000.0, 1200.0, 1400.0)) {
            val progress = tracker.update(onLoop(along), speedMph = 25f)
            assertEquals("at $along m", along, progress.traveledMeters, 2.0)
        }
        val nearStart = tracker.update(onLoop(1580.0), speedMph = 25f)
        assertEquals(1580.0, nearStart.traveledMeters, 2.0)
        assertEquals(20.0, nearStart.remainingDistanceMeters, 2.0)
    }

    @Test
    fun update_withoutAdvancingTraveled_keepsProgressFrozenAndStillReportsDistance() {
        val tracker = RouteProgressTracker(route())
        tracker.update(north(200.0), speedMph = 0f)

        val frozen = tracker.update(east(60.0, from = north(420.0)), speedMph = 20f, advanceTraveled = false)

        assertEquals("progress must stay where the driver left the route", 200.0, frozen.traveledMeters, 0.5)
        assertEquals(800.0, frozen.remainingDistanceMeters, 1.0)
        assertEquals(300.0, frozen.distanceToStepMeters, 0.5)
        assertEquals("the fix is still matched against the route line", 60.0, frozen.distanceFromRouteMeters, 1.0)

        // The next advancing fix moves forward from the frozen point, not from the frozen fix.
        val resumed = tracker.update(north(420.0), speedMph = 20f)
        assertEquals(420.0, resumed.traveledMeters, 1.0)
    }

    @Test
    fun offRouteFix_keepsProgressAndReportsDistanceAndHeading() {
        val tracker = RouteProgressTracker(route())

        val progress = tracker.update(east(60.0, from = north(200.0)), speedMph = 0f)

        assertEquals(200.0, progress.traveledMeters, 0.5)
        assertEquals(60.0, progress.distanceFromRouteMeters, 1.0)
        assertNotNull(progress.routeHeadingDegrees)
        assertEquals("the first leg runs north", 0.0, progress.routeHeadingDegrees!!, 1.0)
        assertEquals(1, progress.stepIndex)
        assertEquals(300.0, progress.distanceToStepMeters, 0.5)
    }

    @Test
    fun routeWithoutSteps_reportsRemainingDistanceAndNoStep() {
        val tracker = RouteProgressTracker(route(steps = emptyList()))

        val progress = tracker.update(east(100.0, from = corner), speedMph = 0f)

        assertEquals(-1, progress.stepIndex)
        assertEquals(600.0, progress.traveledMeters, 0.5)
        assertEquals(400.0, progress.remainingDistanceMeters, 1.0)
        assertEquals(400.0, progress.distanceToStepMeters, 1.0)
        assertEquals(40.0, progress.remainingDurationSeconds, 0.2)
    }

    @Test
    fun emptyGeometry_fallsBackToStepDistanceFields() {
        val noLine = DrivingRoute(
            id = "no-line",
            distanceMeters = 1000.0,
            durationSeconds = 100.0,
            geometry = emptyList(),
            steps = listOf(
                RouteStep("step-0", "Head out", ManeuverIcon.STRAIGHT, start, 400.0, 40.0, ""),
                RouteStep("step-1", "Turn right", ManeuverIcon.RIGHT, north(400.0), 600.0, 60.0, ""),
                RouteStep("step-2", "Arrive", ManeuverIcon.ARRIVE, north(1000.0), 0.0, 0.0, ""),
            ),
        )
        val tracker = RouteProgressTracker(noLine)

        val progress = tracker.update(start, speedMph = 0f)

        assertEquals(0.0, progress.traveledMeters, 0.0)
        assertEquals(1000.0, progress.remainingDistanceMeters, 0.0)
        assertEquals(100.0, progress.remainingDurationSeconds, 0.01)
        assertEquals(1, progress.stepIndex)
        assertEquals(400.0, progress.distanceToStepMeters, 0.0)
    }
}
