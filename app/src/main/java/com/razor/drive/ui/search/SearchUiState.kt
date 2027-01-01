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

    /** The routing services found no driving route between the two points. */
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
 * Place details sheet state for the selected search result, shown before routes are requested.
 *
 * @property place The selected place, updated with extra details when they arrive.
 * @property isLoadingDetails True while phone, website, or opening hours are being loaded.
 */
data class PlaceDetailsUiState(
    val place: PlaceResult,
    val isLoadingDetails: Boolean = false,
)

/**
 * Live state of active turn-by-turn navigation. A null navigation state means the app is idle.
 *
 * @property destinationName Name of the destination place.
 * @property step Next maneuver to show in the instruction banner, or null when the route has no
 *   steps or while a reroute is in progress. During a reroute the previous route's step is locked
 *   out (null) and [distanceToStepMeters] is 0, so no stale maneuver is shown.
 * @property nextStep Maneuver after [step] on the route, used for the banner's compact follow-up
 *   preview when the road section between them is short. Null when [step] is the last step, has
 *   no steps, or while a reroute is in progress.
 * @property distanceToStepMeters Distance from the current position to [step].
 * @property remainingDistanceMeters Distance left to the destination along the route.
 * @property remainingDurationSeconds Estimated time left to the destination.
 * @property etaEpochMillis Expected arrival time, as epoch milliseconds.
 * @property isOffRoute True after the driver has left the active route. The map puck then follows
 *   the real fixes instead of the old route line, and a new route is requested from the current
 *   position and heading. The old remaining distance and ETA stay until the new route arrives,
 *   while [step] is null so the previous route's maneuver is suppressed. When the new route
 *   arrives, [step] and the distances come from the newest fix snapped onto that route.
 * @property traveledMeters Distance covered along the active route in meters. The map feeds this
 *   same forward-only value to the puck and uses it to trim the active route line and its traffic
 *   colors, so the puck, the banner, and the line all use the same progress.
 * @property stepIndex Index of the banner step in the active route's steps, or -1 when there are
 *   no steps. The upcoming street callouts start from this index.
 * @property currentRoadName Name of the road the driver is on along the active route, taken from
 *   the step before the banner step. Empty when unknown or while rerouting; the phone map then
 *   falls back to the reverse-geocoded road name for the current-street pill.
 */
data class NavigationUiState(
    val destinationName: String,
    val step: RouteStep?,
    val nextStep: RouteStep? = null,
    val distanceToStepMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val etaEpochMillis: Long,
    val isOffRoute: Boolean = false,
    val traveledMeters: Double = 0.0,
    val stepIndex: Int = -1,
    val currentRoadName: String = "",
)
