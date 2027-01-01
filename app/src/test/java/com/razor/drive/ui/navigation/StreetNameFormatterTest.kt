package com.razor.drive.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreetNameFormatterTest {

    @Test
    fun formatStreetName_abbreviatesCardinalDirectionalsAndCommonSuffixes() {
        assertEquals("S Van Ness Ave", formatStreetName("South Van Ness Avenue"))
        assertEquals("N Market St", formatStreetName("North Market Street"))
        assertEquals("E Main Rd", formatStreetName("East Main Road"))
        assertEquals("W Sunset Blvd", formatStreetName("West Sunset Boulevard"))
        assertEquals("Martin Luther King Jr Dr", formatStreetName("Martin Luther King Jr Drive"))
        assertEquals("Market St", formatStreetName("Market Street"))
    }

    @Test
    fun formatStreetName_keepsLongerWordsThatOnlyContainSuffixLetters() {
        assertEquals("Streetcar Ave", formatStreetName("Streetcar Avenue"))
        assertEquals("Driver Rd", formatStreetName("Driver Road"))
        assertEquals("Boulevardier Dr", formatStreetName("Boulevardier Drive"))
    }

    @Test
    fun formatStreetName_handlesBlankNames() {
        assertEquals("", formatStreetName(null))
        assertEquals("", formatStreetName("   "))
        assertNull(currentStreetPillLabel("   "))
        assertEquals("S 2nd St", currentStreetPillLabel("South 2nd Street"))
    }
}
