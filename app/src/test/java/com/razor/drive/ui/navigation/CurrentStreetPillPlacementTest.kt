package com.razor.drive.ui.navigation

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrentStreetPillPlacementTest {

    @Test
    fun placeStreetPillBelowPuck_centersPillUnderPuckAndClearsItsRadius() {
        val placement = placeStreetPillBelowPuck(
            puck = Offset(500f, 800f),
            viewportWidthPx = 1080,
            viewportHeightPx = 2000,
            pillWidthPx = 200,
            pillHeightPx = 60,
            gapPx = 30f,
            edgeMarginPx = 24f,
            puckRadiusPx = 55f,
        )
        assertEquals(StreetPillPlacement(400, 885), placement)
    }

    @Test
    fun placeStreetPillBelowPuck_clampsInsideLeftRightAndBottomEdges() {
        val nearLeft = placeStreetPillBelowPuck(
            Offset(20f, 400f), 1000, 2000, 200, 60, 20f, 24f, 40f,
        )
        assertEquals(StreetPillPlacement(24, 460), nearLeft)

        val nearRight = placeStreetPillBelowPuck(
            Offset(990f, 400f), 1000, 2000, 200, 60, 20f, 24f, 40f,
        )
        assertEquals(StreetPillPlacement(776, 460), nearRight)

        val nearBottom = placeStreetPillBelowPuck(
            Offset(500f, 1970f), 1000, 2000, 200, 60, 20f, 24f, 40f,
        )
        assertEquals(StreetPillPlacement(400, 1916), nearBottom)
    }

    @Test
    fun placeStreetPillBelowPuck_hidesWhenPuckIsOffScreenOrSizesAreInvalid() {
        assertNull(placeStreetPillBelowPuck(null, 1000, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(-1f, 400f), 1000, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(1001f, 400f), 1000, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(500f, 2001f), 1000, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(Float.NaN, 400f), 1000, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(500f, 400f), 0, 2000, 200, 60, 20f, 24f))
        assertNull(placeStreetPillBelowPuck(Offset(500f, 400f), 1000, 2000, 0, 60, 20f, 24f))
    }

    @Test
    fun isStreetLevelZoom_hidesBelowThresholdAndShowsAtOrAboveIt() {
        assertEquals(14.5f, STREET_LEVEL_MIN_ZOOM, 0f)

        assertFalse("overview zooms are hidden", isStreetLevelZoom(10f))
        assertFalse(isStreetLevelZoom(14.49f))
        assertFalse("unknown zoom stays hidden until the map reports one", isStreetLevelZoom(null))
        assertFalse(isStreetLevelZoom(Float.NaN))
        assertFalse(isStreetLevelZoom(Float.POSITIVE_INFINITY))

        assertTrue("the threshold itself is street level", isStreetLevelZoom(STREET_LEVEL_MIN_ZOOM))
        assertTrue("default browsing zoom is street level", isStreetLevelZoom(15.5f))
        assertTrue("driving zoom is street level", isStreetLevelZoom(16.5f))
        assertTrue("active navigation zoom is street level", isStreetLevelZoom(18.9f))
    }

    @Test
    fun shouldShowCurrentStreetPill_requiresStreetNamePuckAndStreetLevelZoom() {
        val puck = Offset(500f, 800f)

        assertTrue(shouldShowCurrentStreetPill("South Van Ness Avenue", puck, cameraZoom = 16.5f))
        assertTrue(shouldShowCurrentStreetPill("Market Street", puck, cameraZoom = STREET_LEVEL_MIN_ZOOM))
        assertFalse("zoomed out hides a valid street", shouldShowCurrentStreetPill("Market Street", puck, 14.4f))
        assertFalse("no street hides the pill", shouldShowCurrentStreetPill(null, puck, 16.5f))
        assertFalse("a blank street hides the pill", shouldShowCurrentStreetPill("   ", puck, 16.5f))
        assertFalse("an off-screen puck hides the pill", shouldShowCurrentStreetPill("Market Street", null, 16.5f))
        assertFalse("unknown zoom hides the pill", shouldShowCurrentStreetPill("Market Street", puck, null))
    }
}
