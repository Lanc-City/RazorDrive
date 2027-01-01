package com.razor.drive.ui.map

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpcomingStreetCalloutsTest {

    private fun point(metersNorth: Double): GeoPoint =
        GeoPoint(37.7749 + metersNorth / 111_194.93, -122.4194)

    private fun step(
        index: Int,
        icon: ManeuverIcon,
        location: GeoPoint,
        roadName: String,
    ) = RouteStep(
        id = "step-$index",
        instruction = if (roadName.isEmpty()) "Arrive at destination" else "Turn onto $roadName",
        icon = icon,
        location = location,
        distanceMeters = 100.0,
        durationSeconds = 10.0,
        roadName = roadName,
    )

    private val steps = listOf(
        step(0, ManeuverIcon.STRAIGHT, point(0.0), "Market Street"),
        step(1, ManeuverIcon.RIGHT, point(400.0), "South Van Ness Avenue"),
        step(2, ManeuverIcon.LEFT, point(410.0), "South Van Ness Avenue"),
        step(3, ManeuverIcon.LEFT, point(800.0), "Mission Street"),
        step(4, ManeuverIcon.LEFT, point(1200.0), "3rd Street"),
        step(5, ManeuverIcon.ARRIVE, point(1500.0), ""),
    )

    @Test
    fun upcomingStreetCallouts_selectsNextThreeAbbreviatedDistinctStreets() {
        val callouts = upcomingStreetCallouts(steps, stepIndex = 1)

        assertEquals(listOf("S Van Ness Ave", "Mission St", "3rd St"), callouts.map { it.text })
        assertTrue("the next turn street is highlighted", callouts.first().isNext)
        assertFalse("follow-up streets are not highlighted", callouts[1].isNext)
        assertFalse(callouts[2].isNext)
    }

    @Test
    fun upcomingStreetCallouts_capsCountAndHonorsSpacing() {
        val crowded = listOf(
            step(0, ManeuverIcon.RIGHT, point(0.0), "First Street"),
            step(1, ManeuverIcon.LEFT, point(20.0), "Second Street"),
            step(2, ManeuverIcon.LEFT, point(40.0), "Third Street"),
            step(3, ManeuverIcon.LEFT, point(300.0), "Fourth Street"),
        )
        val callouts = upcomingStreetCallouts(crowded, stepIndex = 0, maxCount = 2)

        assertEquals(
            "a step 20 m after the first is skipped as clutter, and the count is capped",
            listOf("First St", "Fourth St"),
            callouts.map { it.text },
        )
    }

    @Test
    fun upcomingStreetCallouts_emptyWhenNoStepsOrArrivalOnly() {
        assertTrue(upcomingStreetCallouts(emptyList(), stepIndex = 0).isEmpty())
        val arrivalOnly = listOf(step(0, ManeuverIcon.ARRIVE, point(0.0), ""))
        assertTrue(upcomingStreetCallouts(arrivalOnly, stepIndex = 0).isEmpty())
    }
}
