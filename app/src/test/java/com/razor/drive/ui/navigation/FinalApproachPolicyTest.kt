package com.razor.drive.ui.navigation

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.model.destinationPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinalApproachPolicyTest {

    private val origin = GeoPoint(37.7749, -122.4194)

    private fun northOf(point: GeoPoint, meters: Double): GeoPoint =
        GeoPoint(point.latitude + meters / 111_194.93, point.longitude)

    private fun eastOf(point: GeoPoint, meters: Double): GeoPoint = destinationPoint(point, 90.0, meters)

    private fun arrivalStep(instruction: String = "Arrive at destination") = RouteStep(
        id = "arrive",
        instruction = instruction,
        icon = ManeuverIcon.ARRIVE,
        location = origin,
        distanceMeters = 0.0,
        durationSeconds = 0.0,
        roadName = "",
    )

    @Test
    fun rerouteGate_blocksOffRouteConfirmationOnlyInsideNearDestinationWindow() {
        assertEquals(243.84, FinalApproachPolicy.NEAR_DESTINATION_METERS, 0.0001)

        assertTrue(FinalApproachPolicy.isFinalApproach(10.0))
        assertTrue(FinalApproachPolicy.isFinalApproach(FinalApproachPolicy.NEAR_DESTINATION_METERS))
        assertFalse(FinalApproachPolicy.isFinalApproach(FinalApproachPolicy.NEAR_DESTINATION_METERS + 0.01))
        assertFalse(FinalApproachPolicy.isFinalApproach(Double.NaN))
        assertFalse(FinalApproachPolicy.isFinalApproach(null))

        assertFalse(FinalApproachPolicy.allowsOffRouteConfirmation(200.0))
        assertFalse(FinalApproachPolicy.allowsOffRouteConfirmation(FinalApproachPolicy.NEAR_DESTINATION_METERS))
        assertTrue(FinalApproachPolicy.allowsOffRouteConfirmation(300.0))
    }

    @Test
    fun destinationRing_showsInPreviewAndOnlyOnFinalApproachWhileOnRoute() {
        assertTrue(FinalApproachPolicy.shouldShowDestinationMarker(false, offRoute = false, remainingDistanceMeters = null))
        assertTrue(
            FinalApproachPolicy.shouldShowDestinationMarker(
                isNavigating = true,
                offRoute = false,
                remainingDistanceMeters = 120.0,
            ),
        )
        assertFalse(
            "the open ring stays hidden on the normal stretch of navigation",
            FinalApproachPolicy.shouldShowDestinationMarker(
                isNavigating = true,
                offRoute = false,
                remainingDistanceMeters = 600.0,
            ),
        )
        assertFalse(
            "no open ring while rerouting near the destination",
            FinalApproachPolicy.shouldShowDestinationMarker(
                isNavigating = true,
                offRoute = true,
                remainingDistanceMeters = 120.0,
            ),
        )
    }

    @Test
    fun arrivalSide_usesRightHandSideOfApproachHeading() {
        val approachStart = origin
        val approachEnd = northOf(origin, 80.0)

        assertEquals(
            "east of a northbound approach is on the right",
            ArrivalSide.RIGHT,
            FinalApproachPolicy.arrivalSideFor(
                approachStart,
                approachEnd,
                eastOf(approachEnd, 12.0),
                fallback = ArrivalSide.LEFT,
            ),
        )
        assertEquals(
            "west of a northbound approach is on the left",
            ArrivalSide.LEFT,
            FinalApproachPolicy.arrivalSideFor(
                approachStart,
                approachEnd,
                eastOf(approachEnd, -12.0),
                fallback = ArrivalSide.RIGHT,
            ),
        )
        assertEquals(
            "south of an eastbound approach is on the right",
            ArrivalSide.RIGHT,
            FinalApproachPolicy.arrivalSideFor(
                approachEnd,
                eastOf(approachEnd, 80.0),
                northOf(eastOf(approachEnd, 80.0), -15.0),
                fallback = ArrivalSide.LEFT,
            ),
        )
    }

    @Test
    fun arrivalSide_keepsInstructionFallbackWhenDestinationIsOnTheApproachLine() {
        val approachStart = origin
        val approachEnd = northOf(origin, 80.0)

        assertEquals(
            "a destination on the line keeps the instruction's side",
            ArrivalSide.LEFT,
            FinalApproachPolicy.arrivalSideFor(
                approachStart,
                approachEnd,
                approachEnd,
                fallback = ArrivalSide.LEFT,
            ),
        )
        assertEquals(
            ArrivalSide.LEFT,
            FinalApproachPolicy.arrivalSideFromInstruction("Arrive at destination on the left"),
        )
        assertEquals(
            ArrivalSide.RIGHT,
            FinalApproachPolicy.arrivalSideFromInstruction("Destination is on the right"),
        )
        assertEquals(ArrivalSide.UNKNOWN, FinalApproachPolicy.arrivalSideFromInstruction("Arrive at destination"))
    }

    @Test
    fun adjustedArrivalStep_normalizesSideFromFinalApproachGeometry() {
        val end = northOf(origin, 120.0)
        val route = DrivingRoute(
            id = "route-0",
            distanceMeters = 120.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, end),
            steps = emptyList(),
        )
        val destinationOnRight = eastOf(end, 10.0)

        val adjusted = FinalApproachPolicy.adjustedArrivalStep(
            route,
            destinationOnRight,
            arrivalStep("Destination is on the left"),
        )
        assertEquals("Destination is on the right", adjusted.instruction)

        val destinationOnLine = end
        val kept = FinalApproachPolicy.adjustedArrivalStep(
            route,
            destinationOnLine,
            arrivalStep("Destination is on the left"),
        )
        assertEquals("Destination is on the left", kept.instruction)

        val turn = RouteStep(
            id = "turn",
            instruction = "Turn right onto Market Street",
            icon = ManeuverIcon.RIGHT,
            location = origin,
            distanceMeters = 100.0,
            durationSeconds = 15.0,
            roadName = "Market Street",
        )
        assertEquals(turn, FinalApproachPolicy.adjustedArrivalStep(route, destinationOnRight, turn))
    }
}
