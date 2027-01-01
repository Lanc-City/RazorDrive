package com.razor.drive.ui.search

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.PlaceType
import com.razor.drive.model.SavedPlaces
import com.razor.drive.model.UserLocation
import java.util.Locale

/** Stable place id used when Home or Work is set from the current device location. */
const val CURRENT_LOCATION_PLACE_ID = "razor-current-location"

/** How the user chose the Home or Work location while the setup card is open. */
enum class ShortcutSetupSelection {
    CURRENT_LOCATION,
    SEARCH,
}

/**
 * State of the "Set Home" / "Set Work" modal card.
 *
 * The card opens with no keyboard or active search. The user can pick "Use where I am now" or
 * open the address search; a search result becomes [draft] until Save persists it. Cancel leaves
 * the saved shortcuts unchanged. Editing an existing shortcut keeps the saved place as the draft
 * so Save is possible without a new pick, and offers Remove to clear it.
 *
 * @property shortcut Home or Work being configured.
 * @property savedPlace Shortcut already persisted, or null when it is not set yet.
 * @property draft Place that Save will persist, or null until one is picked.
 * @property selection Source of [draft], or null while showing an already saved place.
 * @property addressSearchOpen True while the Where to? sheet is choosing a search result.
 */
data class ShortcutSetupState(
    val shortcut: PlaceShortcut,
    val savedPlace: PlaceResult? = null,
    val draft: PlaceResult? = null,
    val selection: ShortcutSetupSelection? = null,
    val addressSearchOpen: Boolean = false,
) {
    /** True when a saved shortcut can be cleared from the card. */
    val canRemove: Boolean get() = savedPlace != null

    /** True when Save can persist a location; a current-location pick also needs a live fix. */
    fun canSave(hasCurrentLocation: Boolean): Boolean = when (selection) {
        ShortcutSetupSelection.CURRENT_LOCATION -> hasCurrentLocation
        else -> draft != null
    }
}

/** Opens the setup card for [shortcut], pre-filled with its saved place when one exists. */
fun shortcutSetupFor(shortcut: PlaceShortcut, savedPlaces: SavedPlaces): ShortcutSetupState {
    val saved = savedPlaces.shortcut(shortcut)
    return ShortcutSetupState(
        shortcut = shortcut,
        savedPlace = saved,
        draft = saved,
    )
}

/** Selects the live device location as the draft Home or Work place. */
fun ShortcutSetupState.selectCurrentLocation(location: UserLocation, name: String): ShortcutSetupState =
    copy(
        draft = currentLocationPlace(location, name),
        selection = ShortcutSetupSelection.CURRENT_LOCATION,
        addressSearchOpen = false,
    )

/** Selects a search result as the draft Home or Work place, pending Save. */
fun ShortcutSetupState.selectSearchResult(place: PlaceResult): ShortcutSetupState =
    copy(
        draft = place,
        selection = ShortcutSetupSelection.SEARCH,
        addressSearchOpen = false,
    )

/** Hides the modal card while the address search sheet is open. */
fun ShortcutSetupState.openAddressSearch(): ShortcutSetupState = copy(addressSearchOpen = true)

/** Returns from address search to the setup card without losing the current draft. */
fun ShortcutSetupState.closeAddressSearch(): ShortcutSetupState = copy(addressSearchOpen = false)

/** Builds a place for the live device location. The coordinate is the one persisted on Save. */
fun currentLocationPlace(location: UserLocation, name: String): PlaceResult {
    val coordinate = location.coordinate
    return PlaceResult(
        id = CURRENT_LOCATION_PLACE_ID,
        name = name,
        subtitle = formatCoordinates(coordinate),
        coordinate = coordinate,
        type = PlaceType.PLACE,
        distanceMiles = null,
    )
}

/** Formats a coordinate for the "Use where I am now" details, for example `37.77490, -122.41940`. */
fun formatCoordinates(coordinate: GeoPoint): String =
    String.format(Locale.US, "%.5f, %.5f", coordinate.latitude, coordinate.longitude)
