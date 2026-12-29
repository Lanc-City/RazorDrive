package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/** Quick destination shortcuts kept in the bottom sheet. */
enum class PlaceShortcut(@param:StringRes val labelRes: Int) {
    HOME(R.string.shortcut_home),
    WORK(R.string.shortcut_work),
}

/** Saved Home and Work places plus the most recent destinations, newest first. */
data class SavedPlaces(
    val home: PlaceResult? = null,
    val work: PlaceResult? = null,
    val recents: List<PlaceResult> = emptyList(),
) {
    fun shortcut(shortcut: PlaceShortcut): PlaceResult? = when (shortcut) {
        PlaceShortcut.HOME -> home
        PlaceShortcut.WORK -> work
    }
}

/** Most recent destinations kept for the bottom sheet. */
const val MAX_RECENT_DESTINATIONS = 10

/** Puts [place] at the top of [current], drops any earlier copy of it, and trims to [maxEntries]. */
fun mergeRecent(
    current: List<PlaceResult>,
    place: PlaceResult,
    maxEntries: Int = MAX_RECENT_DESTINATIONS,
): List<PlaceResult> = (listOf(place) + current.filterNot { it.id == place.id }).take(maxEntries)
