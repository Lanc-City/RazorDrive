package com.razor.drive.ui.search

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.SavedPlaces
import com.razor.drive.model.UserLocation
import com.razor.drive.testPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutSetupStateTest {

    private val home = testPlace(
        id = "home",
        name = "Home sweet home",
        coordinate = GeoPoint(37.77, -122.42),
    )
    private val work = testPlace(
        id = "work",
        name = "Office",
        coordinate = GeoPoint(37.79, -122.40),
    )

    @Test
    fun unsetShortcut_startsCardWithoutDraftOrKeyboard() {
        val state = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces())

        assertEquals(PlaceShortcut.HOME, state.shortcut)
        assertNull(state.savedPlace)
        assertNull(state.draft)
        assertNull(state.selection)
        assertFalse("opening the card must not start in address search", state.addressSearchOpen)
        assertFalse(state.canSave(hasCurrentLocation = true))
        assertFalse(state.canSave(hasCurrentLocation = false))
        assertFalse(state.canRemove)
    }

    @Test
    fun currentLocationSelection_isSaveableWithLiveFixOnly() {
        val location = UserLocation(
            coordinate = GeoPoint(37.7749, -122.4194),
            accuracyMeters = 6f,
        )
        val state = shortcutSetupFor(PlaceShortcut.WORK, SavedPlaces())
            .selectCurrentLocation(location, "Current location")

        assertEquals(ShortcutSetupSelection.CURRENT_LOCATION, state.selection)
        assertTrue(state.canSave(hasCurrentLocation = true))
        assertFalse("without a live fix the current-location choice cannot be saved", state.canSave(hasCurrentLocation = false))
        assertEquals(GeoPoint(37.7749, -122.4194), state.draft?.coordinate)
        assertEquals("Current location", state.draft?.name)
        assertEquals("37.77490, -122.41940", state.draft?.subtitle)
        assertEquals(CURRENT_LOCATION_PLACE_ID, state.draft?.id)
        assertNull("picking a draft must not persist before Save", state.savedPlace)
    }

    @Test
    fun addressSearch_opensOverTheCardAndReturnsToTheSameDraft() {
        val open = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces()).openAddressSearch()
        assertTrue(open.addressSearchOpen)
        assertNull(open.draft)

        val selected = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces())
            .selectSearchResult(home)
            .openAddressSearch()
        assertTrue(selected.addressSearchOpen)
        assertEquals(home, selected.draft)

        val closed = selected.closeAddressSearch()
        assertFalse(closed.addressSearchOpen)
        assertEquals(home, closed.draft)
        assertEquals(ShortcutSetupSelection.SEARCH, closed.selection)
    }

    @Test
    fun searchResult_becomesDraftUntilSaveWithoutTouchingSavedShortcut() {
        val state = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces())
            .selectSearchResult(home)

        assertEquals(home, state.draft)
        assertEquals(ShortcutSetupSelection.SEARCH, state.selection)
        assertNull("choosing a search result is not saved until Save", state.savedPlace)
        assertTrue(state.canSave(hasCurrentLocation = false))
        assertFalse(state.canRemove)
    }

    @Test
    fun existingShortcut_opensPrefilledForEditingAndCanBeRemoved() {
        val state = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces(home = home, work = work))

        assertEquals(PlaceShortcut.HOME, state.shortcut)
        assertEquals(home, state.savedPlace)
        assertEquals(home, state.draft)
        assertNull(state.selection)
        assertFalse(state.addressSearchOpen)
        assertTrue(state.canRemove)
        assertTrue(state.canSave(hasCurrentLocation = false))
    }

    @Test
    fun changingExistingShortcut_replacesDraftButKeepsSavedPlaceForCancel() {
        val state = shortcutSetupFor(PlaceShortcut.HOME, SavedPlaces(home = home))
            .selectSearchResult(work)

        assertEquals(work, state.draft)
        assertEquals(home, state.savedPlace)
        assertTrue(state.canRemove)
    }
}
