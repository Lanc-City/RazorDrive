package com.razor.drive.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.razor.drive.R

/** Quick destination shortcuts kept in the bottom sheet. */
enum class PlaceShortcut(
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int,
) {
    HOME(R.string.shortcut_home, R.drawable.ic_shortcut_home),
    WORK(R.string.shortcut_work, R.drawable.ic_shortcut_work),
}

/** Saved Home and Work places plus the most recent destinations, newest first. */
data class SavedPlaces(
    val home: PlaceResult? = null,
    val work: PlaceResult? = null,
    val recents: List<PlaceResult> = emptyList(),
    val saved: List<PlaceResult> = emptyList(),
) {
    fun shortcut(shortcut: PlaceShortcut): PlaceResult? = when (shortcut) {
        PlaceShortcut.HOME -> home
        PlaceShortcut.WORK -> work
    }

    /** True when the place with [placeId] is in the saved list. */
    fun isSaved(placeId: String): Boolean = saved.any { it.id == placeId }

    /** Returns the saved copy of the place with [placeId], or null when it is not saved. */
    fun savedPlace(placeId: String): PlaceResult? = saved.firstOrNull { it.id == placeId }
}

/** Most recent destinations kept for the bottom sheet. */
const val MAX_RECENT_DESTINATIONS = 10

/** Highest number of saved places kept on the device. */
const val MAX_SAVED_PLACES = 50

/** Puts [place] at the top of [current], drops any earlier copy of it, and trims to [maxEntries]. */
fun mergeRecent(
    current: List<PlaceResult>,
    place: PlaceResult,
    maxEntries: Int = MAX_RECENT_DESTINATIONS,
): List<PlaceResult> = (listOf(place) + current.filterNot { it.id == place.id }).take(maxEntries)

/** Adds or removes [place] from [current], keeping the newest saved place first. */
fun updateSavedPlaces(
    current: List<PlaceResult>,
    place: PlaceResult,
    saved: Boolean,
    maxEntries: Int = MAX_SAVED_PLACES,
): List<PlaceResult> = if (saved) {
    (listOf(place) + current.filterNot { it.id == place.id }).take(maxEntries)
} else {
    current.filterNot { it.id == place.id }
}
