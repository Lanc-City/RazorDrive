package com.razor.drive.ui.map

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoutePreview
import com.razor.drive.testPlace
import com.razor.drive.testRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteBadgesTest {

    private val origin = GeoPoint(37.7749, -122.4194)

    private fun preview(
        routes: List<com.razor.drive.model.DrivingRoute>,
        selectedRouteId: String,
    ) = RoutePreview(
        origin = origin,
        destination = testPlace(),
        routes = routes,
        selectedRouteId = selectedRouteId,
        requestId = 1L,
    )

    @Test
    fun pointAlongRoute_midpointOfThreePointLine() {
        val points = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0), GeoPoint(0.0, 2.0))

        val middle = pointAlongRoute(points, 0.5)
        assertEquals(0.0, middle.latitude, 1e-9)
        assertEquals(1.0, middle.longitude, 1e-9)

        val quarter = pointAlongRoute(points, 0.25)
        assertEquals(0.5, quarter.longitude, 1e-9)

        assertEquals(points.first(), pointAlongRoute(points, 0.0))
        val end = pointAlongRoute(points, 1.0)
        assertEquals(2.0, end.longitude, 1e-9)
    }

    @Test
    fun pointAlongRoute_usesDistanceSoUnevenLegsDoNotBiasTheMiddle() {
        // A short first leg and a long second leg: the halfway point must lie on the long leg.
        val points = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.1), GeoPoint(0.0, 1.1))

        val middle = pointAlongRoute(points, 0.5)

        // Half of the 1.1 degrees of total length is 0.55: 0.1 along the first leg, 0.45 along the second.
        assertEquals(0.55, middle.longitude, 1e-6)
        assertEquals(0.0, middle.latitude, 1e-9)
    }

    @Test
    fun pointAlongRoute_handlesDegenerateInput() {
        assertEquals(origin, pointAlongRoute(listOf(origin), 0.5))
        assertEquals(origin, pointAlongRoute(listOf(origin, origin), 0.5))
    }

    @Test
    fun routeBadges_onePerRouteFastestIsBestAndSelectedIsHighlighted() {
        val fastest = testRoute("route-0", distanceMeters = 1609.34 * 26, durationSeconds = 30 * 60.0)
        val other = testRoute("route-1", distanceMeters = 1609.34 * 28, durationSeconds = 36 * 60.0)

        val badges = routeBadges(preview(listOf(fastest, other), selectedRouteId = "route-1"))

        assertEquals(2, badges.size)
        val first = badges[0]
        assertEquals("route-0", first.routeId)
        assertEquals("30 min", first.durationText)
        assertEquals("26.0 mi", first.distanceText)
        assertTrue(first.best)
        assertFalse(first.selected)

        val second = badges[1]
        assertEquals("route-1", second.routeId)
        assertEquals("36 min", second.durationText)
        assertEquals("28.0 mi", second.distanceText)
        assertFalse("only the fastest route is tagged best", second.best)
        assertTrue(second.selected)
    }

    @Test
    fun routeBadges_selectedBadgeSitsAtTheMiddleAndAlternativesDiffer() {
        val routes = listOf(
            testRoute("route-0", 1609.34 * 5, 600.0),
            testRoute("route-1", 1609.34 * 6, 720.0),
            testRoute("route-2", 1609.34 * 7, 840.0),
        )
        val points = routes.first().geometry

        val selectedFirst = routeBadges(preview(routes, "route-0"))
        assertEquals(pointAlongRoute(points, 0.5), selectedFirst[0].coordinate)
        assertEquals(pointAlongRoute(points, 0.36), selectedFirst[1].coordinate)
        assertEquals(pointAlongRoute(points, 0.64), selectedFirst[2].coordinate)

        val selectedThird = routeBadges(preview(routes, "route-2"))
        assertEquals(pointAlongRoute(points, 0.36), selectedThird[0].coordinate)
        assertEquals(pointAlongRoute(points, 0.64), selectedThird[1].coordinate)
        assertEquals(pointAlongRoute(points, 0.5), selectedThird[2].coordinate)
        assertNotEquals(selectedThird[0].coordinate, selectedThird[1].coordinate)
    }

    @Test
    fun routeBadges_unknownSelectedIdFallsBackToFirstRoute() {
        val routes = listOf(
            testRoute("route-0", 1609.34 * 5, 600.0),
            testRoute("route-1", 1609.34 * 6, 720.0),
        )

        val badges = routeBadges(preview(routes, "missing"))

        assertTrue(badges[0].selected)
        assertFalse(badges[1].selected)
    }
}
