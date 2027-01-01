package com.razor.drive.ui.map

import androidx.compose.runtime.Immutable
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.SavedPlaces

/**
 * One saved Home or Work shortcut drawn as a pin on the map.
 *
 * The pin uses the same house (Home) or briefcase (Work) glyph as the matching shortcut button.
 * Its coordinate is the saved place coordinate, so moving or clearing the saved place moves or
 * removes the pin on the next state update.
 *
 * @property shortcut Home or Work, which picks the distinct pin icon and color.
 * @property place Saved place whose coordinate the pin tip points at.
 */
@Immutable
data class SavedPlacePin(
    val shortcut: PlaceShortcut,
    val place: PlaceResult,
)

/** Returns the saved Home and Work places that need map pins, in Home-then-Work order. */
fun savedPlacePins(savedPlaces: SavedPlaces): List<SavedPlacePin> = buildList {
    savedPlaces.home?.let { add(SavedPlacePin(PlaceShortcut.HOME, it)) }
    savedPlaces.work?.let { add(SavedPlacePin(PlaceShortcut.WORK, it)) }
}
