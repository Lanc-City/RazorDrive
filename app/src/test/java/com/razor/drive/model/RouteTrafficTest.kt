package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrafficTest {

    /** A route with a two-segment line and an artificial 1000 m length for clean fractions. */
    private fun route(
        traffic: List<CorridorTrafficSpan>,
        geometry: List<GeoPoint> = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0), GeoPoint(0.0, 2.0)),
    ) = DrivingRoute(
        id = "route-0",
        distanceMeters = 1000.0,
        durationSeconds = 120.0,
        geometry = geometry,
        traffic = traffic,
    )

    @Test
    fun slowTrafficFlags_coverModerateThroughStoppedOnly() {
        assertFalse(TrafficFlow.FREE_FLOW.isSlowTraffic())
        assertFalse(TrafficFlow.UNKNOWN.isSlowTraffic())
        assertTrue(TrafficFlow.MODERATE.isSlowTraffic())
        assertTrue(TrafficFlow.SLOW.isSlowTraffic())
        assertTrue(TrafficFlow.HEAVY.isSlowTraffic())
        assertTrue(TrafficFlow.STOPPED.isSlowTraffic())
    }

    @Test
    fun slowTrafficSegments_slicesEachSlowSpanAndSkipsFreeFlow() {
        val route = route(
            listOf(
                CorridorTrafficSpan(0.0, 250.0, TrafficFlow.FREE_FLOW, 30.0),
                CorridorTrafficSpan(250.0, 500.0, TrafficFlow.MODERATE, 20.0),
                CorridorTrafficSpan(500.0, 750.0, TrafficFlow.SLOW, 8.0),
                CorridorTrafficSpan(750.0, 1000.0, TrafficFlow.HEAVY, 3.0),
            ),
        )

        val segments = slowTrafficSegments(route)

        assertEquals(listOf(TrafficFlow.MODERATE, TrafficFlow.SLOW, TrafficFlow.HEAVY), segments.map { it.flow })
        assertEquals(2, segments[0].points.size)
        assertEquals(0.5, segments[0].points.first().longitude, 1e-6)
        assertEquals(1.0, segments[0].points.last().longitude, 1e-6)
        assertEquals(1.0, segments[1].points.first().longitude, 1e-6)
        assertEquals(1.5, segments[1].points.last().longitude, 1e-6)
        assertEquals(1.5, segments[2].points.first().longitude, 1e-6)
        assertEquals(2.0, segments[2].points.last().longitude, 1e-6)
        assertTrue(segments.all { it.points.all { point -> point.latitude == 0.0 } })
    }

    @Test
    fun slowTrafficSegments_keepsStoppedAndUnknownSamplesOutOfTheSlowList() {
        val route = route(
            listOf(
                CorridorTrafficSpan(0.0, 200.0, TrafficFlow.STOPPED, 1.0),
                CorridorTrafficSpan(200.0, 500.0, TrafficFlow.UNKNOWN),
                CorridorTrafficSpan(500.0, 1000.0, TrafficFlow.FREE_FLOW, 35.0),
            ),
        )

        val segments = slowTrafficSegments(route)

        assertEquals(1, segments.size)
        assertEquals(TrafficFlow.STOPPED, segments.single().flow)
        assertEquals(0.0, segments.single().points.first().longitude, 1e-6)
        assertEquals(0.4, segments.single().points.last().longitude, 1e-6)
    }

    @Test
    fun slowTrafficSegments_includesCornersInsideASpan() {
        val route = route(
            traffic = listOf(CorridorTrafficSpan(250.0, 750.0, TrafficFlow.SLOW, 6.0)),
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0), GeoPoint(1.0, 1.0)),
        )

        val segment = slowTrafficSegments(route).single()

        assertEquals(3, segment.points.size)
        assertEquals(0.0, segment.points.first().longitude, 1e-6)
        assertEquals(0.5, segment.points.first().latitude, 1e-3)
        assertEquals(1.0, segment.points[1].latitude, 1e-5)
        assertEquals(0.0, segment.points[1].longitude, 1e-5)
        assertEquals(1.0, segment.points.last().latitude, 1e-5)
        assertEquals(0.5, segment.points.last().longitude, 1e-3)
    }

    @Test
    fun slowTrafficSegments_handlesEmptyAndDegenerateInput() {
        assertTrue(slowTrafficSegments(route(emptyList())).isEmpty())
        assertTrue(
            slowTrafficSegments(
                route(
                    traffic = listOf(CorridorTrafficSpan(0.0, 1000.0, TrafficFlow.SLOW)),
                    geometry = listOf(GeoPoint(0.0, 0.0)),
                ),
            ).isEmpty(),
        )
        // Spans that end before they start or fall outside the route are skipped.
        assertTrue(
            slowTrafficSegments(
                route(
                    traffic = listOf(
                        CorridorTrafficSpan(600.0, 400.0, TrafficFlow.SLOW),
                        CorridorTrafficSpan(1500.0, 2000.0, TrafficFlow.SLOW),
                    ),
                ),
            ).isEmpty(),
        )
    }
}
