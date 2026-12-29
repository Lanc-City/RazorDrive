package com.razor.drive.ui.search

import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.RouteStep
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider

/** State of the debounced place search shown in the results panel. */
sealed interface SearchStatus {
    /** No active search and no results to keep. */
    data object Idle : SearchStatus

    /** A request is running and no earlier results are on screen. */
    data object Loading : SearchStatus

    data class Results(
        val places: List<PlaceResult>,
        val provider: SearchProvider,
        val usedFallback: Boolean,
    ) : SearchStatus

    data object NoResults : SearchStatus

    data class Failed(val failure: SearchFailure) : SearchStatus
}

/** UI state of the search field and the results panel. */
data class SearchUiState(
    val query: String = "",
    val isPanelVisible: Boolean = false,
    val status: SearchStatus = SearchStatus.Idle,
)

/** Why a driving route request failed. */
enum class RouteFailure {
    /** The routing service could not be reached or gave an invalid answer. */
    NETWORK,

    /** OSRM found no driving route between the two points. */
    NO_ROUTE,
}

/** State of the driving-only multi-route preview. */
sealed interface RouteUiState {
    data object None : RouteUiState

    data class Loading(val destination: PlaceResult) : RouteUiState

    data class Ready(val preview: RoutePreview) : RouteUiState

    data class Failed(val destination: PlaceResult, val failure: RouteFailure) : RouteUiState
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
 */
data class NavigationUiState(
    val destinationName: String,
    val step: RouteStep?,
    val distanceToStepMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val etaEpochMillis: Long,
)
