package com.razor.drive.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.places.SavedPlacesRepository
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.SavedPlaces
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Exposes the Home and Work shortcuts and recent destinations, and saves changes. */
class SavedPlacesViewModel(
    private val savedPlacesRepository: SavedPlacesRepository,
) : ViewModel() {

    /** Saved shortcuts and recent destinations, newest first. */
    val savedPlaces: StateFlow<SavedPlaces> = savedPlacesRepository.savedPlaces
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = SavedPlaces(),
        )

    /** Records [place] as the newest recent destination. */
    fun onPlaceChosen(place: PlaceResult) {
        viewModelScope.launch { savedPlacesRepository.addRecent(place) }
    }

    /** Saves [place] as [shortcut], or clears the shortcut when [place] is null. */
    fun onShortcutChanged(shortcut: PlaceShortcut, place: PlaceResult?) {
        viewModelScope.launch { savedPlacesRepository.setShortcut(shortcut, place) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
