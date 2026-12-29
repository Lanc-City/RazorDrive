package com.razor.drive.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.places.PlaceSearchOutcome
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.data.voice.ManeuverAnnouncer
import com.razor.drive.data.voice.NavigationVoice
import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.OffRouteDetector
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.UserLocation
import com.razor.drive.model.preferredRoute
import com.razor.drive.model.computeRouteProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns the search field, the debounced key-free place search, the driving route preview, and
 * active turn-by-turn navigation.
 *
 * The suggestions dropdown is visible only while the search field has focus, its text is not
 * blank, and the user has not dismissed it by picking a place. A search runs only after the
 * trimmed search text, or the provider options, stay unchanged for [SEARCH_DEBOUNCE_MILLIS].
 * Device location fixes and map or camera updates never start or restart a search: the origin at
 * the moment a search starts is used only to bias that search. Searches only run while the
 * dropdown is visible.
 *
 * Search is key-free. While "Use without Google" is off (the default), Google web search runs
 * first. Empty results, a timeout, or an error fall back to Photon, then to Nominatim while the
 * "Search fallback" switch is on. While "Use without Google" is on, Google is skipped and Photon
 * runs first with the same Nominatim fallback. Driving routes always come from OSRM.
 *
 * Each new search cancels the request that is still running. Every request carries its query and
 * a request id, and a reply is applied only when it still matches the active query, so an old or
 * late answer never replaces the results on screen.
 *
 * While a newer search is on its way, the results already on screen and their place count stay
 * visible, so the dropdown never flashes "Searching…" or collapses between keystrokes. The
 * searching indicator stops as soon as the active query returns places, returns nothing, or
 * fails.
 *
 * The search origin and the route origin are the user's real device location when it is known. Only
 * when no fix is available does the current map center take its place, and [DefaultLocation] is the
 * last resort before the map has reported a center.
 *
 * Picking a destination from the search results or from the Home and Work shortcuts, or tapping a
 * "Go" button, always opens the route preview first: the driving routes are requested with
 * alternatives, and navigation does not start yet. The preview shows every route option with its
 * time and distance, and the "Avoid highways" preference picks the fastest route that stays off
 * highways among those options. [onStartNavigation], called by the preview's "Go now" button, then
 * starts turn-by-turn guidance on the selected route. Guidance advances with [onUserLocationChanged]
 * and ends with [onEndNavigation].
 *
 * Voice guidance is on by default during an active route: [navigationVoice] is prepared when the
 * route starts, speaks the first upcoming instruction shortly after the start, and then speaks
 * each maneuver once as the driver approaches it. Ending the route stops the voice.
 *
 * While a route is active, every location fix is checked against the route line and the nearest
 * turn point with [OffRouteDetector]. The 50 ft distance is only the fallback: a fix past the turn
 * point along the incoming road, or a fix that turns away from the route while the distance
 * grows, confirms off-route at once even under 50 ft. Then [NavigationUiState.isOffRoute] turns
 * true, so the map puck follows the real fixes instead of the old line, and the old banner, ETA,
 * and voice pause. A new route is requested at once from the latest GPS position and heading, with
 * [REROUTE_COOLDOWN_MILLIS] between automatic attempts so failures do not loop. When the new route
 * arrives it replaces the active route line, remaining distance,
 * ETA, and turn-by-turn instructions, and guidance starts again smoothly with its first maneuver.
 *
 * @param navigationVoice Speaks turn-by-turn instructions. Defaults to a silent voice.
 * @param nowMillis Clock used for the navigation ETA. Tests replace it for a fixed time.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val placeSearchRepository: PlaceSearchRepository,
    private val routingService: RoutingService,
    settingsRepository: SettingsRepository,
    private val navigationVoice: NavigationVoice = NavigationVoice.None,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val fieldFocused = MutableStateFlow(false)
    private val dismissed = MutableStateFlow(false)
    private val mapCenter = MutableStateFlow(DefaultLocation)
    private val userLocation = MutableStateFlow<UserLocation?>(null)
    private val searchStatus = MutableStateFlow<SearchStatus>(SearchStatus.Idle)
    private val settledQuery = MutableStateFlow("")
    private val searchInFlight = MutableStateFlow(false)

    /** True while the suggestions dropdown must show: focused, non-blank text, not dismissed. */
    private val panelVisible: Flow<Boolean> = combine(query, fieldFocused, dismissed) { text, focused, dismissed ->
        focused && text.isNotBlank() && !dismissed
    }

    /** Provider options from Settings. Google is skipped while "Use without Google" is on. */
    private val searchOptions: Flow<SearchOptions> = settingsRepository.settings
        .map { settings ->
            SearchOptions(
                allowFallback = settings.searchFallback,
                googleAllowed = !settings.useWithoutGoogle,
            )
        }
        .distinctUntilChanged()

    /**
     * The only search trigger: the trimmed query text, whether the dropdown is open, and the
     * provider options. Location fixes and map or camera updates are not part of it, so they can
     * never start or restart a search.
     */
    private val searchTrigger: Flow<SearchTrigger> = combine(
        query.map { it.trim() }.distinctUntilChanged(),
        panelVisible,
        searchOptions,
    ) { text, visible, options ->
        SearchTrigger(
            query = text,
            active = visible && text.isNotEmpty(),
            allowFallback = options.allowFallback,
            googleAllowed = options.googleAllowed,
        )
    }
        .debounce(SEARCH_DEBOUNCE_MILLIS)
        .distinctUntilChanged()

    init {
        viewModelScope.launch {
            searchTrigger.collect(::onSearchTrigger)
        }
    }

    /** In-flight flag and the last query that settled, used to show a loading status while typing. */
    private val searchProgress: Flow<Pair<Boolean, String>> = combine(searchInFlight, settledQuery) { inFlight, settled ->
        inFlight to settled
    }

    val uiState: StateFlow<SearchUiState> = combine(
        query,
        panelVisible,
        searchStatus,
        fieldFocused,
        searchProgress,
    ) { text, visible, status, focused, progress ->
        val (inFlight, settled) = progress
        SearchUiState(
            query = text,
            isPanelVisible = visible,
            status = status,
            isFieldFocused = focused,
            // Covers the debounce wait (text differs from the last settled search) and a newer
            // request that runs while older results stay on screen (inFlight).
            isSearching = visible && (inFlight || text.trim() != settled),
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
    private var rerouteJob: Job? = null
    private var routeRequestCount: Long = 0L
    private var searchJob: Job? = null
    private var searchRequestCount: Long = 0L

    /** The query and options the open dropdown wants, or null while the dropdown is closed. */
    private var activeSearch: SearchKey? = null

    /** The reply on screen and the query and options it belongs to. */
    private var settledSearch: SettledSearch? = null
    private var activeNavigation: ActiveNavigation? = null
    private val maneuverAnnouncer = ManeuverAnnouncer()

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
     * Updates the real device location coordinate only. Same as [onUserLocationFix] with a fix
     * that has no speed, heading, or accuracy, so tests and callers without a full fix can use it.
     */
    fun onUserLocationChanged(location: GeoPoint?) {
        onUserLocationFix(location?.let { coordinate -> UserLocation(coordinate = coordinate) })
    }

    /**
     * Updates the real device location fix. When set, it is the bias of the next search request and
     * the route origin. Pass null when no device fix is available, so the map center is used
     * instead. A new fix never restarts a search that is already open or running.
     *
     * During navigation the fix moves the route progress forward. When the driver leaves the route,
     * the navigation state switches to off-route, the old progress pauses, and a fresh route is
     * requested from the latest position and heading.
     */
    fun onUserLocationFix(location: UserLocation?) {
        userLocation.value = location
        val active = activeNavigation ?: return
        if (location != null) {
            onNavigationFix(active, location)
        }
    }

    /** Applies one fix to the active route: progress on route, or detection and rerouting off it. */
    private fun onNavigationFix(active: ActiveNavigation, fix: UserLocation) {
        if (active.tracker.isOffRoute) {
            ensureReroute(active)
            return
        }
        val progress = computeRouteProgress(active.route, fix.coordinate)
        val offRoute = active.tracker.onFix(
            distanceFromRouteMeters = progress.distanceFromRouteMeters,
            headingDegrees = fix.headingDegrees,
            routeHeadingDegrees = progress.routeHeadingDegrees,
            speedMph = fix.speedMph,
            accuracyMeters = fix.accuracyMeters,
            maneuverOvershootMeters = progress.maneuverOvershootMeters,
            maneuverEntryHeadingDegrees = progress.maneuverEntryHeadingDegrees,
            maneuverExitHeadingDegrees = progress.maneuverExitHeadingDegrees,
        )
        if (offRoute) {
            // Keep the old instruction and ETA until the new route arrives, and stop voice guidance
            // on the route the driver has left. The map puck follows the real fixes meanwhile.
            _navigationState.value = _navigationState.value?.copy(isOffRoute = true)
            ensureReroute(active)
            return
        }
        val state = navigationStateFor(active, fix.coordinate)
        _navigationState.value = state
        announceManeuver(state)
    }

    /**
     * Starts one automatic reroute at once when none is in flight, using the latest GPS fix. The
     * job itself is the in-progress marker: it clears when the job ends, so a failed request can
     * never leave a stale flag behind. After each attempt the job waits out the cooldown before
     * another automatic attempt may start.
     */
    private fun ensureReroute(active: ActiveNavigation) {
        if (rerouteJob?.isActive == true) return
        rerouteJob = viewModelScope.launch {
            if (activeNavigation !== active || !isActive) return@launch
            val fix = userLocation.value ?: return@launch
            val routes = try {
                routingService.drivingRoutes(
                    origin = fix.coordinate,
                    destination = active.destination.coordinate,
                    originHeadingDegrees = fix.headingDegrees,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            if (activeNavigation !== active || !isActive) return@launch
            if (routes.isNotEmpty()) {
                applyReroute(active, routes, fix)
            }
            delay(REROUTE_COOLDOWN_MILLIS)
        }
    }

    /** Replaces the active route and restarts guidance on the new route's first maneuver. */
    private fun applyReroute(active: ActiveNavigation, routes: List<DrivingRoute>, fix: UserLocation) {
        val selected = preferredRoute(routes, active.preferences) ?: routes.first()
        active.route = selected
        active.tracker = OffRouteDetector()
        publishReroutedPreview(active, routes, selected, fix.coordinate)
        // Measure from the newest fix in case the driver moved while the request was in flight.
        val state = navigationStateFor(active, (userLocation.value ?: fix).coordinate)
        _navigationState.value = state
        maneuverAnnouncer.onRouteStarted()
        navigationVoice.prepare()
        announceManeuver(state)
    }

    /**
     * Puts the new route into the route preview state so the map draws its line instead of the old
     * one. The preview request id stays the same, so the camera does not fit an overview while the
     * driver is navigating.
     */
    private fun publishReroutedPreview(
        active: ActiveNavigation,
        routes: List<DrivingRoute>,
        selected: DrivingRoute,
        origin: GeoPoint,
    ) {
        val base = (_routeState.value as? RouteUiState.Ready)?.preview
        val preview = if (base != null) {
            base.copy(
                origin = origin,
                destination = active.destination,
                routes = routes,
                selectedRouteId = selected.id,
                requestId = base.requestId,
            )
        } else {
            routeRequestCount++
            RoutePreview(
                origin = origin,
                destination = active.destination,
                routes = routes,
                selectedRouteId = selected.id,
                requestId = routeRequestCount,
            )
        }
        _routeState.value = RouteUiState.Ready(preview, active.preferences)
    }

    /**
     * Updates the fallback point for search and routes, used only while no device location is
     * known. Moving the map never restarts a search that is already open or running.
     */
    fun onMapCenterChanged(center: GeoPoint) {
        mapCenter.value = center
    }

    /**
     * Hides the results panel and opens the route preview for [place]: the driving routes are
     * requested from the search origin and shown as route options. Navigation does not start yet.
     */
    fun onPlaceSelected(place: PlaceResult) {
        selectPlace(place)
    }

    /**
     * Hides the results panel and opens the route preview for [place], the same as
     * [onPlaceSelected]. Used by the "Go" buttons on search results: the preview opens first, and
     * the driver starts guidance from its "Go now" button.
     */
    fun onGoToPlace(place: PlaceResult) {
        selectPlace(place)
    }

    private fun selectPlace(place: PlaceResult) {
        endNavigation()
        // Keep the text, but close the dropdown until the field is focused or edited again.
        dismissed.value = true
        requestRoutes(place, RoutePreferences())
    }

    /** Shows [routeId] as the selected route in the preview. Unknown ids are ignored. */
    fun onRouteSelected(routeId: String) {
        val state = _routeState.value
        if (state !is RouteUiState.Ready) return
        if (state.preview.routes.none { it.id == routeId }) return
        _routeState.value = state.copy(preview = state.preview.copy(selectedRouteId = routeId))
    }

    /**
     * Turns "Avoid highways" on or off on the ready preview. While it is on, the fastest route that
     * stays off motorway-style highways is selected; turning it off returns to the fastest route.
     * The route options stay as requested, because OSRM's public server does not compute avoided
     * routes. When every option uses a highway, the fastest route stays selected and the preview
     * sheet says so.
     */
    fun onAvoidHighwaysChanged(enabled: Boolean) {
        val state = _routeState.value as? RouteUiState.Ready ?: return
        val preferences = state.preferences.copy(avoidHighways = enabled)
        if (preferences == state.preferences) return
        val selected = preferredRoute(state.preview.routes, preferences) ?: state.preview.selectedRoute
        _routeState.value = state.copy(
            preferences = preferences,
            preview = state.preview.copy(selectedRouteId = selected.id),
        )
    }

    /** Requests the routes to the same destination again after a failure. */
    fun onRouteRetry() {
        val (destination, preferences) = when (val state = _routeState.value) {
            is RouteUiState.Failed -> state.destination to state.preferences
            is RouteUiState.Ready -> state.preview.destination to state.preferences
            else -> return
        }
        requestRoutes(destination, preferences)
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
        val ready = _routeState.value as? RouteUiState.Ready ?: return
        startNavigation(ready.preview, ready.preferences)
    }

    private fun startNavigation(preview: RoutePreview, preferences: RoutePreferences) {
        rerouteJob?.cancel()
        rerouteJob = null
        val active = ActiveNavigation(
            route = preview.selectedRoute,
            destination = preview.destination,
            preferences = preferences,
        )
        activeNavigation = active
        query.value = ""
        dismissed.value = false
        val state = navigationStateFor(active, userLocation.value?.coordinate ?: preview.origin)
        _navigationState.value = state
        // Get the voice ready, then speak the first upcoming instruction shortly after the start.
        maneuverAnnouncer.onRouteStarted()
        navigationVoice.prepare()
        announceManeuver(state)
    }

    /** Ends active navigation and returns to the idle map. */
    fun onEndNavigation() {
        endNavigation()
        onRoutePreviewDismissed()
    }

    private fun endNavigation() {
        rerouteJob?.cancel()
        rerouteJob = null
        val wasActive = activeNavigation != null
        activeNavigation = null
        _navigationState.value = null
        if (wasActive) {
            maneuverAnnouncer.onRouteEnded()
            navigationVoice.stop()
        }
    }

    /**
     * Asks the announcer whether the maneuver in [state] is due, and speaks it if so. The first
     * instruction of a route uses a short delay so it lands just after guidance begins.
     */
    private fun announceManeuver(state: NavigationUiState) {
        val announcement = maneuverAnnouncer.onProgress(state.step, state.distanceToStepMeters) ?: return
        val delay = if (announcement.firstOfRoute) ROUTE_START_ANNOUNCE_DELAY_MILLIS else 0L
        navigationVoice.speak(announcement.text, delay)
    }

    override fun onCleared() {
        super.onCleared()
        navigationVoice.stop()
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
     * Applies a debounced search trigger.
     *
     * A closed dropdown resets to idle and drops the reply on screen. A query and options that
     * already settled keep their reply and start no new search. Any other trigger cancels the
     * request that is still running and starts one request for the current query, biased around
     * the latest device location or, without a fix, the map center.
     */
    private fun onSearchTrigger(trigger: SearchTrigger) {
        searchJob?.cancel()
        searchJob = null
        val requestId = ++searchRequestCount
        if (!trigger.active) {
            activeSearch = null
            settledSearch = null
            searchInFlight.value = false
            settledQuery.value = ""
            searchStatus.value = SearchStatus.Idle
            return
        }
        val key = SearchKey(
            query = trigger.query,
            allowFallback = trigger.allowFallback,
            googleAllowed = trigger.googleAllowed,
        )
        activeSearch = key
        if (settledSearch?.key == key) {
            // The same query already has its answer on screen: keep it and do not search again.
            searchInFlight.value = false
            return
        }
        val request = SearchRequest(
            id = requestId,
            key = key,
            bias = userLocation.value?.coordinate ?: mapCenter.value,
        )
        searchInFlight.value = true
        searchJob = viewModelScope.launch {
            val status = runSearch(request)
            onSearchResult(request, status)
        }
    }

    /** Runs one search request and turns its outcome into a settled status. */
    private suspend fun runSearch(request: SearchRequest): SearchStatus {
        val outcome = try {
            placeSearchRepository.search(
                query = request.key.query,
                bias = request.bias,
                allowFallback = request.key.allowFallback,
                googleAllowed = request.key.googleAllowed,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // An unexpected error still settles the request, so the loading indicator stops.
            return SearchStatus.Failed(SearchFailure.NETWORK)
        }
        return when (outcome) {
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
        }
    }

    /**
     * Applies the reply for [request] only when it is still the active request. A reply for an
     * older query, for a request that a newer one replaced, or for a closed dropdown is ignored,
     * so a stale or late answer never replaces the results on screen.
     */
    private fun onSearchResult(request: SearchRequest, status: SearchStatus) {
        if (request.id != searchRequestCount || request.key != activeSearch) return
        settledSearch = SettledSearch(request.key, status)
        settledQuery.value = request.key.query
        searchInFlight.value = false
        searchStatus.value = status
    }

    private fun requestRoutes(destination: PlaceResult, preferences: RoutePreferences) {
        routeJob?.cancel()
        val origin = userLocation.value?.coordinate ?: mapCenter.value
        _routeState.value = RouteUiState.Loading(destination, preferences)
        routeJob = viewModelScope.launch {
            val routes = try {
                routingService.drivingRoutes(origin = origin, destination = destination.coordinate)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _routeState.value = RouteUiState.Failed(destination, RouteFailure.NETWORK, preferences)
                return@launch
            }
            if (routes.isEmpty()) {
                _routeState.value = RouteUiState.Failed(destination, RouteFailure.NO_ROUTE, preferences)
            } else {
                routeRequestCount++
                val selected = preferredRoute(routes, preferences) ?: routes.first()
                val preview = RoutePreview(
                    origin = origin,
                    destination = destination,
                    routes = routes,
                    selectedRouteId = selected.id,
                    requestId = routeRequestCount,
                )
                _routeState.value = RouteUiState.Ready(preview, preferences)
            }
        }
    }

    private data class SearchTrigger(
        val query: String,
        val active: Boolean,
        val allowFallback: Boolean,
        val googleAllowed: Boolean,
    )

    /** The query and provider options a request belongs to. Two equal keys ask the same search. */
    private data class SearchKey(
        val query: String,
        val allowFallback: Boolean,
        val googleAllowed: Boolean,
    )

    /** One search request, tagged with its own id, its key, and the origin it is biased around. */
    private data class SearchRequest(
        val id: Long,
        val key: SearchKey,
        val bias: GeoPoint,
    )

    /** The reply on screen and the request key it answers. */
    private data class SettledSearch(
        val key: SearchKey,
        val status: SearchStatus,
    )

    private data class SearchOptions(
        val allowFallback: Boolean,
        val googleAllowed: Boolean,
    )

    private class ActiveNavigation(
        var route: DrivingRoute,
        val destination: PlaceResult,
        val preferences: RoutePreferences,
    ) {
        /** Tracks whether the driver has left [route]. Replaced when a fresh route arrives. */
        var tracker: OffRouteDetector = OffRouteDetector()
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val MAX_QUERY_LENGTH = 120
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MILLIS_PER_SECOND = 1000.0

        /** Short pause between the start of a route and its first spoken instruction. */
        const val ROUTE_START_ANNOUNCE_DELAY_MILLIS = 800L
    }
}

/** Minimum time between automatic reroute attempts, including after a failed request. */
internal const val REROUTE_COOLDOWN_MILLIS = 8_000L
