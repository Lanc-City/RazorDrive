package com.razor.drive.ui.search

import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.RouteStep
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider

/** State of the debounced place search shown in the results panel. */
sealed interface SearchStatus {
    /** No active search and no results to keep. */
    data object Idle : SearchStatus

    data class Results(
        val places: List<PlaceResult>,
        val provider: SearchProvider,
        val usedFallback: Boolean,
    ) : SearchStatus

    data object NoResults : SearchStatus

    data class Failed(val failure: SearchFailure) : SearchStatus
}

/**
 * What the status line under the search bar shows.
 */
enum class SearchStatusLine {
    /** Resting sheet: a thin two-tone line with no text. */
    RESTING,

    /** A small spinner and "Searching…": a search runs and no results are on screen. */
    SEARCHING,

    /** The number of places found. The count stays on screen while a newer search runs. */
    RESULTS_COUNT,

    /** No places were found for the query. */
    NO_RESULTS,

    /** The search failed. */
    FAILED,
}

/**
 * Decides the status line for [state].
 *
 * Results on screen always win over the searching state, so the place count never swaps to
 * "Searching…" and back while a newer search runs. Without results on screen, a running search
 * shows "Searching…" rather than an older empty or error message for a query the user has
 * already changed.
 */
fun searchStatusLine(state: SearchUiState): SearchStatusLine {
    if (!state.isPanelVisible) return SearchStatusLine.RESTING
    val status = state.status
    return when {
        status is SearchStatus.Results -> SearchStatusLine.RESULTS_COUNT
        state.isSearching || status is SearchStatus.Idle -> SearchStatusLine.SEARCHING
        status is SearchStatus.NoResults -> SearchStatusLine.NO_RESULTS
        status is SearchStatus.Failed -> SearchStatusLine.FAILED
        else -> SearchStatusLine.RESTING
    }
}

/**
 * UI state of the search field and the results panel.
 *
 * @property isFieldFocused True while the search input owns focus, which puts the sheet in its
 * active search look with a back arrow and a clear button.
 * @property isSearching True from the moment the text changes until the matching search settles,
 * including the debounce wait and a newer request that runs while older results stay on screen.
 * It turns false as soon as the active query returns places, returns nothing, or fails.
 */
data class SearchUiState(
    val query: String = "",
    val isPanelVisible: Boolean = false,
    val status: SearchStatus = SearchStatus.Idle,
    val isFieldFocused: Boolean = false,
    val isSearching: Boolean = false,
)

/** Why a driving route request failed. */
enum class RouteFailure {
    /** The routing service could not be reached or gave an invalid answer. */
    NETWORK,

    /** OSRM found no driving route between the two points. */
    NO_ROUTE,
}

/**
 * State of the driving-only multi-route preview: loading, ready with the route options, or failed.
 * Every state carries the road [RoutePreferences] chosen on the preview sheet.
 */
sealed interface RouteUiState {
    data object None : RouteUiState

    data class Loading(
        val destination: PlaceResult,
        val preferences: RoutePreferences = RoutePreferences(),
    ) : RouteUiState

    data class Ready(
        val preview: RoutePreview,
        val preferences: RoutePreferences = RoutePreferences(),
    ) : RouteUiState

    data class Failed(
        val destination: PlaceResult,
        val failure: RouteFailure,
        val preferences: RoutePreferences = RoutePreferences(),
    ) : RouteUiState
}

/**
 * Live state of active turn-by-turn navigation. A null navigation state means the app is idle.
 *
 * @property destinationName Name of the destination place.
 * @property step Next maneuver to show in the instruction banner, or null when the route has no steps.
 * @property distanceToStepMeters Distance from the current position to [step].
 * @property remainingDistanceMeters Distance left to the destination along the route.
 * @property remainingDurationSeconds Estimated time left to the destination.
 * @property etaEpochMillis Expected arrival time, as epoch milliseconds.
 * @property isOffRoute True after the driver has left the active route. The map puck then follows
 *   the real fixes instead of the old route line, and a new route is requested from the current
 *   position and heading. The old distance, ETA, and instruction stay until the new route arrives.
 */
data class NavigationUiState(
    val destinationName: String,
    val step: RouteStep?,
    val distanceToStepMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val etaEpochMillis: Long,
    val isOffRoute: Boolean = false,
)
