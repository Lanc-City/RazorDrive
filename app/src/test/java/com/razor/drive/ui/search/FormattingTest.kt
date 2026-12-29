package com.razor.drive.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattingTest {

    @Test
    fun formatMiles_roundsToOneDecimal() {
        assertEquals("2.4 mi", formatMiles(2.36))
        assertEquals("12.0 mi", formatMiles(12.0))
        assertEquals("0.1 mi", formatMiles(0.06))
    }

    @Test
    fun formatMiles_tinyDistancesUseLessThanPrefix() {
        assertEquals("<0.1 mi", formatMiles(0.0))
        assertEquals("<0.1 mi", formatMiles(0.04))
    }

    @Test
    fun formatDuration_usesMinutesUnderOneHour() {
        assertEquals("1 min", formatDuration(5.0))
        assertEquals("7 min", formatDuration(390.0))
        assertEquals("7 min", formatDuration(389.6))
    }

    @Test
    fun formatDuration_usesHoursAndMinutesFromOneHour() {
        assertEquals("1 h", formatDuration(3600.0))
        assertEquals("1 h 5 min", formatDuration(3900.0))
        assertEquals("2 h 1 min", formatDuration(7201.0))
    }

    @Test
    fun formatManeuverDistance_usesNowFeetAndMiles() {
        assertEquals("Now", formatManeuverDistance(0.0))
        assertEquals("Now", formatManeuverDistance(20.0))
        assertEquals("In 70 ft", formatManeuverDistance(21.0))
        assertEquals("In 330 ft", formatManeuverDistance(100.0))
        assertEquals("In 820 ft", formatManeuverDistance(250.0))
        assertEquals("In 0.2 mi", formatManeuverDistance(400.0))
        assertEquals("In 3.1 mi", formatManeuverDistance(5000.0))
    }

    @Test
    fun formatMetersAsMiles_convertsFromMeters() {
        assertEquals("1.0 mi", formatMetersAsMiles(1609.344))
        assertEquals("4.3 mi", formatMetersAsMiles(6920.0))
    }
}
