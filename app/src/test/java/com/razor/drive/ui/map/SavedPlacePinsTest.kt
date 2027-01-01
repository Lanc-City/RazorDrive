package com.razor.drive.ui.map

import com.razor.drive.R
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.SavedPlaces
import com.razor.drive.testPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlacePinsTest {

    private val home = testPlace(
        id = "home",
        name = "Home",
        coordinate = GeoPoint(37.71, -122.43),
    )
    private val work = testPlace(
        id = "work",
        name = "Work",
        coordinate = GeoPoint(37.79, -122.39),
    )

    @Test
    fun noSavedShortcuts_haveNoMapPins() {
        assertTrue(savedPlacePins(SavedPlaces()).isEmpty())
    }

    @Test
    fun savedHomeAndWork_getPinsWithDistinctIconsAndSavedCoordinates() {
        val pins = savedPlacePins(SavedPlaces(home = home, work = work))

        assertEquals(listOf(PlaceShortcut.HOME, PlaceShortcut.WORK), pins.map { it.shortcut })
        assertEquals(home.coordinate, pins[0].place.coordinate)
        assertEquals(work.coordinate, pins[1].place.coordinate)
        assertEquals(R.drawable.ic_shortcut_home, pins[0].shortcut.iconRes)
        assertEquals(R.drawable.ic_shortcut_work, pins[1].shortcut.iconRes)
        assertNotEquals(
            "Home and Work pins must use different glyphs",
            pins[0].shortcut.iconRes,
            pins[1].shortcut.iconRes,
        )
        assertNotEquals(
            "Home and Work pins must use different colors",
            SavedPlacePinRenderer.color(PlaceShortcut.HOME),
            SavedPlacePinRenderer.color(PlaceShortcut.WORK),
        )
        assertNotEquals(
            SavedPlacePinRenderer.imageId(PlaceShortcut.HOME),
            SavedPlacePinRenderer.imageId(PlaceShortcut.WORK),
        )
    }

    @Test
    fun changedHome_movesItsPinWithoutAffectingWork() {
        val movedHome = testPlace(
            id = "home",
            name = "Home",
            coordinate = GeoPoint(37.75, -122.45),
        )

        val pins = savedPlacePins(SavedPlaces(home = movedHome, work = work))

        val homePin = pins.single { it.shortcut == PlaceShortcut.HOME }
        val workPin = pins.single { it.shortcut == PlaceShortcut.WORK }
        assertEquals(movedHome.coordinate, homePin.place.coordinate)
        assertEquals(work.coordinate, workPin.place.coordinate)
    }

    @Test
    fun clearedShortcut_removesItsPin() {
        val onlyWork = savedPlacePins(SavedPlaces(work = work))
        assertEquals(listOf(PlaceShortcut.WORK), onlyWork.map { it.shortcut })

        val onlyHome = savedPlacePins(SavedPlaces(home = home))
        assertEquals(listOf(PlaceShortcut.HOME), onlyHome.map { it.shortcut })

        assertTrue(savedPlacePins(SavedPlaces(home = null, work = null)).isEmpty())
    }

    @Test
    fun placeResultIdsDoNotDecidePinIcon() {
        // A current-location Home and a searched Work still get their own shortcut icon.
        val current = PlaceResult(
            id = "razor-current-location",
            name = "Current location",
            subtitle = "37.77490, -122.41940",
            coordinate = GeoPoint(37.7749, -122.4194),
            type = testPlace().type,
            distanceMiles = null,
        )
        val pins = savedPlacePins(SavedPlaces(home = current, work = work))

        assertEquals(R.drawable.ic_shortcut_home, pins[0].shortcut.iconRes)
        assertEquals(R.drawable.ic_shortcut_work, pins[1].shortcut.iconRes)
    }
}
