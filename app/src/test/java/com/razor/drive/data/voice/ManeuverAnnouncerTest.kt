package com.razor.drive.data.voice

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManeuverAnnouncerTest {

    private val here = GeoPoint(37.7749, -122.4194)

    private fun step(
        id: String,
        instruction: String = "Turn right onto 2nd Street",
        icon: ManeuverIcon = ManeuverIcon.RIGHT,
    ) = RouteStep(
        id = id,
        instruction = instruction,
        icon = icon,
        location = here,
        distanceMeters = 500.0,
        durationSeconds = 50.0,
        roadName = "2nd Street",
    )

    private val turn = step("turn-1")
    private val next = step("turn-2", instruction = "Turn left onto 3rd Street", icon = ManeuverIcon.LEFT)
    private val arrive = step("arrive", instruction = "Arrive at destination", icon = ManeuverIcon.ARRIVE)

    @Test
    fun routeStart_speaksFirstManeuverWhateverTheDistance() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()

        val first = announcer.onProgress(turn, distanceToStepMeters = 2000.0)

        assertEquals("In 1.2 miles, turn right onto 2nd Street", first!!.text)
        assertTrue(first.firstOfRoute)
    }

    @Test
    fun firstManeuver_isNotRepeatedAsTheDriverApproachesIt() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()
        announcer.onProgress(turn, 600.0)

        assertNull(announcer.onProgress(turn, 400.0))
        assertNull(announcer.onProgress(turn, 120.0))
        assertNull(announcer.onProgress(turn, 5.0))
    }

    @Test
    fun laterManeuver_isSpokenOnceWhenItComesWithinRange() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()
        announcer.onProgress(turn, 600.0)

        assertNull("too far away yet", announcer.onProgress(next, 451.0))
        val due = announcer.onProgress(next, 450.0)
        assertEquals("In 0.3 miles, turn left onto 3rd Street", due!!.text)
        assertFalse(due.firstOfRoute)
        assertNull("must not repeat", announcer.onProgress(next, 300.0))
        assertNull("must not repeat", announcer.onProgress(next, 30.0))
    }

    @Test
    fun arrival_isSpokenOnlyWhenTheDestinationIsClose() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()
        announcer.onProgress(turn, 800.0)

        assertNull(announcer.onProgress(arrive, 500.0))
        assertNull(announcer.onProgress(arrive, 161.0))
        val due = announcer.onProgress(arrive, 150.0)
        assertEquals("In 500 feet, arrive at destination", due!!.text)
        assertNull(announcer.onProgress(arrive, 80.0))
    }

    @Test
    fun routeWithNoManeuvers_speaksNothingAtStartAndAnnouncesArrivalWhenClose() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()

        assertNull(announcer.onProgress(arrive, 1000.0))
        assertNull(announcer.onProgress(arrive, 400.0))

        val due = announcer.onProgress(arrive, 100.0)
        assertEquals("In 350 feet, arrive at destination", due!!.text)
        assertFalse(due.firstOfRoute)
    }

    @Test
    fun skippedManeuver_isNeverSpoken() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()
        announcer.onProgress(turn, 500.0)

        // A single update after the driver has already passed the next turn.
        val due = announcer.onProgress(arrive, 140.0)

        assertEquals("In 450 feet, arrive at destination", due!!.text)
    }

    @Test
    fun noStep_announcesNothing() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()

        assertNull(announcer.onProgress(null, 10.0))
    }

    @Test
    fun newRoute_speaksItsFirstManeuverAgain() {
        val announcer = ManeuverAnnouncer()
        announcer.onRouteStarted()
        announcer.onProgress(turn, 800.0)
        announcer.onRouteEnded()

        announcer.onRouteStarted()
        val again = announcer.onProgress(turn, 800.0)

        assertEquals("In 0.5 miles, turn right onto 2nd Street", again!!.text)
        assertTrue(again.firstOfRoute)
    }

    @Test
    fun spokenDistance_usesFeetBelowTwoTenthsOfAMileAndMilesAbove() {
        assertEquals("50 feet", spokenDistance(0.0))
        assertEquals("50 feet", spokenDistance(10.0))
        assertEquals("350 feet", spokenDistance(100.0))
        assertEquals("500 feet", spokenDistance(150.0))
        assertEquals("1000 feet", spokenDistance(300.0))
        assertEquals("0.2 miles", spokenDistance(322.0))
        assertEquals("0.3 miles", spokenDistance(450.0))
        assertEquals("1 mile", spokenDistance(1609.344))
        assertEquals("2 miles", spokenDistance(3218.688))
        assertEquals("1.2 miles", spokenDistance(2000.0))
    }
}
