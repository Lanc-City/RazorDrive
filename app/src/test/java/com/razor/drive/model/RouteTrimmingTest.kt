package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrimmingTest {

    private val start = GeoPoint(37.7749, -122.4194)
    private val corner = north(500.0, from = start)
    private val end = east(500.0, from = corner)

    private fun north(meters: Double, from: GeoPoint = start): GeoPoint =
        GeoPoint(from.latitude + meters / 111_194.93, from.longitude)

    private fun east(meters: Double, from: GeoPoint = start): GeoPoint =
        GeoPoint(
            from.latitude,
            from.longitude + meters / (111_194.93 * Math.cos(Math.toRadians(from.latitude))),
        )

    private fun lineMeters(points: List<GeoPoint>): Double {
        val cumulative = cumulativeGeometryMeters(points)
        return cumulative.last()
    }

    /** A 1000 m route that runs 500 m north and then turns right for 500 m east. */
    private fun route(traffic: List<CorridorTrafficSpan> = emptyList()) = DrivingRoute(
        id = "route-0",
        distanceMeters = 1000.0,
        durationSeconds = 100.0,
        geometry = listOf(start, corner, end),
        traffic = traffic,
    )

    @Test
    fun trimmedRouteGeometry_keepsTheWholeLineAtTheStart() {
        assertEquals(listOf(start, corner, end), trimmedRouteGeometry(route(), 0.0))
        assertEquals(listOf(start, corner, end), trimmedRouteGeometry(route(), -5.0))
        assertEquals(listOf(start, corner, end), trimmedRouteGeometry(route(), Double.NaN))
    }

    @Test
    fun trimmedRouteGeometry_dropsPassedRoadAndStartsOnTheCurrentSegment() {
        val trimmed = trimmedRouteGeometry(route(), 200.0)

        assertEquals("the cut point, the corner, and the end", 3, trimmed.size)
        assertEquals(800.0, lineMeters(trimmed), 1.0)
        assertEquals(corner, trimmed[1])
        assertEquals(end, trimmed[2])
        // The cut point is 200 m up the first leg, on the same meridian as the start.
        assertEquals(start.longitude, trimmed.first().longitude, 0.0)
        assertEquals(200.0, distanceMiles(start, trimmed.first()) * DrivingRoute.METERS_PER_MILE, 1.0)

        // A cut after the corner starts on the second leg and keeps the corner behind.
        val afterCorner = trimmedRouteGeometry(route(), 650.0)
        assertEquals(2, afterCorner.size)
        assertEquals(350.0, lineMeters(afterCorner), 1.0)
        assertEquals(corner.latitude, afterCorner.first().latitude, 1e-6)
        assertEquals(150.0, distanceMiles(corner, afterCorner.first()) * DrivingRoute.METERS_PER_MILE, 1.0)
        assertEquals(end, afterCorner.last())
    }

    @Test
    fun trimmedRouteGeometry_keepsTheCornerWhenItIsStillAhead() {
        val trimmed = trimmedRouteGeometry(route(), 250.0)

        assertEquals(3, trimmed.size)
        assertEquals(corner, trimmed[1])
        assertEquals(end, trimmed[2])
        assertEquals(750.0, lineMeters(trimmed), 1.0)
    }

    @Test
    fun trimmedRouteGeometry_isEmptyAtAndPastTheEnd() {
        assertTrue(trimmedRouteGeometry(route(), 1000.0).isEmpty())
        assertTrue(trimmedRouteGeometry(route(), 1500.0).isEmpty())
        assertTrue(trimmedRouteGeometry(route(), 999.99).isEmpty())
        assertTrue(trimmedRouteGeometry(route().copy(geometry = listOf(start)), 0.0).isEmpty())
    }

    @Test
    fun trimmedRouteGeometry_usesTheSameGeometryDistanceAsTheProgressTracker() {
        val route = route()
        val tracker = RouteProgressTracker(route)
        val fix = east(100.0, from = corner)
        val progress = tracker.update(fix, speedMph = 20f)
        assertEquals(600.0, progress.traveledMeters, 1.0)

        val trimmed = trimmedRouteGeometry(route, progress.traveledMeters)

        assertEquals(400.0, lineMeters(trimmed), 1.0)
        assertEquals(0.0, distanceMiles(fix, trimmed.first()) * DrivingRoute.METERS_PER_MILE, 1.0)
        assertEquals(end, trimmed.last())
        // The remaining line length matches the banner's remaining distance on this route.
        assertEquals(progress.remainingDistanceMeters, lineMeters(trimmed), 1.0)
    }

    @Test
    fun slowTrafficSegments_fromGeometryMeters_leavesPassedTrafficOut() {
        val route = route(
            listOf(
                CorridorTrafficSpan(0.0, 300.0, TrafficFlow.MODERATE, 20.0),
                CorridorTrafficSpan(300.0, 700.0, TrafficFlow.HEAVY, 6.0),
                CorridorTrafficSpan(700.0, 1000.0, TrafficFlow.SLOW, 8.0),
            ),
        )

        val trimmed = slowTrafficSegments(route, fromGeometryMeters = 250.0)

        assertEquals(listOf(TrafficFlow.MODERATE, TrafficFlow.HEAVY, TrafficFlow.SLOW), trimmed.map { it.flow })
        // The moderate stretch that started at the route origin is cut at the 250 m progress point.
        assertEquals(250.0, distanceMiles(start, trimmed[0].points.first()) * DrivingRoute.METERS_PER_MILE, 1.0)
        assertEquals(300.0, distanceMiles(start, trimmed[0].points.last()) * DrivingRoute.METERS_PER_MILE, 1.0)
        // The heavy span crosses the corner, so the corner vertex stays in its points.
        assertTrue(trimmed[1].points.contains(corner))

        // A cut inside one slow span starts the colored stretch at the cut point.
        val inside = slowTrafficSegments(route, fromGeometryMeters = 500.0)
        assertEquals(listOf(TrafficFlow.HEAVY, TrafficFlow.SLOW), inside.map { it.flow })
        assertEquals(0.0, distanceMiles(corner, inside[0].points.first()) * DrivingRoute.METERS_PER_MILE, 1.0)
        assertEquals(200.0, distanceMiles(corner, inside[0].points.last()) * DrivingRoute.METERS_PER_MILE, 1.0)

        // Past every slow span there is nothing left to color.
        assertTrue(slowTrafficSegments(route, fromGeometryMeters = 1000.0).isEmpty())
        assertTrue(slowTrafficSegments(route, fromGeometryMeters = 2000.0).isEmpty())
    }
}
