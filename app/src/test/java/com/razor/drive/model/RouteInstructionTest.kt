package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteInstructionTest {

    @Test
    fun instructionFor_turnsIncludeModifierAndRoad() {
        assertEquals("Turn right onto Market Street", instructionFor("turn", "right", "Market Street"))
        assertEquals("Turn left onto 2nd Street", instructionFor("turn", "left", "2nd Street"))
        assertEquals("Turn slightly left onto Larkin Street", instructionFor("turn", "slight left", "Larkin Street"))
        assertEquals("Turn slightly right onto Pine Street", instructionFor("turn", "slight right", "Pine Street"))
        assertEquals("Make a sharp left onto A Street", instructionFor("turn", "sharp left", "A Street"))
        assertEquals("Make a sharp right onto B Street", instructionFor("turn", "sharp right", "B Street"))
        assertEquals("Make a U-turn onto C Street", instructionFor("turn", "uturn", "C Street"))
        assertEquals("Continue straight onto Market Street", instructionFor("turn", "straight", "Market Street"))
    }

    @Test
    fun instructionFor_emptyRoadName_usesTheActionOnly() {
        assertEquals("Turn right", instructionFor("turn", "right", ""))
        assertEquals("Continue straight", instructionFor("turn", "straight", ""))
        assertEquals("Continue", instructionFor("new name", "straight", ""))
    }

    @Test
    fun instructionFor_roundabouts_includeExitNumber() {
        assertEquals(
            "At the roundabout, take exit 5 onto Avenue des Champs-Élysées",
            instructionFor("rotary", "right", "Avenue des Champs-Élysées", exitNumber = 5),
        )
        assertEquals(
            "Enter the roundabout onto Main Street",
            instructionFor("roundabout", "right", "Main Street", exitNumber = 0),
        )
        assertEquals(
            "Exit the roundabout onto Main Street",
            instructionFor("exit roundabout", "right", "Main Street"),
        )
    }

    @Test
    fun instructionFor_rampsMergesAndForks() {
        assertEquals("Take the ramp on the right onto US 101", instructionFor("on ramp", "slight right", "US 101"))
        assertEquals("Take the exit on the left onto I 80", instructionFor("off ramp", "slight left", "I 80"))
        assertEquals("Merge left onto I 80", instructionFor("merge", "slight left", "I 80"))
        assertEquals("Keep right onto Route 1", instructionFor("fork", "slight right", "Route 1"))
        assertEquals("Continue straight onto Market Street", instructionFor("fork", "straight", "Market Street"))
        assertEquals(
            "Turn left at the end of the road onto Elm Street",
            instructionFor("end of road", "left", "Elm Street"),
        )
    }

    @Test
    fun instructionFor_departNotificationAndUnknownTypes() {
        assertEquals("Head out on Market Street", instructionFor("depart", "right", "Market Street"))
        assertEquals("Head out", instructionFor("depart", "", ""))
        assertEquals("Continue onto Market Street", instructionFor("notification", "", "Market Street"))
        assertEquals("Continue onto Market Street", instructionFor("something new", "", "Market Street"))
    }

    @Test
    fun instructionFor_arrive_showsDestinationSideWhenKnown() {
        assertEquals("Arrive at destination", instructionFor("arrive", "", "Sutter Street"))
        assertEquals("Destination is on the left", instructionFor("arrive", "left", "Sutter Street"))
        assertEquals("Destination is on the right", instructionFor("arrive", "right", ""))
    }

    @Test
    fun instructionFor_newNameAndContinue() {
        assertEquals("Continue onto Larkin Street", instructionFor("new name", "slight right", "Larkin Street"))
        assertEquals("Keep left onto Market Street", instructionFor("continue", "slight left", "Market Street"))
        assertEquals("Keep right onto Market Street", instructionFor("continue", "right", "Market Street"))
        assertEquals("Continue onto Market Street", instructionFor("continue", "straight", "Market Street"))
    }

    @Test
    fun maneuverIconFor_mapsTypesAndModifiers() {
        assertEquals(ManeuverIcon.ARRIVE, maneuverIconFor("arrive", "left"))
        assertEquals(ManeuverIcon.ROUNDABOUT, maneuverIconFor("rotary", "right"))
        assertEquals(ManeuverIcon.ROUNDABOUT, maneuverIconFor("roundabout", "straight"))
        assertEquals(ManeuverIcon.ROUNDABOUT, maneuverIconFor("exit roundabout", "right"))
        assertEquals(ManeuverIcon.STRAIGHT, maneuverIconFor("depart", "left"))
        assertEquals(ManeuverIcon.LEFT, maneuverIconFor("turn", "left"))
        assertEquals(ManeuverIcon.SLIGHT_LEFT, maneuverIconFor("turn", "slight left"))
        assertEquals(ManeuverIcon.SHARP_LEFT, maneuverIconFor("turn", "sharp left"))
        assertEquals(ManeuverIcon.RIGHT, maneuverIconFor("turn", "right"))
        assertEquals(ManeuverIcon.SLIGHT_RIGHT, maneuverIconFor("fork", "slight right"))
        assertEquals(ManeuverIcon.SHARP_RIGHT, maneuverIconFor("turn", "sharp right"))
        assertEquals(ManeuverIcon.U_TURN, maneuverIconFor("turn", "uturn"))
        assertEquals(ManeuverIcon.STRAIGHT, maneuverIconFor("turn", "straight"))
        assertEquals(ManeuverIcon.STRAIGHT, maneuverIconFor("new name", ""))
    }
}
