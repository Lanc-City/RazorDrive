package com.razor.drive.ui.navigation

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationBannerFormatTest {

    private fun step(
        icon: ManeuverIcon,
        instruction: String,
        distanceMeters: Double = 100.0,
    ) = RouteStep(
        id = "step-${icon.name}",
        instruction = instruction,
        icon = icon,
        location = GeoPoint(37.7749, -122.4194),
        distanceMeters = distanceMeters,
        durationSeconds = 10.0,
        roadName = "Market Street",
    )

    @Test
    fun abbreviateStreetText_shortensDirectionalsAndSuffixes() {
        assertEquals(
            "Turn right onto S Van Ness Ave",
            abbreviateStreetText("Turn right onto South Van Ness Avenue"),
        )
        assertEquals(
            "Turn left onto Market St",
            abbreviateStreetText("Turn left onto Market Street"),
        )
        assertEquals(
            "Head N on Market St",
            abbreviateStreetText("Head north on Market Street"),
        )
        assertEquals(
            "Keep W onto E Rd",
            abbreviateStreetText("Keep West onto East Road"),
        )
        assertEquals(
            "Turn right onto Sunset Blvd",
            abbreviateStreetText("Turn right onto Sunset Boulevard"),
        )
        assertEquals(
            "Turn left onto Martin Luther King Jr Dr",
            abbreviateStreetText("Turn left onto Martin Luther King Jr Drive"),
        )
        assertEquals(
            "Exit onto Ave des Champs-Élysées",
            abbreviateStreetText("Exit onto Avenue des Champs-Élysées"),
        )
    }

    @Test
    fun abbreviateStreetText_keepsWordsThatOnlyContainStreetWords() {
        assertEquals(
            "Turn right onto Streetcar Ave",
            abbreviateStreetText("Turn right onto Streetcar Avenue"),
        )
        assertEquals(
            "Turn right onto Driver Rd",
            abbreviateStreetText("Turn right onto Driver Road"),
        )
        assertEquals(
            "Drive N on Market St",
            abbreviateStreetText("Drive north on Market Street"),
        )
    }

    @Test
    fun bannerInstruction_compactsArrivalSidesAndAbbreviatesRoads() {
        assertEquals("Destination on right", bannerInstruction("Destination is on the right"))
        assertEquals("Destination on left", bannerInstruction("Destination is on the left"))
        assertEquals("Arrive at destination", bannerInstruction("Arrive at destination"))
        assertEquals(
            "Turn right onto Market St",
            bannerInstruction("Turn right onto Market Street"),
        )
    }

    @Test
    fun formatBannerDistance_putsDistanceFirstWithoutInPrefix() {
        assertEquals("Now", formatBannerDistance(0.0))
        assertEquals("Now", formatBannerDistance(20.0))
        assertEquals("70 ft", formatBannerDistance(21.0))
        assertEquals("330 ft", formatBannerDistance(100.0))
        assertEquals("820 ft", formatBannerDistance(250.0))
        assertEquals("0.2 mi", formatBannerDistance(400.0))
        assertEquals("0.3 mi", formatBannerDistance(482.8))
        assertEquals("3.1 mi", formatBannerDistance(5000.0))
    }

    @Test
    fun navigationBannerState_distinguishesStandardArrivalAndRerouting() {
        assertEquals(
            NavigationBannerState.STANDARD,
            navigationBannerState(ManeuverIcon.RIGHT, isRerouting = false),
        )
        assertEquals(
            NavigationBannerState.ARRIVAL,
            navigationBannerState(ManeuverIcon.ARRIVE, isRerouting = false),
        )
        assertEquals(
            NavigationBannerState.REROUTING,
            navigationBannerState(ManeuverIcon.RIGHT, isRerouting = true),
        )
        assertEquals(
            "rerouting wins over an old arrival icon",
            NavigationBannerState.REROUTING,
            navigationBannerState(ManeuverIcon.ARRIVE, isRerouting = true),
        )
    }

    @Test
    fun followUpPreview_showsShortFollowUpAndArrival() {
        val turn = step(ManeuverIcon.RIGHT, "Turn right onto Market Street", distanceMeters = 120.0)
        val arrival = step(ManeuverIcon.ARRIVE, "Destination is on the right", distanceMeters = 0.0)
        val nextTurn = step(ManeuverIcon.LEFT, "Turn left onto 3rd Street", distanceMeters = 300.0)

        assertEquals("Destination on right", followUpPreview(turn, arrival))
        assertEquals("Turn left onto 3rd St", followUpPreview(turn, nextTurn))
        assertNull("no next step", followUpPreview(turn, null))
        assertNull("no current step", followUpPreview(null, arrival))
    }

    @Test
    fun followUpPreview_hidesDistantFollowUpAndEndsAtArrival() {
        val longRoad = step(ManeuverIcon.RIGHT, "Turn right onto Market Street", distanceMeters = 900.0)
        val arrival = step(ManeuverIcon.ARRIVE, "Arrive at destination", distanceMeters = 0.0)
        val atLimit = step(ManeuverIcon.RIGHT, "Turn right onto Market Street", distanceMeters = FOLLOW_UP_AHEAD_METERS)

        assertNull("a far follow-up step is not previewed", followUpPreview(longRoad, arrival))
        assertEquals(
            "the threshold is inclusive",
            "Arrive at destination",
            followUpPreview(atLimit, arrival),
        )
        assertNull(
            "an arrival has no follow-up",
            followUpPreview(arrival, step(ManeuverIcon.RIGHT, "Turn right onto Market Street")),
        )
    }
}
