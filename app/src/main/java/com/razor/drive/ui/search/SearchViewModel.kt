package com.razor.drive.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.places.PlaceSearchOutcome
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.computeRouteProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns the search field, the debounced key-free place search, the driving route preview, and
 * active turn-by-turn navigation.
 *
 * The suggestions dropdown is visible only while the search field has focus, its text is not
 * blank, and the user has not dismissed it by picking a place. A search runs after the text, the
 * search origin, or the fallback switch change and stays unchanged for [SEARCH_DEBOUNCE_MILLIS].
 * Searches only run while the dropdown is visible.
 *
 * Search is key-free. While "Use without Google" is off (the default), Google web search runs
 * first. Empty results, a timeout, or an error fall back to Photon, then to Nominatim while the
 * "Search fallback" switch is on. While "Use without Google" is on, Google is skipped and Photon
 * runs first with the same Nominatim fallback. Driving routes always come from OSRM.
 *
 * While a newer search is on its way, the results already on screen stay visible, so the dropdown
 * never flashes "Searching…" or collapses between keystrokes.
 *
 * The search origin and the route origin are the user's real device location when it is known. Only
 * when no fix is available does the current map center take its place, and [DefaultLocation] is the
 * last resort before the map has reported a center.
 *
 * Navigation starts from the route preview with [onStartNavigation] and follows the selected route.
 * It advances with [onUserLocationChanged] and ends with [onEndNavigation].
 *
 * @param nowMillis Clock used for the navigation ETA. Tests replace it for a fixed time.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val placeSearchRepository: PlaceSearchRepository,
    private val routingService: RoutingService,
    settingsRepository: SettingsRepository,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val fieldFocused = MutableStateFlow(false)
    private val dismissed = MutableStateFlow(false)
    private val mapCenter = MutableStateFlow(DefaultLocation)
    private val userLocation = MutableStateFlow<GeoPoint?>(null)
    private val searchStatus = MutableStateFlow<SearchStatus>(SearchStatus.Idle)

    /** True while the suggestions dropdown must show: focused, non-blank text, not dismissed. */
    private val panelVisible: Flow<Boolean> = combine(query, fieldFocused, dismissed) { text, focused, dismissed ->
        focused && text.isNotBlank() && !dismissed
    }

    /** Real device location when known, otherwise the current map center. */
    private val searchOrigin: Flow<GeoPoint> = combine(userLocation, mapCenter) { fix, center -> fix ?: center }

    /** Provider options from Settings. Google is skipped while "Use without Google" is on. */
    private val searchOptions: Flow<SearchOptions> = settingsRepository.settings
        .map { settings ->
            SearchOptions(
                allowFallback = settings.searchFallback,
                googleAllowed = !settings.useWithoutGoogle,
            )
        }
        .distinctUntilChanged()

    private val searchInput: Flow<SearchInput> = combine(
        query,
        panelVisible,
        searchOrigin,
        searchOptions,
    ) { text, visible, origin, options ->
        SearchInput(
            query = text.trim(),
            bias = origin,
            allowFallback = options.allowFallback,
            googleAllowed = options.googleAllowed,
            active = visible,
        )
    }
        .debounce(SEARCH_DEBOUNCE_MILLIS)
        .distinctUntilChanged()

    init {
        viewModelScope.launch {
            searchInput
                .flatMapLatest { input -> if (input.active) searchFlow(input) else flowOf(SearchStatus.Idle) }
                .collect(::onSearchStatus)
        }
    }

    val uiState: StateFlow<SearchUiState> = combine(query, panelVisible, searchStatus) { text, visible, status ->
        SearchUiState(
            query = text,
            isPanelVisible = visible,
            status = status,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = SearchUiState(),
    )

    private val _routeState = MutableStateFlow<RouteUiState>(RouteUiState.None)
    val routeState: StateFlow<RouteUiState> = _routeState.asStateFlow()

    private val _navigationState = MutableStateFlow<NavigationUiState?>(null)

    /** Live turn-by-turn navigation state, or null while navigation is not active. */
    val navigationState: StateFlow<NavigationUiState?> = _navigationState.asStateFlow()

    private var routeJob: Job? = null
    private var routeRequestCount: Long = 0L
    private var activeNavigation: ActiveNavigation? = null

    /** Updates the search text. Typing while the field has focus shows the dropdown again. */
    fun onQueryChange(value: String) {
        val text = value.take(MAX_QUERY_LENGTH)
        query.value = text
        // Clearing the field drops any earlier dismissal, so the next text shows results again.
        if (text.isBlank() || fieldFocused.value) dismissed.value = false
    }

    /** Shows the dropdown when the field gains focus with text in it, and hides it on blur. */
    fun onSearchFieldFocusChanged(focused: Boolean) {
        fieldFocused.value = focused
        if (focused) dismissed.value = false
    }

    /**
     * Updates the real device location. When set, it becomes the search bias and the route origin.
     * Pass null when no device fix is available, so the map center is used instead.
     * During navigation the location also moves the route progress forward.
     */
    fun onUserLocationChanged(location: GeoPoint?) {
        userLocation.value = location
        val active = activeNavigation ?: return
        if (location != null) {
            _navigationState.value = navigationStateFor(active, location)
        }
    }

    /** Updates the fallback point for search and routes, used only while no device location is known. */
    fun onMapCenterChanged(center: GeoPoint) {
        mapCenter.value = center
    }

    /** Hides the results panel and requests driving routes to [place] from the search origin. */
    fun onPlaceSelected(place: PlaceResult) {
        endNavigation()
        // Keep the text, but close the dropdown until the field is focused or edited again.
        dismissed.value = true
        requestRoutes(place)
    }

    /** Shows [routeId] as the selected route in the preview. Unknown ids are ignored. */
    fun onRouteSelected(routeId: String) {
        val state = _routeState.value
        if (state !is RouteUiState.Ready) return
        if (state.preview.routes.none { it.id == routeId }) return
        _routeState.value = state.copy(preview = state.preview.copy(selectedRouteId = routeId))
    }

    /** Requests the routes to the same destination again after a failure. */
    fun onRouteRetry() {
        val destination = when (val state = _routeState.value) {
            is RouteUiState.Failed -> state.destination
            is RouteUiState.Ready -> state.preview.destination
            else -> return
        }
        requestRoutes(destination)
    }

    /** Hides the route preview and cancels a route request that is still running. */
    fun onRoutePreviewDismissed() {
        routeJob?.cancel()
        routeJob = null
        _routeState.value = RouteUiState.None
    }

    /**
     * Starts turn-by-turn navigation on the selected route of the route preview.
     * Does nothing when no route preview is ready.
     */
    fun onStartNavigation() {
        val preview = (_routeState.value as? RouteUiState.Ready)?.preview ?: return
        val active = ActiveNavigation(route = preview.selectedRoute, destination = preview.destination)
        activeNavigation = active
        query.value = ""
        dismissed.value = false
        _navigationState.value = navigationStateFor(active, userLocation.value ?: preview.origin)
    }

    /** Ends active navigation and returns to the idle map. */
    fun onEndNavigation() {
        endNavigation()
        onRoutePreviewDismissed()
    }

    private fun endNavigation() {
        activeNavigation = null
        _navigationState.value = null
    }

    private fun navigationStateFor(active: ActiveNavigation, position: GeoPoint): NavigationUiState {
        val progress = computeRouteProgress(active.route, position)
        val remainingSeconds = progress.remainingDurationSeconds
        return NavigationUiState(
            destinationName = active.destination.name,
            step = active.route.steps.getOrNull(progress.stepIndex),
            distanceToStepMeters = progress.distanceToStepMeters,
            remainingDistanceMeters = progress.remainingDistanceMeters,
            remainingDurationSeconds = remainingSeconds,
            etaEpochMillis = nowMillis() + (remainingSeconds * MILLIS_PER_SECOND).toLong(),
        )
    }

    /**
     * Applies one search status from the search pipeline. While results are already on screen, a
     * newer search starting keeps them visible instead of flashing "Searching…" and collapsing the
     * list. The new results, an error, or the empty state replace them when the search settles.
     */
    private fun onSearchStatus(status: SearchStatus) {
        searchStatus.update { current ->
            if (status == SearchStatus.Loading && current is SearchStatus.Results) current else status
        }
    }

    private fun searchFlow(input: SearchInput): Flow<SearchStatus> = flow {
        emit(SearchStatus.Loading)
        val outcome = placeSearchRepository.search(
            query = input.query,
            bias = input.bias,
            allowFallback = input.allowFallback,
            googleAllowed = input.googleAllowed,
        )
        emit(
            when (outcome) {
                is PlaceSearchOutcome.Success -> if (outcome.places.isEmpty()) {
                    SearchStatus.NoResults
                } else {
                    SearchStatus.Results(
                        places = outcome.places,
                        provider = outcome.provider,
                        usedFallback = outcome.usedFallback,
                    )
                }
                is PlaceSearchOutcome.Failure -> SearchStatus.Failed(outcome.failure)
            },
        )
    }

    private fun requestRoutes(destination: PlaceResult) {
        routeJob?.cancel()
        val origin = userLocation.value ?: mapCenter.value
        _routeState.value = RouteUiState.Loading(destination)
        routeJob = viewModelScope.launch {
            val routes = try {
                routingService.drivingRoutes(origin = origin, destination = destination.coordinate)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _routeState.value = RouteUiState.Failed(destination, RouteFailure.NETWORK)
                return@launch
            }
            _routeState.value = if (routes.isEmpty()) {
                RouteUiState.Failed(destination, RouteFailure.NO_ROUTE)
            } else {
                routeRequestCount++
                RouteUiState.Ready(
                    RoutePreview(
                        origin = origin,
                        destination = destination,
                        routes = routes,
                        selectedRouteId = routes.first().id,
                        requestId = routeRequestCount,
                    ),
                )
            }
        }
    }

    private data class SearchInput(
        val query: String,
        val bias: GeoPoint,
        val allowFallback: Boolean,
        val googleAllowed: Boolean,
        val active: Boolean,
    )

    private data class SearchOptions(
        val allowFallback: Boolean,
        val googleAllowed: Boolean,
    )

    private data class ActiveNavigation(
        val route: DrivingRoute,
        val destination: PlaceResult,
    )

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val MAX_QUERY_LENGTH = 120
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MILLIS_PER_SECOND = 1000.0
    }
}
