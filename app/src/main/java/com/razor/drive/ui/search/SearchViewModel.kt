package com.razor.drive.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.places.PlaceDetailsRepository
import com.razor.drive.data.places.PlaceSearchOutcome
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.data.voice.ManeuverAnnouncer
import com.razor.drive.data.voice.NavigationVoice
import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.OffRouteDetector
import com.razor.drive.model.OffRouteTuning
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.RouteProgress
import com.razor.drive.model.RouteProgressTracker
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.UserLocation
import com.razor.drive.model.preferredRoute
import com.razor.drive.model.shortestAngleDelta
import com.razor.drive.ui.navigation.FinalApproachPolicy
import kotlin.math.abs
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
import kotlinx.coroutines.withTimeoutOrNull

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
 * runs first with the same Nominatim fallback. Driving routes use an anonymous Google live
 * corridor for the route line, live time, traffic, and road restrictions, with turn-by-turn steps
 * from OSRM (primary) or Valhalla (fallback) projected onto that corridor. When the corridor is
 * off or unavailable, direct OSRM routing is used, then Valhalla.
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
 * Picking a destination from the search results, recents, or the Home and Work shortcuts opens its
 * place details sheet first: the map centers a destination pin and the sheet shows address,
 * category, rating, phone, and opening hours when known. Routes are requested only after the user
 * taps "View routes" ([onViewRoutes]). The route preview then shows up to three distinct routes
 * with their time and distance, merged from the Google corridor, OSRM, and Valhalla using the same
 * avoid options (tolls, highways, ferries); those options are sent to all route providers again
 * when they change. [onStartNavigation], called by the preview's "Go now" button, then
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
 * grows, confirms off-route at once even under 50 ft. A single noisy fix just past 50 ft with the
 * heading still on the road does not confirm; two good fixes in a row past it do. Fixes with an
 * accuracy radius above [OffRouteTuning.maxAccuracyMeters] are ignored by guidance, just as they
 * are by the puck and the off-route detector. Then [NavigationUiState.isOffRoute] turns true, so
 * the map puck follows the real fixes instead of the old line, the old maneuver step is cleared
 * (locked out), the banner says that a new route is being found, and the old ETA and voice pause.
 * While off-route the old route's progress stays frozen where the driver left it, so a detour
 * cannot push the old banner or trimmed line ahead. A new route is requested at once from the
 * latest good GPS position and heading. Each request is abandoned after [REROUTE_TIMEOUT_MILLIS],
 * and [REROUTE_COOLDOWN_MILLIS] separates failed automatic attempts so a slow or failed request never
 * blocks or loops a retry. Two good fixes in a row back on the current route line resume guidance
 * at the real position and drop the pending reroute. When the new route arrives it replaces the
 * active route line, remaining distance, ETA, and turn-by-turn instructions. The reroute is
 * streamed: as soon as the live corridor route returns, its line replaces the old one and the
 * off-route state ends, even while the turn sources still run. When the turn steps arrive they are
 * added to that same route, so a slow turn source cannot leave the screen on "Rerouting…". Its
 * banner is seeded from the newest good fix snapped onto the new route, so no step from the
 * previous route is left on screen. Progress along the route never slips backwards on GPS noise.
 *
 * @param placeDetailsRepository Loads extra details for the selected place when a provider has them.
 * @param navigationVoice Speaks turn-by-turn instructions. Defaults to a silent voice.
 * @param nowMillis Clock used for the navigation ETA. Tests replace it for a fixed time.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val placeSearchRepository: PlaceSearchRepository,
    private val routingService: RoutingService,
    settingsRepository: SettingsRepository,
    private val placeDetailsRepository: PlaceDetailsRepository = PlaceDetailsRepository.None,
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

    private val _placeDetails = MutableStateFlow<PlaceDetailsUiState?>(null)

    /** Selected place and loaded details for the first step of the destination flow. */
    val placeDetails: StateFlow<PlaceDetailsUiState?> = _placeDetails.asStateFlow()

    private val _routeState = MutableStateFlow<RouteUiState>(RouteUiState.None)
    val routeState: StateFlow<RouteUiState> = _routeState.asStateFlow()

    private val _navigationState = MutableStateFlow<NavigationUiState?>(null)

    /** Live turn-by-turn navigation state, or null while navigation is not active. */
    val navigationState: StateFlow<NavigationUiState?> = _navigationState.asStateFlow()

    private var routeJob: Job? = null
    private var detailsJob: Job? = null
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
    private val offRouteTuning = OffRouteTuning()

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

    /**
     * Applies one fix to the active route: progress on route, or detection and rerouting off it.
     * Coarse fixes are ignored, so they cannot move progress, confirm off-route, or seed a reroute.
     */
    private fun onNavigationFix(active: ActiveNavigation, fix: UserLocation) {
        if (!isUsableFix(fix)) return
        if (active.tracker.isOffRoute) {
            onOffRouteFix(active, fix)
            return
        }
        // Match the fix without moving progress first, so a fix that confirms off-route cannot
        // push the old route's progress forward before the driver's detour is even known.
        val match = active.progressTracker.update(fix.coordinate, fix.speedMph, advanceTraveled = false)
        // Near the destination, minor GPS offset or heading jitter must not trigger a premature
        // reroute. Guidance stays on the route and arrival proceeds normally.
        if (!FinalApproachPolicy.allowsOffRouteConfirmation(match.projectedRemainingDistanceMeters)) {
            active.tracker.reset()
            active.rejoinFixes = 0
            val progress = active.progressTracker.update(fix.coordinate, fix.speedMph)
            val state = navigationStateFor(active, progress)
            _navigationState.value = state
            announceManeuver(state)
            return
        }
        val offRoute = active.tracker.onFix(
            distanceFromRouteMeters = match.distanceFromRouteMeters,
            headingDegrees = fix.headingDegrees,
            routeHeadingDegrees = match.routeHeadingDegrees,
            speedMph = fix.speedMph,
            accuracyMeters = fix.accuracyMeters,
            maneuverOvershootMeters = match.maneuverOvershootMeters,
            maneuverEntryHeadingDegrees = match.maneuverEntryHeadingDegrees,
            maneuverExitHeadingDegrees = match.maneuverExitHeadingDegrees,
        )
        if (offRoute) {
            // Keep the old remaining distance, ETA, and frozen progress until the new route
            // arrives, and stop voice guidance on the route the driver has left. The old maneuver
            // step is locked out so the banner cannot show a stale instruction while the reroute
            // is in progress, and the map puck follows the real fixes meanwhile.
            active.rejoinFixes = 0
            _navigationState.value = reroutingState(_navigationState.value)
            // A streamed route was already shown by the running reroute and the driver has left
            // it before its turn steps arrived: stop waiting for those steps and start a fresh
            // reroute from this fix instead.
            if (active.rerouteRouteShown) {
                rerouteJob?.cancel()
                rerouteJob = null
            }
            ensureReroute(active)
            return
        }
        active.rejoinFixes = 0
        val progress = active.progressTracker.update(fix.coordinate, fix.speedMph)
        val state = navigationStateFor(active, progress)
        _navigationState.value = state
        announceManeuver(state)
    }

    /**
     * Handles a fix while the driver is off the route. One good fix back on the route line does not
     * clear the off-route state by itself, so a noisy fix cannot cancel a reroute. After
     * [REJOIN_CONFIRM_FIXES] good fixes in a row back on the route with the right heading,
     * guidance resumes on the current route and the pending reroute is dropped. Otherwise a
     * reroute is ensured.
     */
    private fun onOffRouteFix(active: ActiveNavigation, fix: UserLocation) {
        if (!isUsableFix(fix)) return
        // Progress stays frozen where the driver left the route while off-route, so a detour
        // cannot push the old route's banner or trimmed line ahead of the driver. Only the fix
        // that confirms the rejoin advances progress, to the driver's real position on the line.
        val progress = active.progressTracker.update(fix.coordinate, fix.speedMph, advanceTraveled = false)
        if (canRejoinRoute(fix, progress)) {
            active.rejoinFixes++
            if (active.rejoinFixes >= REJOIN_CONFIRM_FIXES) {
                rerouteJob?.cancel()
                rerouteJob = null
                active.tracker.reset()
                active.rejoinFixes = 0
                val rejoined = active.progressTracker.update(fix.coordinate, fix.speedMph)
                _navigationState.value = navigationStateFor(active, rejoined)
                return
            }
        } else {
            active.rejoinFixes = 0
        }
        ensureReroute(active)
    }

    /** True when [fix] is accurate enough to advance guidance, off-route checks, and reroutes. */
    private fun isUsableFix(fix: UserLocation): Boolean =
        fix.accuracyMeters <= offRouteTuning.maxAccuracyMeters

    /** True when [fix] sits on the current route line within the fix's own accuracy radius. */
    private fun canRejoinRoute(fix: UserLocation, progress: RouteProgress): Boolean {
        if (fix.accuracyMeters > offRouteTuning.maxAccuracyMeters) return false
        if (progress.distanceFromRouteMeters > offRouteTuning.offRouteDistanceMetersFor(fix.accuracyMeters)) return false
        if (progress.maneuverOvershootMeters > offRouteTuning.maneuverPassMarginMeters) return false
        val heading = fix.headingDegrees?.toDouble() ?: return true
        if (fix.speedMph < offRouteTuning.minHeadingSpeedMph) return true
        val routeHeading = progress.routeHeadingDegrees ?: return true
        return abs(shortestAngleDelta(heading, routeHeading)) < offRouteTuning.headingDivergenceDegrees
    }

    /**
     * Starts one automatic reroute at once when none is in flight, using the latest good GPS fix.
     * The job itself is the in-progress marker: it clears when the job ends, so a failed or timed
     * out request can never leave a stale flag behind. Route updates are streamed: the first
     * fitting route (often the corridor line without steps) goes on the map at once and ends the
     * off-route state, and a later update adds the turn steps to the same route.
     *
     * Each route is checked against the newest good fix at the moment it arrives. A route from an
     * older fix that no longer fits the driver is held back, not shown: the job keeps listening in
     * the same request, so a fitting option in a later update can still be used, and when the
     * request ends without a shown route the next attempt follows after [REROUTE_RETRY_MILLIS]
     * instead of the failure cooldown. That lets the next fix start a fresh request from where the
     * driver really is, instead of the screen flashing an unusable route every 8 seconds. A
     * request that runs longer than [REROUTE_TIMEOUT_MILLIS] is abandoned, and errors, timeouts,
     * and empty replies still wait out [REROUTE_COOLDOWN_MILLIS].
     */
    private fun ensureReroute(active: ActiveNavigation) {
        if (rerouteJob?.isActive == true) return
        rerouteJob = viewModelScope.launch {
            if (activeNavigation !== active || !isActive) return@launch
            val fix = userLocation.value?.takeIf(::isUsableFix) ?: return@launch
            var routeShown = false
            var hadRoutes = false
            try {
                withTimeoutOrNull(REROUTE_TIMEOUT_MILLIS) {
                    routingService.drivingRouteUpdates(
                        origin = fix.coordinate,
                        destination = active.destination.coordinate,
                        originHeadingDegrees = fix.headingDegrees,
                        preferences = active.preferences,
                    ).collect { routes ->
                        if (routes.isEmpty()) return@collect
                        if (activeNavigation !== active || !isActive) return@collect
                        hadRoutes = true
                        if (!routeShown) {
                            val latest = userLocation.value?.takeIf(::isUsableFix) ?: fix
                            val fitting = routes.filter { rerouteFits(it, latest) }
                            if (fitting.isEmpty()) return@collect
                            applyReroute(active, fitting, fix)
                            routeShown = true
                            active.rerouteRouteShown = true
                        } else {
                            applyRerouteSteps(active, routes)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep the off-route state as it is; the next attempt follows after the cooldown.
            } finally {
                active.rerouteRouteShown = false
            }
            if (activeNavigation !== active || !isActive) return@launch
            delay(if (routeShown || hadRoutes) REROUTE_RETRY_MILLIS else REROUTE_COOLDOWN_MILLIS)
        }
    }

    /**
     * True when [candidate] still fits the driver at [fix], so showing it cannot leave the banner
     * and the line on a route the car has left. The fix must sit on the new route line within its
     * own accuracy radius, and the driver must not have already gone straight past the route's
     * next turn: that is the shape of a route computed from an older fix (for example one that
     * says "Turn right Now" for a corner behind the car). A route whose line points back the other
     * way while the car moves on is also held back, since the next fix would put the car off it at
     * once. The distance limit matches the off-route rule, so a loose fix that kept the app on the
     * old route cannot keep rejecting every new route either. While the car moves slower than
     * [OffRouteTuning.minHeadingSpeedMph] there is no heading to judge and the off-route rule is
     * off, so the reply is shown as long as its line is within [REROUTE_SLOW_FIT_METERS] of the
     * fix (or its accuracy radius, when larger): a parked car with a biased fix is never left on
     * "Rerouting…" with the route line hidden.
     */
    private fun rerouteFits(candidate: DrivingRoute, fix: UserLocation): Boolean {
        val progress = RouteProgressTracker(candidate).update(
            fix.coordinate,
            fix.speedMph,
            advanceTraveled = false,
        )
        val distanceLimit = if (fix.speedMph < offRouteTuning.minHeadingSpeedMph) {
            maxOf(offRouteTuning.offRouteDistanceMetersFor(fix.accuracyMeters), REROUTE_SLOW_FIT_METERS)
        } else {
            offRouteTuning.offRouteDistanceMetersFor(fix.accuracyMeters)
        }
        if (progress.distanceFromRouteMeters > distanceLimit) return false
        val offRouteNow = OffRouteDetector(offRouteTuning).onFix(
            distanceFromRouteMeters = progress.distanceFromRouteMeters,
            headingDegrees = fix.headingDegrees,
            routeHeadingDegrees = progress.routeHeadingDegrees,
            speedMph = fix.speedMph,
            accuracyMeters = fix.accuracyMeters,
            maneuverOvershootMeters = progress.maneuverOvershootMeters,
            maneuverEntryHeadingDegrees = progress.maneuverEntryHeadingDegrees,
            maneuverExitHeadingDegrees = progress.maneuverExitHeadingDegrees,
        )
        if (offRouteNow) return false
        return !routePointsBackAtDriver(progress, fix)
    }

    /**
     * True when [progress] on a candidate route heads nearly opposite to the moving driver. The
     * check is skipped near a turn of the candidate, where its heading changes from the incoming
     * to the outgoing road.
     */
    private fun routePointsBackAtDriver(progress: RouteProgress, fix: UserLocation): Boolean {
        if (fix.speedMph < offRouteTuning.minHeadingSpeedMph) return false
        if (progress.maneuverEntryHeadingDegrees != null && progress.maneuverExitHeadingDegrees != null) return false
        val heading = fix.headingDegrees?.toDouble() ?: return false
        val routeHeading = progress.routeHeadingDegrees ?: return false
        return abs(shortestAngleDelta(heading, routeHeading)) >= REROUTE_REVERSE_HEADING_DEGREES
    }

    /**
     * Replaces the active route and restarts guidance on the new route's first maneuver.
     *
     * The new route's progress tracker is seeded from the newest fix snapped onto the new route
     * line, in case the driver moved while the request was in flight. The route preview gets the
     * new geometry first, while the off-route state still hides the old line, and the navigation
     * state is then built from that same seeded progress. Both state writes run in the same
     * main-thread turn, so the geometry, the trim distance, the remaining distance and ETA, and
     * the next maneuver step switch over together. No step from the previous route is left on
     * screen, and the new route's line, progress, and banner all agree on the latest fix.
     */
    private fun applyReroute(active: ActiveNavigation, routes: List<DrivingRoute>, fix: UserLocation) {
        // A coarse fix can arrive while the request is in flight; seed from the newest good one.
        val latest = userLocation.value?.takeIf(::isUsableFix) ?: fix
        val offer = routeOffer(routes, active.preferences)
        val selected = offer.selected
        active.route = selected
        active.tracker = OffRouteDetector()
        active.progressTracker = RouteProgressTracker(selected)
        active.rejoinFixes = 0
        val seed = active.progressTracker.update(latest.coordinate, latest.speedMph)
        val state = navigationStateFor(active, seed)
        publishReroutedPreview(active, offer.routes, selected, latest.coordinate)
        _navigationState.value = state
        maneuverAnnouncer.onRouteStarted()
        navigationVoice.prepare()
        announceManeuver(state)
    }

    /**
     * Adds the turn steps that arrive after the corridor route was already shown on the map. The
     * route option already selected is kept by id, so the line never swaps to another option in
     * the middle of a reroute. Progress is re-seeded from the newest good fix on the enriched
     * route and never slips behind the progress already shown; the first new maneuver is then
     * announced like a fresh guidance start. If the driver has already left the shown route, the
     * update is dropped so it cannot clear the newer off-route state.
     */
    private fun applyRerouteSteps(active: ActiveNavigation, routes: List<DrivingRoute>) {
        if (activeNavigation !== active) return
        if (active.tracker.isOffRoute) return
        val current = active.route
        val enriched = routes.firstOrNull { it.id == current.id } ?: return
        if (enriched == current) return
        val previousTraveled = _navigationState.value?.traveledMeters ?: 0.0
        active.route = enriched
        active.progressTracker = RouteProgressTracker(enriched, initialTraveledMeters = previousTraveled)
        active.rejoinFixes = 0
        val latest = userLocation.value?.takeIf(::isUsableFix)
        val progress = if (latest != null) {
            active.progressTracker.update(latest.coordinate, latest.speedMph)
        } else {
            // No fresh fix to snap right now: keep the shown progress and use the new steps.
            active.progressTracker.update(enriched.geometry.first(), speedMph = 0f, advanceTraveled = false)
        }
        val state = navigationStateFor(active, progress)
        val base = (_routeState.value as? RouteUiState.Ready)?.preview
        val offer = offerWithSelected(routes, enriched)
        publishReroutedPreview(active, offer.routes, enriched, base?.origin ?: enriched.geometry.first())
        _navigationState.value = state
        announceManeuver(state)
    }

    /**
     * Locks the banner while a reroute is in progress. The step from the route the driver left is
     * cleared, so no stale instruction, distance, or icon is shown or spoken. The remaining
     * distance and ETA stay as they were until the new route arrives.
     */
    private fun reroutingState(current: NavigationUiState?): NavigationUiState? = current?.copy(
        step = null,
        nextStep = null,
        distanceToStepMeters = 0.0,
        isOffRoute = true,
        currentRoadName = "",
    )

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
     * Step 1 of the destination flow: hides the results panel, centers the place on the map, and
     * opens the place details sheet. No route is requested until [onViewRoutes] is called.
     */
    fun onPlaceSelected(place: PlaceResult) {
        endNavigation()
        routeJob?.cancel()
        routeJob = null
        if (_routeState.value !is RouteUiState.None) _routeState.value = RouteUiState.None
        // Keep the text, but close the dropdown until the field is focused or edited again.
        dismissed.value = true
        showPlaceDetails(place)
    }

    /**
     * Quick path kept for callers that already know the destination: opens place details and then
     * immediately requests routes for it.
     */
    fun onGoToPlace(place: PlaceResult) {
        onPlaceSelected(place)
        onViewRoutes()
    }

    /**
     * Step 2 of the destination flow: requests driving routes for the selected place only after
     * the user taps "View routes" on the place details sheet.
     */
    fun onViewRoutes() {
        val place = _placeDetails.value?.place ?: return
        dismissed.value = true
        requestRoutes(place, RoutePreferences())
    }

    /** Closes the place details sheet, clears its pin, and cancels any details request. */
    fun onPlaceDetailsDismissed() {
        detailsJob?.cancel()
        detailsJob = null
        _placeDetails.value = null
        routeJob?.cancel()
        routeJob = null
        if (_routeState.value !is RouteUiState.None) _routeState.value = RouteUiState.None
    }

    private fun showPlaceDetails(place: PlaceResult) {
        detailsJob?.cancel()
        val loading = placeDetailsRepository.needsDetails(place)
        _placeDetails.value = PlaceDetailsUiState(place, isLoadingDetails = loading)
        if (!loading) return
        detailsJob = viewModelScope.launch {
            val enriched = try {
                placeDetailsRepository.enrich(place)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                place
            }
            if (_placeDetails.value?.place?.id != place.id) return@launch
            _placeDetails.value = PlaceDetailsUiState(enriched, isLoadingDetails = false)
        }
    }

    /** Shows [routeId] as the selected route in the preview. Unknown ids are ignored. */
    fun onRouteSelected(routeId: String) {
        val state = _routeState.value
        if (state !is RouteUiState.Ready) return
        if (state.preview.routes.none { it.id == routeId }) return
        _routeState.value = state.copy(preview = state.preview.copy(selectedRouteId = routeId))
    }

    /**
     * Turns "Avoid highways" on or off on the ready preview. The route request runs again with the
     * new preference, so Google and Valhalla can compute avoided routes. The public OSRM server
     * rejects the motorway exclusion, so an OSRM-only fallback picks the fastest returned route
     * that stays off highways when one exists.
     */
    fun onAvoidHighwaysChanged(enabled: Boolean) {
        val state = _routeState.value as? RouteUiState.Ready ?: return
        if (state.preferences.avoidHighways == enabled) return
        requestRoutes(state.preview.destination, state.preferences.copy(avoidHighways = enabled))
    }

    /**
     * Applies changed Avoid options (tolls, highways, ferries) and requests routes again so the
     * providers can honor them. Ignored until the preview is ready.
     */
    fun onRoutePreferencesChanged(preferences: RoutePreferences) {
        val state = _routeState.value as? RouteUiState.Ready ?: return
        if (preferences == state.preferences) return
        requestRoutes(state.preview.destination, preferences)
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

    /**
     * Hides the route preview and cancels a route request that is still running. The selected
     * place stays open, so Back returns to the place details sheet and its pin.
     */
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
        detailsJob?.cancel()
        detailsJob = null
        _placeDetails.value = null
        query.value = ""
        dismissed.value = false
        val start = userLocation.value
        val state = navigationStateFor(
            active = active,
            position = start?.coordinate ?: preview.origin,
            speedMph = start?.speedMph ?: 0f,
        )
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

    private fun navigationStateFor(
        active: ActiveNavigation,
        position: GeoPoint,
        speedMph: Float = 0f,
    ): NavigationUiState = navigationStateFor(active, active.progressTracker.update(position, speedMph))

    private fun navigationStateFor(active: ActiveNavigation, progress: RouteProgress): NavigationUiState {
        val remainingSeconds = progress.remainingDurationSeconds
        val destination = active.destination.coordinate
        val rawStep = active.route.steps.getOrNull(progress.stepIndex)
        val rawNextStep = active.route.steps.getOrNull(progress.stepIndex + 1)
        return NavigationUiState(
            destinationName = active.destination.name,
            step = rawStep?.let { FinalApproachPolicy.adjustedArrivalStep(active.route, destination, it) },
            nextStep = rawNextStep?.let { FinalApproachPolicy.adjustedArrivalStep(active.route, destination, it) },
            distanceToStepMeters = progress.distanceToStepMeters,
            remainingDistanceMeters = progress.remainingDistanceMeters,
            remainingDurationSeconds = remainingSeconds,
            etaEpochMillis = nowMillis() + (remainingSeconds * MILLIS_PER_SECOND).toLong(),
            traveledMeters = progress.traveledMeters,
            stepIndex = progress.stepIndex,
            currentRoadName = routeRoadName(active.route, progress.stepIndex),
        )
    }

    /**
     * Road the driver is on along [route] just before the banner step at [stepIndex]. Each step's
     * roadName names the road followed after its maneuver, so the previous step names the road
     * currently being driven. Arrival steps and missing steps yield an empty name.
     */
    private fun routeRoadName(route: DrivingRoute, stepIndex: Int): String {
        if (route.steps.isEmpty()) return ""
        val index = (stepIndex - 1).coerceIn(0, route.steps.lastIndex)
        val step = route.steps[index]
        if (step.icon == ManeuverIcon.ARRIVE) return ""
        return step.roadName.trim()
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
                routingService.drivingRoutes(
                    origin = origin,
                    destination = destination.coordinate,
                    preferences = preferences,
                )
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
                val offer = routeOffer(routes, preferences)
                val preview = RoutePreview(
                    origin = origin,
                    destination = destination,
                    routes = offer.routes,
                    selectedRouteId = offer.selected.id,
                    requestId = routeRequestCount,
                )
                _routeState.value = RouteUiState.Ready(preview, preferences)
            }
        }
    }

    /**
     * Picks the selected route for [preferences] from every returned route, then keeps at most
     * [MAX_ROUTE_OPTIONS] fastest routes on the map and preview. When an Avoid option selected a
     * route outside the fastest few, that route takes the last option slot so the avoid choice
     * stays visible, selectable, and usable for reroutes.
     */
    private fun routeOffer(routes: List<DrivingRoute>, preferences: RoutePreferences): RouteOffer {
        val selected = preferredRoute(routes, preferences) ?: routes.first()
        return offerWithSelected(routes, selected)
    }

    /** Keeps at most [MAX_ROUTE_OPTIONS] fastest routes, with [selected] always one of them. */
    private fun offerWithSelected(routes: List<DrivingRoute>, selected: DrivingRoute): RouteOffer {
        val fastest = routes.take(MAX_ROUTE_OPTIONS)
        val offered = if (fastest.any { it.id == selected.id }) {
            fastest
        } else {
            fastest.take(MAX_ROUTE_OPTIONS - 1) + selected
        }
        return RouteOffer(routes = offered, selected = selected)
    }

    private data class RouteOffer(
        val routes: List<DrivingRoute>,
        val selected: DrivingRoute,
    )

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

        /** Forward-only progress along [route]. Replaced when a fresh route arrives. */
        var progressTracker: RouteProgressTracker = RouteProgressTracker(route)

        /** Consecutive good fixes back on [route] while off-route. */
        var rejoinFixes: Int = 0

        /** True while a reroute job has shown its route and still waits for its turn steps. */
        var rerouteRouteShown: Boolean = false
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val MAX_QUERY_LENGTH = 120
        const val MAX_ROUTE_OPTIONS = 3
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MILLIS_PER_SECOND = 1000.0

        /** Short pause between the start of a route and its first spoken instruction. */
        const val ROUTE_START_ANNOUNCE_DELAY_MILLIS = 800L

        /** Good fixes back on the route line needed to resume guidance while off-route. */
        const val REJOIN_CONFIRM_FIXES = 2
    }
}

/** Minimum time between automatic reroute attempts after a failed, timed out, or empty reply. */
internal const val REROUTE_COOLDOWN_MILLIS = 8_000L

/** Short pause before the next automatic attempt after a request that returned routes. */
internal const val REROUTE_RETRY_MILLIS = 1_000L

/** Heading difference at which a moving driver counts as going against a candidate route. */
private const val REROUTE_REVERSE_HEADING_DEGREES = 120.0

/**
 * Largest distance from the reply's line, in meters, that still lets a reply be shown while the
 * driver moves slower than the heading speed. Covers a biased fix of a parked car; a reply line
 * farther away than this is more likely from an older moving fix the car has left.
 */
private const val REROUTE_SLOW_FIT_METERS = 50.0

/** Longest a single automatic reroute request may run before it is abandoned and retried. */
internal const val REROUTE_TIMEOUT_MILLIS = 20_000L
