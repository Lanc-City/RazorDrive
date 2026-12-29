package com.razor.drive.ui.search

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteSummaryTest {

    private val here = GeoPoint(37.7749, -122.4194)

    private fun step(
        index: Int,
        roadName: String,
        distanceMeters: Double,
        icon: ManeuverIcon = ManeuverIcon.STRAIGHT,
    ) = RouteStep(
        id = "step-$index",
        instruction = if (roadName.isEmpty()) "Arrive at destination" else "Continue onto $roadName",
        icon = icon,
        location = here,
        distanceMeters = distanceMeters,
        durationSeconds = distanceMeters / 10.0,
        roadName = roadName,
    )

    private fun route(vararg steps: RouteStep) = DrivingRoute(
        id = "route",
        distanceMeters = steps.sumOf { it.distanceMeters },
        durationSeconds = steps.sumOf { it.durationSeconds },
        geometry = listOf(here, here),
        steps = steps.toList(),
    )

    @Test
    fun routeViaSummary_listsNamedRoadsInTravelOrder() {
        val route = route(
            step(0, "US-30", 5000.0),
            step(1, "Arsenal Road", 3000.0),
            step(2, "US-30 E", 8000.0),
            step(3, "", 0.0, ManeuverIcon.ARRIVE),
        )

        assertEquals("US-30 · Arsenal Road · US-30 E", routeViaSummary(route))
    }

    @Test
    fun routeViaSummary_keepsTheLongestRoadsAndKeepsTravelOrder() {
        val route = route(
            step(0, "Short Street", 200.0),
            step(1, "Long Highway", 9000.0),
            step(2, "Medium Road", 4000.0),
            step(3, "Tiny Lane", 100.0),
        )

        assertEquals("Long Highway · Medium Road", routeViaSummary(route, maxRoads = 2))
    }

    @Test
    fun routeViaSummary_mergesRepeatedNeighborRoads() {
        val route = route(
            step(0, "Main Street", 1000.0),
            step(1, "Main Street", 1200.0),
            step(2, "Oak Avenue", 800.0),
            step(3, "Main Street", 900.0),
        )

        assertEquals("Main Street · Oak Avenue · Main Street", routeViaSummary(route))
    }

    @Test
    fun routeViaSummary_ignoresArrivalRoadAndBlankNames() {
        val route = route(
            step(0, "  Market Street  ", 1000.0),
            step(1, "", 500.0),
            step(2, "Destination Road", 0.0, ManeuverIcon.ARRIVE),
        )

        assertEquals("Market Street", routeViaSummary(route))
    }

    @Test
    fun routeViaSummary_isNullWhenNoRoadIsNamed() {
        assertNull(routeViaSummary(route(step(0, "", 1000.0))))
        assertNull(routeViaSummary(route(step(0, "Market Street", 1000.0)), maxRoads = 0))
    }
}
