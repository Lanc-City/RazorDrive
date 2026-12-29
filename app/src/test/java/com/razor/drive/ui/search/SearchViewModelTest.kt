package com.razor.drive.ui.search

import androidx.lifecycle.viewModelScope
import com.razor.drive.FakeNavigationVoice
import com.razor.drive.FakePlaceSearchService
import com.razor.drive.FakeRoutingService
import com.razor.drive.FakeSettingsRepository
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.model.AppSettings
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RouteStep
import com.razor.drive.model.UserLocation
import com.razor.drive.model.destinationPoint
import com.razor.drive.model.hasRouteAvoidingHighways
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import com.razor.drive.testPlace
import com.razor.drive.testRoute
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val settings = FakeSettingsRepository(AppSettings(searchFallback = true))
    private val google = FakePlaceSearchService(SearchProvider.GOOGLE)
    private val photon = FakePlaceSearchService(SearchProvider.PHOTON)
    private val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM)
    private val routing = FakeRoutingService()
    private val voice = FakeNavigationVoice()
    private val now = 1_700_000_000_000L
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = SearchViewModel(
            placeSearchRepository = PlaceSearchRepository(google, photon, nominatim),
            routingService = routing,
            settingsRepository = settings,
            navigationVoice = voice,
            nowMillis = { now },
        )
    }

    @After
    fun tearDown() {
        // Cancel stateIn and request jobs so nothing resumes on Main after resetMain.
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    /** Keeps the [SearchViewModel.uiState] flow active, as the map screen does. */
    private fun TestScope.collectUiState() {
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
    }

    /** Focuses the search field and types [text], as a user does before the dropdown can show. */
    private fun TestScope.focusAndType(text: String) {
        viewModel.onSearchFieldFocusChanged(true)
        viewModel.onQueryChange(text)
        runCurrent()
    }

    /** Loads a ready preview with two routes. */
    private fun TestScope.loadReadyPreview() {
        routing.routes = twoRoutes()
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
    }

    private fun twoRoutes() = listOf(
        testRoute("route-0", distanceMeters = 2934.8, durationSeconds = 389.6),
        testRoute("route-1", distanceMeters = 3359.4, durationSeconds = 434.9),
    )

    private val routeStart = GeoPoint(37.7749, -122.4194)

    private fun northOf(origin: GeoPoint, meters: Double): GeoPoint =
        GeoPoint(origin.latitude + meters / 111_194.93, origin.longitude)

    /** A route that starts at [routeStart], runs north, and turns after 40% of the distance. */
    private fun routeWithSteps(
        id: String,
        distanceMeters: Double = 1200.0,
        durationSeconds: Double = 120.0,
    ): DrivingRoute {
        val turn = northOf(routeStart, distanceMeters * 0.4)
        val end = northOf(routeStart, distanceMeters)
        return DrivingRoute(
            id = id,
            distanceMeters = distanceMeters,
            durationSeconds = durationSeconds,
            geometry = listOf(routeStart, turn, end),
            steps = listOf(
                RouteStep(
                    id = "step-0",
                    instruction = "Head out on Market Street",
                    icon = ManeuverIcon.STRAIGHT,
                    location = routeStart,
                    distanceMeters = distanceMeters * 0.4,
                    durationSeconds = durationSeconds * 0.4,
                    roadName = "Market Street",
                ),
                RouteStep(
                    id = "step-1",
                    instruction = "Turn right onto 2nd Street",
                    icon = ManeuverIcon.RIGHT,
                    location = turn,
                    distanceMeters = distanceMeters * 0.6,
                    durationSeconds = durationSeconds * 0.6,
                    roadName = "2nd Street",
                ),
                RouteStep(
                    id = "step-2",
                    instruction = "Arrive at destination",
                    icon = ManeuverIcon.ARRIVE,
                    location = end,
                    distanceMeters = 0.0,
                    durationSeconds = 0.0,
                    roadName = "",
                ),
            ),
        )
    }

    @Test
    fun typing_debouncesAndSearchesWithMapCenterBias() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        val center = GeoPoint(40.0, -74.0)
        viewModel.onMapCenterChanged(center)
        collectUiState()

        viewModel.onSearchFieldFocusChanged(true)
        viewModel.onQueryChange("bl")
        advanceTimeBy(150)
        viewModel.onQueryChange("blue")
        advanceTimeBy(150)
        runCurrent()
        assertTrue("search must wait for the 300 ms debounce", google.calls.isEmpty())
        assertTrue(photon.calls.isEmpty())

        advanceTimeBy(200)
        runCurrent()

        // Google runs first with the key-free request; its empty reply falls back to Photon.
        assertEquals(listOf("blue" to center), google.calls)
        assertEquals(listOf("blue" to center), photon.calls)
        assertTrue("Photon found places, so Nominatim must not be called", nominatim.calls.isEmpty())
        val state = viewModel.uiState.value
        assertTrue(state.isPanelVisible)
        val results = state.status as SearchStatus.Results
        assertEquals(listOf(testPlace()), results.places)
        assertEquals(SearchProvider.PHOTON, results.provider)
        assertTrue(results.usedFallback)
    }

    @Test
    fun blankQuery_doesNotSearchOrOpenPanel() = runTest(dispatcher) {
        collectUiState()

        focusAndType("   ")
        advanceTimeBy(400)
        runCurrent()

        assertTrue(google.calls.isEmpty())
        assertTrue(photon.calls.isEmpty())
        assertFalse(viewModel.uiState.value.isPanelVisible)
        assertEquals(SearchStatus.Idle, viewModel.uiState.value.status)
    }

    @Test
    fun unfocusedField_neverShowsDropdownOrSearches() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()

        // Text changes while the field has no focus must not open the dropdown or start a search.
        viewModel.onQueryChange("blue")
        runCurrent()
        assertFalse("text without focus must not show the dropdown", viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertTrue("no search runs while the field is not focused", google.calls.isEmpty())
        assertTrue(photon.calls.isEmpty())
        assertEquals(SearchStatus.Idle, viewModel.uiState.value.status)

        // Focus opens the dropdown with the existing text and runs the search.
        viewModel.onSearchFieldFocusChanged(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)
    }

    @Test
    fun clearingText_hidesDropdownAtOnceAndStopsSearching() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        assertEquals(1, photon.calls.size)

        viewModel.onQueryChange("")
        runCurrent()
        assertFalse("clearing hides the dropdown at once", viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertEquals(SearchStatus.Idle, viewModel.uiState.value.status)
        assertEquals(1, photon.calls.size)

        // Typing again reopens the dropdown and searches the new text.
        photon.results = listOf(testPlace("p2", "Blue Stone"))
        viewModel.onQueryChange("b")
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, photon.calls.size)
        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p2", "Blue Stone")), results.places)
    }

    @Test
    fun typingAgain_keepsResultsVisibleDuringDebounceAndNextSearch() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)
        val firstResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p1", "Blue Bottle")), firstResults.places)

        // The next keystroke waits for the debounce while the old results stay on screen.
        photon.results = listOf(testPlace("p2", "Blue Stone"))
        viewModel.onQueryChange("blue b")
        advanceTimeBy(150)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        assertEquals("old results stay during the debounce", firstResults, viewModel.uiState.value.status)

        // The new request is now in flight, and the dropdown still shows the old results.
        val gate = CompletableDeferred<Unit>()
        photon.beforeReturn = { gate.await() }
        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, photon.calls.size)
        assertTrue(viewModel.uiState.value.isPanelVisible)
        assertTrue(
            "the dropdown must not flash Searching while results exist",
            viewModel.uiState.value.status is SearchStatus.Results,
        )
        assertEquals("old results stay while the next search runs", firstResults, viewModel.uiState.value.status)

        // New results replace the old ones when the request settles.
        gate.complete(Unit)
        runCurrent()
        val secondResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p2", "Blue Stone")), secondResults.places)
        assertEquals(2, photon.calls.size)
    }

    @Test
    fun selectingPlace_dismissesDropdownUntilTypingOrRefocus() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        routing.routes = twoRoutes()
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()

        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        assertFalse("picking a place closes the dropdown", viewModel.uiState.value.isPanelVisible)

        // Typing again while the field still reports focus reopens the dropdown.
        viewModel.onQueryChange("blue bottle")
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)

        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        assertFalse(viewModel.uiState.value.isPanelVisible)

        // Losing focus and focusing again reopens the dropdown with the kept text.
        viewModel.onSearchFieldFocusChanged(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isPanelVisible)
        viewModel.onSearchFieldFocusChanged(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
    }

    @Test
    fun photonFailure_fallsBackToNominatimWhenEnabled() = runTest(dispatcher) {
        photon.error = IOException("offline")
        nominatim.results = listOf(testPlace("n1"))
        collectUiState()

        focusAndType("pizza")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.NOMINATIM, results.provider)
        assertTrue(results.usedFallback)
        assertEquals(listOf(testPlace("n1")), results.places)
        assertEquals(1, nominatim.calls.size)
    }

    @Test
    fun photonNoResults_fallsBackToNominatimWhenEnabled() = runTest(dispatcher) {
        photon.results = emptyList()
        nominatim.results = listOf(testPlace("n1"))
        collectUiState()

        focusAndType("blue bottle")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.NOMINATIM, results.provider)
        assertTrue(results.usedFallback)
    }

    @Test
    fun photonFailure_reportsFallbackDisabledWhenFallbackIsOff() = runTest(dispatcher) {
        settings.settings.value = AppSettings(searchFallback = false)
        photon.error = IOException("offline")
        collectUiState()

        focusAndType("pizza")
        advanceTimeBy(350)
        runCurrent()

        assertEquals(
            SearchStatus.Failed(SearchFailure.FALLBACK_DISABLED),
            viewModel.uiState.value.status,
        )
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun photonNoResults_showsNoResultsWhenFallbackIsOff() = runTest(dispatcher) {
        settings.settings.value = AppSettings(searchFallback = false)
        photon.results = emptyList()
        nominatim.results = listOf(testPlace("n1"))
        collectUiState()

        focusAndType("nowhere")
        advanceTimeBy(350)
        runCurrent()

        assertEquals(SearchStatus.NoResults, viewModel.uiState.value.status)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun enablingFallback_searchesAgainWithNominatimForSameQuery() = runTest(dispatcher) {
        settings.settings.value = AppSettings(searchFallback = false)
        photon.error = IOException("offline")
        nominatim.results = listOf(testPlace("n1"))
        collectUiState()

        focusAndType("pizza")
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.status is SearchStatus.Failed)

        settings.settings.value = AppSettings(searchFallback = true)
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.NOMINATIM, results.provider)
        assertTrue(results.usedFallback)
    }

    @Test
    fun useWithoutGoogle_keepsKeyFreePhotonSearch() = runTest(dispatcher) {
        settings.settings.value = AppSettings(useWithoutGoogle = true)
        photon.results = listOf(testPlace("p1"))
        collectUiState()

        focusAndType("cafe")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.PHOTON, results.provider)
        assertFalse(results.usedFallback)
        assertTrue("Use without Google must skip Google completely", google.calls.isEmpty())
        assertEquals(1, photon.calls.size)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun defaultSettings_tryKeyFreeGoogleFirst() = runTest(dispatcher) {
        google.results = listOf(testPlace("g1", "Google Cafe"))
        photon.results = listOf(testPlace("p1"))
        collectUiState()

        focusAndType("cafe")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.GOOGLE, results.provider)
        assertFalse(results.usedFallback)
        assertEquals(listOf(testPlace("g1", "Google Cafe")), results.places)
        assertEquals(1, google.calls.size)
        assertTrue(photon.calls.isEmpty())
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleTimeout_fallsBackToPhotonWithFallbackMark() = runTest(dispatcher) {
        google.error = SocketTimeoutException("timeout")
        photon.results = listOf(testPlace("p1"))
        collectUiState()

        focusAndType("cafe")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.PHOTON, results.provider)
        assertTrue(results.usedFallback)
        assertEquals(listOf(testPlace("p1")), results.places)
        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
    }

    @Test
    fun googleAndPhotonFail_usesNominatimWhenFallbackIsOn() = runTest(dispatcher) {
        google.error = IOException("offline")
        photon.error = IOException("offline")
        nominatim.results = listOf(testPlace("n1"))
        collectUiState()

        focusAndType("pizza")
        advanceTimeBy(350)
        runCurrent()

        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.NOMINATIM, results.provider)
        assertTrue(results.usedFallback)
        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertEquals(1, nominatim.calls.size)
    }

    @Test
    fun turningOffUseWithoutGoogle_searchesWithGoogleFirst() = runTest(dispatcher) {
        settings.settings.value = AppSettings(searchFallback = true, useWithoutGoogle = true)
        google.results = listOf(testPlace("g1", "Google Cafe"))
        photon.results = listOf(testPlace("p1"))
        collectUiState()

        focusAndType("cafe")
        advanceTimeBy(350)
        runCurrent()
        val photonResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.PHOTON, photonResults.provider)
        assertFalse(photonResults.usedFallback)
        assertTrue(google.calls.isEmpty())

        settings.settings.value = AppSettings(searchFallback = true, useWithoutGoogle = false)
        advanceTimeBy(350)
        runCurrent()

        val googleResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.GOOGLE, googleResults.provider)
        assertEquals(listOf(testPlace("g1", "Google Cafe")), googleResults.places)
        assertEquals(1, google.calls.size)
    }

    @Test
    fun googleInFlight_keepsPreviousResultsVisible() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        val firstResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p1", "Blue Bottle")), firstResults.places)

        // The next query reaches Google first; the old results must stay on screen meanwhile.
        google.results = listOf(testPlace("g2", "Google Stone"))
        val gate = CompletableDeferred<Unit>()
        google.beforeReturn = { gate.await() }
        viewModel.onQueryChange("blue s")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, google.calls.size)
        assertTrue(viewModel.uiState.value.isPanelVisible)
        assertTrue(
            "the dropdown must not flash Searching while Google runs",
            viewModel.uiState.value.status is SearchStatus.Results,
        )
        assertEquals("old results stay while Google runs", firstResults, viewModel.uiState.value.status)

        gate.complete(Unit)
        runCurrent()
        google.beforeReturn = null
        val secondResults = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(SearchProvider.GOOGLE, secondResults.provider)
        assertEquals(listOf(testPlace("g2", "Google Stone")), secondResults.places)
    }

    @Test
    fun movingMapCenter_doesNotRestartSearchAndNextQueryUsesNewCenter() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()

        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)
        val firstResults = viewModel.uiState.value.status as SearchStatus.Results

        // Moving the map or the camera must not start, restart, or repeat the search.
        val newCenter = GeoPoint(34.05, -118.24)
        viewModel.onMapCenterChanged(newCenter)
        advanceTimeBy(350)
        runCurrent()
        assertEquals("a map move must not search again", 1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertEquals(firstResults, viewModel.uiState.value.status)
        assertFalse("a map move must not show loading", viewModel.uiState.value.isSearching)

        // A new query uses the newest map center as its bias.
        photon.results = listOf(testPlace("p2", "Blue Stone"))
        viewModel.onQueryChange("blue bottle")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, photon.calls.size)
        assertEquals("blue bottle" to newCenter, photon.calls[1])
    }

    @Test
    fun blurringField_hidesPanelAndFocusAgainSearchesAgain() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()

        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)

        viewModel.onSearchFieldFocusChanged(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertEquals(SearchStatus.Idle, viewModel.uiState.value.status)
        assertEquals("blue", viewModel.uiState.value.query)

        viewModel.onSearchFieldFocusChanged(true)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)
        assertEquals(2, photon.calls.size)
    }

    @Test
    fun selectingPlace_requestsDrivingRoutesFromMapCenterAndHidesPanel() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        routing.routes = twoRoutes()
        val origin = GeoPoint(37.77, -122.42)
        viewModel.onMapCenterChanged(origin)
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()

        val place = testPlace()
        viewModel.onPlaceSelected(place)

        assertEquals(RouteUiState.Loading(place), viewModel.routeState.value)
        runCurrent()

        assertFalse(viewModel.uiState.value.isPanelVisible)
        assertEquals(listOf(origin to place.coordinate), routing.calls)
        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("route-0", ready.preview.selectedRouteId)
        assertEquals(origin, ready.preview.origin)
        assertEquals(place, ready.preview.destination)
        assertEquals(2, ready.preview.routes.size)
        assertEquals("blue", viewModel.uiState.value.query)
        assertFalse(viewModel.uiState.value.isPanelVisible)
    }

    @Test
    fun selectingRoute_updatesSelectionAndIgnoresUnknownIds() = runTest(dispatcher) {
        loadReadyPreview()

        viewModel.onRouteSelected("route-1")
        assertEquals("route-1", (viewModel.routeState.value as RouteUiState.Ready).preview.selectedRouteId)

        viewModel.onRouteSelected("missing")
        assertEquals("route-1", (viewModel.routeState.value as RouteUiState.Ready).preview.selectedRouteId)
        assertEquals("route-1", (viewModel.routeState.value as RouteUiState.Ready).preview.selectedRoute.id)
    }

    @Test
    fun selectingAnotherPlace_incrementsRequestIdSoMapFitsAgain() = runTest(dispatcher) {
        loadReadyPreview()
        val first = (viewModel.routeState.value as RouteUiState.Ready).preview.requestId

        viewModel.onPlaceSelected(testPlace("p2", "Ferry Building"))
        runCurrent()

        val second = (viewModel.routeState.value as RouteUiState.Ready).preview.requestId
        assertTrue(second > first)
    }

    @Test
    fun dismissingPreview_clearsRouteState() = runTest(dispatcher) {
        loadReadyPreview()

        viewModel.onRoutePreviewDismissed()

        assertEquals(RouteUiState.None, viewModel.routeState.value)
    }

    @Test
    fun routeNetworkError_setsFailedAndRetryRequestsAgain() = runTest(dispatcher) {
        routing.error = IOException("offline")
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        val failed = viewModel.routeState.value as RouteUiState.Failed
        assertEquals(RouteFailure.NETWORK, failed.failure)
        assertEquals(testPlace(), failed.destination)

        routing.error = null
        routing.routes = twoRoutes()
        viewModel.onRouteRetry()
        runCurrent()

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("route-0", ready.preview.selectedRouteId)
        assertEquals(2, routing.calls.size)
    }

    @Test
    fun noDrivingRoute_setsNoRouteFailure() = runTest(dispatcher) {
        routing.routes = emptyList()
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        val failed = viewModel.routeState.value as RouteUiState.Failed
        assertEquals(RouteFailure.NO_ROUTE, failed.failure)
    }

    @Test
    fun userLocation_overridesMapCenterAsSearchBias() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()
        viewModel.onMapCenterChanged(GeoPoint(40.0, -74.0))
        val gps = GeoPoint(48.8584, 2.2945)
        viewModel.onUserLocationChanged(gps)

        focusAndType("eiffel")
        advanceTimeBy(350)
        runCurrent()

        assertEquals(listOf("eiffel" to gps), photon.calls)
    }

    @Test
    fun selectingPlace_usesUserLocationAsRouteOrigin() = runTest(dispatcher) {
        routing.routes = twoRoutes()
        viewModel.onMapCenterChanged(GeoPoint(40.0, -74.0))
        val gps = GeoPoint(48.8584, 2.2945)
        viewModel.onUserLocationChanged(gps)
        val place = testPlace("p1", "Eiffel Tower", GeoPoint(48.8738, 2.2950))

        viewModel.onPlaceSelected(place)
        runCurrent()

        assertEquals(listOf(gps to place.coordinate), routing.calls)
        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals(gps, ready.preview.origin)
        assertEquals(place, ready.preview.destination)
    }

    @Test
    fun userLocationCleared_fallsBackToMapCenterForSearchAndRouting() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        routing.routes = twoRoutes()
        val center = GeoPoint(40.0, -74.0)
        viewModel.onMapCenterChanged(center)
        viewModel.onUserLocationChanged(GeoPoint(48.8584, 2.2945))
        viewModel.onUserLocationChanged(null)
        collectUiState()

        focusAndType("pizza")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(center, photon.calls.single().second)

        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        assertEquals(center, routing.calls.single().first)
    }

    @Test
    fun movingUserLocation_doesNotRestartSearchAndNextQueryUsesNewGps() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()
        val first = GeoPoint(48.8584, 2.2945)
        val second = GeoPoint(48.8600, 2.3000)
        viewModel.onUserLocationChanged(first)
        focusAndType("cafe")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)
        assertEquals(first, photon.calls[0].second)

        // The puck moving must not cancel, restart, or repeat the search for the same query.
        viewModel.onUserLocationChanged(second)
        advanceTimeBy(350)
        runCurrent()
        assertEquals("a location fix must not search again", 1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)
        assertFalse(viewModel.uiState.value.isSearching)

        photon.results = listOf(testPlace("p2", "Cafe Deux"))
        viewModel.onQueryChange("cafe deux")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, photon.calls.size)
        assertEquals("cafe deux" to second, photon.calls[1])
    }

    @Test
    fun locationFixDuringDebounce_doesNotRestartDebounceAndUsesLatestBias() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()
        val start = GeoPoint(48.8584, 2.2945)
        val moved = GeoPoint(48.8600, 2.3000)
        viewModel.onUserLocationChanged(start)

        focusAndType("cafe")
        advanceTimeBy(200)
        viewModel.onUserLocationChanged(moved)
        advanceTimeBy(150)
        runCurrent()

        // The 300 ms debounce counts from the last keystroke, not from the location fix.
        assertEquals(listOf("cafe" to moved), google.calls)
        assertEquals(listOf("cafe" to moved), photon.calls)
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun repeatedLocationAndCameraUpdates_doNotLoopSearchOrFlashLoading() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        viewModel.onUserLocationChanged(GeoPoint(48.8584, 2.2945))
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        val results = viewModel.uiState.value.status as SearchStatus.Results

        // A driving puck and a moving camera fire many updates per second. None of them may
        // restart the search, clear the results, or switch the loading indicator on.
        repeat(6) { step ->
            viewModel.onUserLocationChanged(GeoPoint(48.8584 + step * 0.0002, 2.2945))
            viewModel.onMapCenterChanged(GeoPoint(48.8584 + step * 0.0003, 2.2945))
            advanceTimeBy(250)
            runCurrent()
            assertEquals("round $step must not search again", 1, google.calls.size)
            assertEquals("round $step must not search again", 1, photon.calls.size)
            assertEquals("round $step keeps the results", results, viewModel.uiState.value.status)
            assertFalse("round $step must not show loading", viewModel.uiState.value.isSearching)
        }
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun locationFixesWhileRequestIsInFlight_doNotCancelOrRestartIt() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        photon.beforeReturn = { gate.await() }
        collectUiState()
        viewModel.onUserLocationChanged(GeoPoint(48.8584, 2.2945))
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)
        assertTrue(viewModel.uiState.value.isSearching)

        repeat(3) { step ->
            viewModel.onUserLocationChanged(GeoPoint(48.8584 + step * 0.0002, 2.2945))
            viewModel.onMapCenterChanged(GeoPoint(48.8584 + step * 0.0003, 2.2945))
            advanceTimeBy(300)
            runCurrent()
        }
        assertEquals("location fixes must not restart the request", 1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertTrue("the request is still the active one", viewModel.uiState.value.isSearching)

        gate.complete(Unit)
        runCurrent()
        photon.beforeReturn = null
        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p1", "Blue Bottle")), results.places)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun newQuery_cancelsInFlightRequestAndAppliesOnlyNewResults() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        var firstCancelled = false
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        photon.beforeReturn = {
            try {
                gate.await()
            } catch (error: CancellationException) {
                firstCancelled = true
                throw error
            }
        }
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)

        // A new query is submitted while the first request still waits for its reply.
        photon.beforeReturn = null
        photon.results = listOf(testPlace("p2", "Blue Stone"))
        viewModel.onQueryChange("blue b")
        advanceTimeBy(350)
        runCurrent()

        assertTrue("the earlier request must be cancelled", firstCancelled)
        assertEquals(listOf("blue", "blue b"), google.calls.map { it.first })
        assertEquals(listOf("blue", "blue b"), photon.calls.map { it.first })
        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p2", "Blue Stone")), results.places)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun lateReplyForAnOldQuery_isIgnoredAndCannotReplaceNewResults() = runTest(dispatcher) {
        val oldGate = CompletableDeferred<Unit>()
        val newGate = CompletableDeferred<Unit>()
        var googleCall = 0
        google.results = listOf(testPlace("g-old", "Old Place"))
        google.ignoreCancellation = true
        google.beforeReturn = {
            googleCall++
            if (googleCall == 1) oldGate.await() else newGate.await()
        }
        collectUiState()
        focusAndType("old")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, google.calls.size)

        // The user types a new query before the first reply arrives. The first reply still comes
        // back late with its old places; it must be dropped, not shown.
        google.results = listOf(testPlace("g-new", "New Place"))
        viewModel.onQueryChange("new")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, google.calls.size)
        assertTrue("the new search is still running", viewModel.uiState.value.isSearching)
        assertTrue(
            "a late reply for the old query must never reach the screen",
            viewModel.uiState.value.status !is SearchStatus.Results,
        )

        newGate.complete(Unit)
        runCurrent()
        google.beforeReturn = null
        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("g-new", "New Place")), results.places)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun returningToSettledQuery_cancelsNewerRequestWithoutSearchingAgain() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        val settled = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(1, photon.calls.size)

        // A newer query starts a request and is still in flight when the user undoes the change.
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        photon.beforeReturn = {
            try {
                gate.await()
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            }
        }
        viewModel.onQueryChange("blue b")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, photon.calls.size)

        photon.beforeReturn = null
        viewModel.onQueryChange("blue")
        advanceTimeBy(350)
        runCurrent()

        assertTrue("the request for the dropped query must be cancelled", cancelled)
        assertEquals("the settled query must not be searched again", 2, photon.calls.size)
        assertEquals(settled, viewModel.uiState.value.status)
        assertFalse("its results are already complete", viewModel.uiState.value.isSearching)
    }

    @Test
    fun trailingWhitespaceOnly_doesNotSearchAgain() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        val settled = viewModel.uiState.value.status as SearchStatus.Results

        // Stray spaces do not change the trimmed query, so no search runs and no spinner shows.
        viewModel.onQueryChange("blue ")
        runCurrent()
        assertFalse(viewModel.uiState.value.isSearching)
        advanceTimeBy(350)
        runCurrent()
        viewModel.onQueryChange(" blue")
        advanceTimeBy(350)
        runCurrent()

        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertEquals(settled, viewModel.uiState.value.status)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    @Test
    fun failedSearch_turnsOffSearchingAndReportsFailure() = runTest(dispatcher) {
        google.error = IOException("offline")
        photon.error = IOException("offline")
        nominatim.error = IOException("offline")
        collectUiState()
        focusAndType("pizza")
        runCurrent()
        assertTrue("loading starts while the debounce waits", viewModel.uiState.value.isSearching)

        advanceTimeBy(350)
        runCurrent()

        assertEquals(SearchStatus.Failed(SearchFailure.NETWORK), viewModel.uiState.value.status)
        assertFalse(
            "loading must stop when the active query fails",
            viewModel.uiState.value.isSearching,
        )
        assertEquals(listOf("pizza"), nominatim.calls.map { it.first })
    }

    @Test
    fun startNavigation_followsSelectedRouteWithFirstManeuverAndEta() = runTest(dispatcher) {
        routing.routes = listOf(
            routeWithSteps("route-0"),
            routeWithSteps("route-1", distanceMeters = 1700.0, durationSeconds = 150.0),
        )
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onRouteSelected("route-1")

        viewModel.onStartNavigation()

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("route-1", ready.preview.selectedRouteId)
        val navigation = viewModel.navigationState.value!!
        assertEquals("Blue Bottle", navigation.destinationName)
        assertEquals("Turn right onto 2nd Street", navigation.step!!.instruction)
        assertEquals(ManeuverIcon.RIGHT, navigation.step!!.icon)
        assertEquals(1700.0 * 0.4, navigation.distanceToStepMeters, 2.0)
        assertEquals(1700.0, navigation.remainingDistanceMeters, 2.0)
        assertEquals(150.0, navigation.remainingDurationSeconds, 0.5)
        assertEquals(now + 150_000L, navigation.etaEpochMillis)
    }

    /**
     * A straight 1500 m route with three legs: north for 600 m, a right turn, a left turn 450 m
     * later, and the destination 450 m after that.
     */
    private fun routeWithThreeLegs(id: String = "route-0"): DrivingRoute {
        val end = northOf(routeStart, 1500.0)
        return DrivingRoute(
            id = id,
            distanceMeters = 1500.0,
            durationSeconds = 150.0,
            geometry = listOf(routeStart, end),
            steps = listOf(
                RouteStep(
                    id = "step-0",
                    instruction = "Head out on Market Street",
                    icon = ManeuverIcon.STRAIGHT,
                    location = routeStart,
                    distanceMeters = 600.0,
                    durationSeconds = 60.0,
                    roadName = "Market Street",
                ),
                RouteStep(
                    id = "step-1",
                    instruction = "Turn right onto 2nd Street",
                    icon = ManeuverIcon.RIGHT,
                    location = northOf(routeStart, 600.0),
                    distanceMeters = 450.0,
                    durationSeconds = 45.0,
                    roadName = "2nd Street",
                ),
                RouteStep(
                    id = "step-2",
                    instruction = "Turn left onto 3rd Street",
                    icon = ManeuverIcon.LEFT,
                    location = northOf(routeStart, 1050.0),
                    distanceMeters = 450.0,
                    durationSeconds = 45.0,
                    roadName = "3rd Street",
                ),
                RouteStep(
                    id = "step-3",
                    instruction = "Arrive at destination",
                    icon = ManeuverIcon.ARRIVE,
                    location = end,
                    distanceMeters = 0.0,
                    durationSeconds = 0.0,
                    roadName = "",
                ),
            ),
        )
    }

    @Test
    fun startNavigation_preparesVoiceAndSpeaksFirstInstructionWithShortDelay() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        viewModel.onStartNavigation()

        assertEquals("the speech engine must be prepared before guidance", 1, voice.prepareCount)
        val first = voice.spoken.single()
        assertEquals("In 0.3 miles, turn right onto 2nd Street", first.text)
        assertTrue(
            "the first instruction must land shortly after the start, was ${first.delayMillis} ms",
            first.delayMillis in 1L..2_000L,
        )
    }

    @Test
    fun voiceGuidance_speaksEachApproachingManeuverOnceAndStopsAtRouteEnd() = runTest(dispatcher) {
        routing.routes = listOf(routeWithThreeLegs())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        viewModel.onStartNavigation()
        assertEquals(1, voice.prepareCount)
        assertEquals("In 0.4 miles, turn right onto 2nd Street", voice.spoken.single().text)

        // Still far from the first turn: the start announcement is not repeated.
        viewModel.onUserLocationChanged(northOf(routeStart, 200.0))
        assertEquals(1, voice.spoken.size)

        // 430 m before the next turn it is spoken once, with no delay.
        viewModel.onUserLocationChanged(northOf(routeStart, 620.0))
        assertEquals(2, voice.spoken.size)
        assertEquals("In 0.3 miles, turn left onto 3rd Street", voice.spoken[1].text)
        assertEquals(0L, voice.spoken[1].delayMillis)

        // Closer to the same turn: still no repeat.
        viewModel.onUserLocationChanged(northOf(routeStart, 700.0))
        assertEquals(2, voice.spoken.size)

        // 400 m from the destination: too early for the arrival instruction.
        viewModel.onUserLocationChanged(northOf(routeStart, 1100.0))
        assertEquals(2, voice.spoken.size)

        // 100 m from the destination: arrival is spoken once.
        viewModel.onUserLocationChanged(northOf(routeStart, 1400.0))
        assertEquals(3, voice.spoken.size)
        assertEquals("In 350 feet, arrive at destination", voice.spoken[2].text)
        assertTrue(voice.spoken.drop(1).all { it.delayMillis == 0L })
        viewModel.onUserLocationChanged(northOf(routeStart, 1410.0))
        assertEquals(3, voice.spoken.size)

        // Ending the route stops the voice and silences later location updates.
        viewModel.onEndNavigation()
        assertEquals(1, voice.stopCount)
        viewModel.onUserLocationChanged(northOf(routeStart, 1200.0))
        assertEquals(3, voice.spoken.size)
    }

    @Test
    fun voiceGuidance_skippedManeuverIsNotSpoken() = runTest(dispatcher) {
        routing.routes = listOf(routeWithThreeLegs())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        assertEquals(1, voice.spoken.size)

        // One fix advances past the turn onto 3rd Street, so the banner now shows the arrival.
        viewModel.onUserLocationChanged(northOf(routeStart, 1100.0))
        assertEquals("a skipped turn must not be spoken", 1, voice.spoken.size)

        viewModel.onUserLocationChanged(northOf(routeStart, 1400.0))
        assertEquals("In 350 feet, arrive at destination", voice.spoken.last().text)
    }

    @Test
    fun startingANewRoute_speaksItsFirstInstructionAgain() = runTest(dispatcher) {
        routing.routes = listOf(routeWithThreeLegs())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        viewModel.onEndNavigation()

        viewModel.onPlaceSelected(testPlace("p2", "Ferry Building"))
        runCurrent()
        viewModel.onStartNavigation()

        assertEquals(2, voice.spoken.size)
        assertEquals("In 0.4 miles, turn right onto 2nd Street", voice.spoken[1].text)
        assertTrue(voice.spoken[1].delayMillis in 1L..2_000L)
    }

    @Test
    fun startNavigation_clearsSearchTextAndHidesPanel() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        routing.routes = listOf(routeWithSteps("route-0"))
        collectUiState()
        viewModel.onUserLocationChanged(routeStart)
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        viewModel.onStartNavigation()
        runCurrent()

        assertNotNull(viewModel.navigationState.value)
        assertFalse(viewModel.uiState.value.isPanelVisible)
        assertEquals("", viewModel.uiState.value.query)
    }

    @Test
    fun startNavigation_withoutReadyPreview_doesNothing() = runTest(dispatcher) {
        loadReadyPreview()
        viewModel.onRoutePreviewDismissed()

        viewModel.onStartNavigation()

        assertNull(viewModel.navigationState.value)
    }

    @Test
    fun userLocationUpdates_advanceNavigationProgress() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()

        viewModel.onUserLocationChanged(northOf(routeStart, 900.0))

        val navigation = viewModel.navigationState.value!!
        assertEquals("Arrive at destination", navigation.step!!.instruction)
        assertEquals(ManeuverIcon.ARRIVE, navigation.step!!.icon)
        assertEquals(300.0, navigation.distanceToStepMeters, 3.0)
        assertEquals(300.0, navigation.remainingDistanceMeters, 3.0)
        assertEquals(30.0, navigation.remainingDurationSeconds, 0.5)
        assertTrue("ETA must be about 30 s from now", Math.abs(navigation.etaEpochMillis - (now + 30_000L)) <= 100L)
    }

    @Test
    fun startingNavigation_withoutLocation_usesRouteOriginUntilFixArrives() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        viewModel.onStartNavigation()

        val beforeFix = viewModel.navigationState.value!!
        assertEquals(1200.0, beforeFix.remainingDistanceMeters, 2.0)
        assertEquals("Turn right onto 2nd Street", beforeFix.step!!.instruction)

        viewModel.onUserLocationChanged(northOf(routeStart, 600.0))

        val afterFix = viewModel.navigationState.value!!
        assertEquals(600.0, afterFix.remainingDistanceMeters, 3.0)
        assertEquals("Arrive at destination", afterFix.step!!.instruction)
    }

    @Test
    fun startNavigation_routeWithoutSteps_hasNoBannerStep() = runTest(dispatcher) {
        loadReadyPreview()

        viewModel.onStartNavigation()

        val navigation = viewModel.navigationState.value!!
        assertNull(navigation.step)
        assertEquals(2934.8, navigation.distanceToStepMeters, 0.01)
        assertEquals(2934.8, navigation.remainingDistanceMeters, 0.01)
    }

    @Test
    fun endNavigation_clearsNavigationAndRoutePreview() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        assertNotNull(viewModel.navigationState.value)

        viewModel.onEndNavigation()

        assertNull(viewModel.navigationState.value)
        assertEquals(RouteUiState.None, viewModel.routeState.value)
    }

    @Test
    fun endingNavigation_stopsProgressUpdatesFromLocation() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        viewModel.onEndNavigation()

        viewModel.onUserLocationChanged(northOf(routeStart, 600.0))

        assertNull(viewModel.navigationState.value)
    }

    @Test
    fun selectingNewPlaceWhileNavigating_endsNavigation() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()

        viewModel.onPlaceSelected(testPlace("p2", "Ferry Building"))
        runCurrent()

        assertNull(viewModel.navigationState.value)
        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("Ferry Building", ready.preview.destination.name)
    }

    @Test
    fun goToPlace_opensRoutePreviewAndGoNowStartsNavigation() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onUserLocationChanged(routeStart)
        collectUiState()
        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.isPanelVisible)

        viewModel.onGoToPlace(testPlace())
        assertTrue(viewModel.routeState.value is RouteUiState.Loading)
        assertNull(viewModel.navigationState.value)
        runCurrent()

        // "Go" opens the route preview first. Navigation waits for the "Go now" button.
        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("Blue Bottle", ready.preview.destination.name)
        assertEquals("route-0", ready.preview.selectedRouteId)
        assertNull("Go must not jump straight into navigation", viewModel.navigationState.value)
        assertEquals(0, voice.prepareCount)
        assertFalse("the results panel closes for the preview", viewModel.uiState.value.isPanelVisible)
        assertEquals(1, routing.calls.size)

        viewModel.onStartNavigation()
        runCurrent()

        val navigation = viewModel.navigationState.value
        assertNotNull("Go now must start navigation", navigation)
        assertEquals("Blue Bottle", navigation!!.destinationName)
        assertEquals("Turn right onto 2nd Street", navigation.step!!.instruction)
        assertEquals("starting guidance clears the search text", "", viewModel.uiState.value.query)
        assertEquals(1, routing.calls.size)
    }

    /** A route whose second step runs on an interstate freeway. */
    private fun routeWithHighway(
        id: String,
        distanceMeters: Double = 1200.0,
        durationSeconds: Double = 120.0,
    ): DrivingRoute = routeWithSteps(id, distanceMeters, durationSeconds).let { route ->
        route.copy(
            steps = route.steps.map { step ->
                if (step.id == "step-1") {
                    step.copy(roadName = "Santa Monica Freeway", ref = "I 10")
                } else {
                    step
                }
            },
        )
    }

    @Test
    fun avoidHighways_selectsFastestRouteWithoutHighwayAmongTheReturnedOptions() = runTest(dispatcher) {
        routing.routes = listOf(
            routeWithHighway("route-0", distanceMeters = 5000.0, durationSeconds = 300.0),
            routeWithSteps("route-1", distanceMeters = 5600.0, durationSeconds = 360.0),
        )
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        assertEquals("route-0", (viewModel.routeState.value as RouteUiState.Ready).preview.selectedRouteId)

        viewModel.onAvoidHighwaysChanged(true)

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertTrue(ready.preferences.avoidHighways)
        assertEquals("route-1", ready.preview.selectedRouteId)
        assertEquals("route-1", ready.preview.selectedRoute.id)
        assertEquals("all options stay on the map", listOf("route-0", "route-1"), ready.preview.routes.map { it.id })
        assertEquals("avoiding must not request routes again", 1, routing.calls.size)

        viewModel.onAvoidHighwaysChanged(false)

        val back = viewModel.routeState.value as RouteUiState.Ready
        assertFalse(back.preferences.avoidHighways)
        assertEquals("route-0", back.preview.selectedRouteId)
        assertEquals(1, routing.calls.size)
    }

    @Test
    fun avoidHighways_whenEveryRouteUsesAHighway_keepsFastestRouteAndReportsNoAvoidingRoute() = runTest(dispatcher) {
        routing.routes = listOf(
            routeWithHighway("route-0", distanceMeters = 5000.0, durationSeconds = 300.0),
            routeWithHighway("route-1", distanceMeters = 6000.0, durationSeconds = 380.0),
        )
        viewModel.onPlaceSelected(testPlace())
        runCurrent()

        viewModel.onAvoidHighwaysChanged(true)

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertTrue(ready.preferences.avoidHighways)
        assertEquals("route-0", ready.preview.selectedRouteId)
        assertFalse(hasRouteAvoidingHighways(ready.preview.routes, ready.preferences))
    }

    @Test
    fun avoidHighwaysChange_isIgnoredUntilRoutesAreReady() = runTest(dispatcher) {
        routing.routes = listOf(routeWithSteps("route-0"))
        viewModel.onPlaceSelected(testPlace())
        assertTrue(viewModel.routeState.value is RouteUiState.Loading)

        viewModel.onAvoidHighwaysChanged(true)

        assertEquals(RoutePreferences(), (viewModel.routeState.value as RouteUiState.Loading).preferences)
        runCurrent()
        assertFalse((viewModel.routeState.value as RouteUiState.Ready).preferences.avoidHighways)
    }

    @Test
    fun goToPlace_withFailedRoute_doesNotStartNavigation() = runTest(dispatcher) {
        routing.error = IOException("offline")
        collectUiState()
        viewModel.onGoToPlace(testPlace())
        runCurrent()

        assertTrue(viewModel.routeState.value is RouteUiState.Failed)
        assertNull(viewModel.navigationState.value)
        assertTrue(viewModel.uiState.value.query.isEmpty())
    }

    @Test
    fun plainPlaceSelection_doesNotAutoStartNavigation() = runTest(dispatcher) {
        loadReadyPreview()
        assertNull(viewModel.navigationState.value)
    }

    @Test
    fun uiState_reportsFocusAndSearchingDuringDebounceAndInflightWithRetainedResults() = runTest(dispatcher) {
        photon.results = listOf(testPlace("p1", "Blue Bottle"))
        collectUiState()
        assertFalse(viewModel.uiState.value.isFieldFocused)
        assertFalse(viewModel.uiState.value.isSearching)

        viewModel.onSearchFieldFocusChanged(true)
        viewModel.onQueryChange("blue")
        runCurrent()
        assertTrue(viewModel.uiState.value.isFieldFocused)
        assertTrue("loading starts while the debounce waits", viewModel.uiState.value.isSearching)

        advanceTimeBy(350)
        runCurrent()
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)
        assertFalse("searching ends when results settle", viewModel.uiState.value.isSearching)

        photon.results = listOf(testPlace("p2", "Blue Stone"))
        val gate = CompletableDeferred<Unit>()
        photon.beforeReturn = { gate.await() }
        viewModel.onQueryChange("blue b")
        runCurrent()
        assertTrue("loading covers the debounce while old results stay", viewModel.uiState.value.isSearching)
        assertTrue(viewModel.uiState.value.status is SearchStatus.Results)

        advanceTimeBy(350)
        runCurrent()
        assertEquals(2, photon.calls.size)
        assertTrue("loading covers the in-flight request too", viewModel.uiState.value.isSearching)
        assertTrue(
            "old results stay visible while the new search runs",
            viewModel.uiState.value.status is SearchStatus.Results,
        )

        gate.complete(Unit)
        runCurrent()
        photon.beforeReturn = null
        assertFalse(viewModel.uiState.value.isSearching)
        val results = viewModel.uiState.value.status as SearchStatus.Results
        assertEquals(listOf(testPlace("p2", "Blue Stone")), results.places)

        viewModel.onSearchFieldFocusChanged(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.isFieldFocused)
        assertFalse(viewModel.uiState.value.isSearching)
    }

    /** Starts navigation on the straight north route with one turn, at [routeStart]. */
    private fun TestScope.startNorthRoute(): DrivingRoute {
        val route = routeWithSteps("route-0")
        routing.routes = listOf(route)
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        return route
    }

    private fun eastOf(origin: GeoPoint, meters: Double): GeoPoint = destinationPoint(origin, 90.0, meters)

    private fun fixAt(point: GeoPoint, heading: Float? = 0f, speedMph: Float = 20f): UserLocation =
        UserLocation(coordinate = point, accuracyMeters = 5f, speedMph = speedMph, headingDegrees = heading)

    /** A route that runs 400 m north from [routeStart] and then 400 m east, with a right turn. */
    private fun turningRoute(id: String = "route-turn"): DrivingRoute {
        val corner = northOf(routeStart, 400.0)
        val end = eastOf(corner, 400.0)
        return DrivingRoute(
            id = id,
            distanceMeters = 800.0,
            durationSeconds = 80.0,
            geometry = listOf(routeStart, corner, end),
            steps = listOf(
                RouteStep("turn-step-0", "Head out on Market Street", ManeuverIcon.STRAIGHT, routeStart, 400.0, 40.0, "Market Street"),
                RouteStep("turn-step-1", "Turn right onto 2nd Street", ManeuverIcon.RIGHT, corner, 400.0, 40.0, "2nd Street"),
                RouteStep("turn-step-2", "Arrive at destination", ManeuverIcon.ARRIVE, end, 0.0, 0.0, ""),
            ),
        )
    }

    /** A fresh 800 m route with a left turn, starting at [start], in the style of an OSRM reroute. */
    private fun rerouteRouteFrom(start: GeoPoint, id: String = "reroute-0"): DrivingRoute {
        val turn = northOf(start, 400.0)
        val end = northOf(start, 800.0)
        return DrivingRoute(
            id = id,
            distanceMeters = 800.0,
            durationSeconds = 80.0,
            geometry = listOf(start, turn, end),
            steps = listOf(
                RouteStep("new-step-0", "Head out on New Street", ManeuverIcon.STRAIGHT, start, 400.0, 40.0, "New Street"),
                RouteStep("new-step-1", "Turn left onto New Avenue", ManeuverIcon.LEFT, turn, 400.0, 40.0, "New Avenue"),
                RouteStep("new-step-2", "Arrive at destination", ManeuverIcon.ARRIVE, end, 0.0, 0.0, ""),
            ),
        )
    }

    @Test
    fun offRoute_singleFixPastThresholdConfirmsAtOnceAndReroutesFromThatFixAndHeading() = runTest(dispatcher) {
        startNorthRoute()
        val previewRequestId = (viewModel.routeState.value as RouteUiState.Ready).preview.requestId
        assertEquals(1, routing.calls.size)
        val spokenBefore = voice.spoken.size

        // Inside the tightened 50 ft threshold (about 15.2 m): still on the route, no reroute.
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 12.0), heading = 90f))
        runCurrent()
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
        assertEquals(1, routing.calls.size)

        // The first fix past 50 ft confirms off-route at once, with a diverging heading.
        val gate = CompletableDeferred<Unit>()
        routing.beforeReturn = { gate.await() }
        val off = eastOf(routeStart, 16.0)
        routing.routes = listOf(rerouteRouteFrom(off))
        viewModel.onUserLocationFix(fixAt(off, heading = 90f, speedMph = 22f))
        val offRouteState = viewModel.navigationState.value!!
        assertTrue(offRouteState.isOffRoute)
        assertEquals(
            "the old instruction stays until the new route arrives",
            "Turn right onto 2nd Street",
            offRouteState.step!!.instruction,
        )
        assertEquals("voice guidance pauses on the route left behind", spokenBefore, voice.spoken.size)

        // The reroute request fires right away, with no debounce wait, from that fix and heading.
        runCurrent()
        assertEquals("one preview request and one immediate reroute request", 2, routing.calls.size)
        assertEquals(off, routing.calls[1].first)
        assertEquals(testPlace().coordinate, routing.calls[1].second)
        assertEquals(90f, routing.originHeadings[1])

        // While the request is in flight the driver stays off-route and the old instruction stays.
        assertTrue(viewModel.navigationState.value!!.isOffRoute)
        assertEquals("Turn right onto 2nd Street", viewModel.navigationState.value!!.step!!.instruction)

        gate.complete(Unit)
        runCurrent()
        routing.beforeReturn = null

        val navigation = viewModel.navigationState.value!!
        assertFalse("guidance is back on the route", navigation.isOffRoute)
        assertEquals("Turn left onto New Avenue", navigation.step!!.instruction)
        assertEquals(ManeuverIcon.LEFT, navigation.step!!.icon)
        assertEquals(400.0, navigation.distanceToStepMeters, 10.0)
        assertEquals(800.0, navigation.remainingDistanceMeters, 10.0)
        assertEquals(80.0, navigation.remainingDurationSeconds, 1.5)
        assertTrue(Math.abs(navigation.etaEpochMillis - (now + 80_000L)) <= 1_500L)

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertEquals("reroute-0", ready.preview.selectedRouteId)
        assertEquals(off, ready.preview.origin)
        assertEquals(
            "the map draws the new line without fitting an overview",
            previewRequestId,
            ready.preview.requestId,
        )

        // The new route's first instruction is spoken with the start delay, like fresh guidance.
        assertEquals(2, voice.prepareCount)
        val spoken = voice.spoken.last()
        assertTrue(
            "the new route's first maneuver must be spoken, was '${spoken.text}'",
            spoken.text.contains("turn left onto New Avenue"),
        )
        assertTrue(spoken.delayMillis in 1L..2_000L)

        // Later fixes advance guidance on the new route, not the old one.
        viewModel.onUserLocationFix(fixAt(northOf(off, 450.0), heading = 0f, speedMph = 25f))
        val later = viewModel.navigationState.value!!
        assertFalse(later.isOffRoute)
        assertEquals("Arrive at destination", later.step!!.instruction)
        assertEquals(350.0, later.remainingDistanceMeters, 10.0)
    }

    @Test
    fun offRoute_alignedHeadingConfirmsOnOneFixPastThreshold() = runTest(dispatcher) {
        startNorthRoute()
        val off = eastOf(routeStart, 16.0)

        viewModel.onUserLocationFix(fixAt(off, heading = 0f))
        assertTrue(
            "one fix past the tightened threshold confirms off-route without waiting for a second fix",
            viewModel.navigationState.value!!.isOffRoute,
        )

        routing.routes = listOf(rerouteRouteFrom(off))
        runCurrent()

        assertEquals("the reroute fires right away", 2, routing.calls.size)
        assertEquals(off, routing.calls[1].first)
        assertEquals(0f, routing.originHeadings[1])
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
    }

    @Test
    fun offRoute_headingDivergenceConfirmsAtOnceAndSendsHeading() = runTest(dispatcher) {
        startNorthRoute()
        val off = eastOf(routeStart, 16.0)

        viewModel.onUserLocationFix(fixAt(off, heading = 90f))

        assertTrue(
            "turning onto a cross street confirms off-route on the first fix",
            viewModel.navigationState.value!!.isOffRoute,
        )
        routing.routes = listOf(rerouteRouteFrom(off))
        runCurrent()

        assertEquals(2, routing.calls.size)
        assertEquals(off, routing.calls[1].first)
        assertEquals(90f, routing.originHeadings[1])
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
    }

    @Test
    fun offRoute_fixesInsideTighterThresholdDoNotReroute() = runTest(dispatcher) {
        startNorthRoute()

        // A noisy fix near the route with a diverging heading stays on route.
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 10.0), heading = 90f))
        runCurrent()
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
        assertEquals(1, routing.calls.size)

        // A fix right at the inside edge of the 50 ft threshold keeps the driver on route too.
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 15.2), heading = 0f))
        runCurrent()
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
        assertEquals("fixes inside the tighter threshold must not loop reroutes", 1, routing.calls.size)
    }

    @Test
    fun goingStraightPastTurn_confirmsOffRouteUnder50FeetAndReroutesFromThatFix() = runTest(dispatcher) {
        routing.routes = listOf(turningRoute())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        val corner = northOf(routeStart, 400.0)

        // Drive up to the corner on the route, then one fix 8 m past the turn point, heading north.
        viewModel.onUserLocationFix(fixAt(northOf(corner, -5.0), heading = 0f, speedMph = 22f))
        assertFalse(viewModel.navigationState.value!!.isOffRoute)

        val gate = CompletableDeferred<Unit>()
        routing.beforeReturn = { gate.await() }
        val past = northOf(corner, 8.0)
        assertTrue("the test fix is inside the 50 ft fallback", 8.0 < 50.0 * 0.3048)
        routing.routes = listOf(rerouteRouteFrom(past))
        // A 60 m city fix right after a turn must still be used.
        viewModel.onUserLocationFix(fixAt(past, heading = 0f, speedMph = 22f).copy(accuracyMeters = 60f))

        val offRouteState = viewModel.navigationState.value!!
        assertTrue("a fix past the turn must release the puck even under 50 ft from the old route", offRouteState.isOffRoute)
        assertEquals(
            "the old instruction stays until the new route arrives",
            "Turn right onto 2nd Street",
            offRouteState.step!!.instruction,
        )

        runCurrent()
        assertEquals("one preview request and one immediate reroute request", 2, routing.calls.size)
        assertEquals(past, routing.calls[1].first)
        assertEquals(0f, routing.originHeadings[1])

        gate.complete(Unit)
        runCurrent()
        routing.beforeReturn = null
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
        assertEquals("Turn left onto New Avenue", viewModel.navigationState.value!!.step!!.instruction)
    }

    @Test
    fun turningOffRouteUnder50Feet_confirmsAtOnceWhenDistanceGrows() = runTest(dispatcher) {
        routing.routes = listOf(turningRoute())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        val corner = northOf(routeStart, 400.0)

        val approach = northOf(corner, -100.0)
        viewModel.onUserLocationFix(fixAt(approach, heading = 0f, speedMph = 20f))
        assertFalse(viewModel.navigationState.value!!.isOffRoute)

        // Turn onto a cross street 8 m off the route, still well inside 50 ft.
        val wrongTurn = eastOf(approach, 8.0)
        routing.routes = listOf(rerouteRouteFrom(wrongTurn))
        viewModel.onUserLocationFix(fixAt(wrongTurn, heading = 90f, speedMph = 20f))

        assertTrue("turning off the route must confirm on the first under-50-ft fix", viewModel.navigationState.value!!.isOffRoute)
        runCurrent()
        assertEquals(2, routing.calls.size)
        assertEquals(wrongTurn, routing.calls[1].first)
        assertEquals(90f, routing.originHeadings[1])
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
    }

    @Test
    fun normalTurnOntoRoute_staysOnRouteThroughTheCorner() = runTest(dispatcher) {
        routing.routes = listOf(turningRoute())
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onStartNavigation()
        val corner = northOf(routeStart, 400.0)

        viewModel.onUserLocationFix(fixAt(northOf(corner, -10.0), heading = 0f, speedMph = 18f))
        assertFalse(viewModel.navigationState.value!!.isOffRoute)

        // Mid-turn fix inside the corner, heading 45 degrees, about 4 m from the old route line.
        val midTurn = eastOf(northOf(corner, -3.0), 3.0)
        viewModel.onUserLocationFix(fixAt(midTurn, heading = 45f, speedMph = 15f))
        assertFalse("a normal right turn must not count as off-route", viewModel.navigationState.value!!.isOffRoute)

        // On the outgoing road after the turn.
        viewModel.onUserLocationFix(fixAt(eastOf(corner, 10.0), heading = 90f, speedMph = 20f))
        assertFalse(viewModel.navigationState.value!!.isOffRoute)

        runCurrent()
        assertEquals("no reroute during a normal turn", 1, routing.calls.size)
    }

    @Test
    fun rerouteFailure_clearsInProgressAndRetriesAfterCooldown() = runTest(dispatcher) {
        startNorthRoute()
        val off = eastOf(routeStart, 16.0)
        routing.error = IOException("offline")
        viewModel.onUserLocationFix(fixAt(off, heading = 90f))
        assertTrue(viewModel.navigationState.value!!.isOffRoute)
        runCurrent()
        assertEquals("the reroute request fires right away", 2, routing.calls.size)
        val duringFailure = viewModel.navigationState.value!!
        assertTrue("the driver is still off-route after a failed reroute", duringFailure.isOffRoute)
        assertEquals(
            "the old instruction stays when rerouting fails",
            "Turn right onto 2nd Street",
            duringFailure.step!!.instruction,
        )

        // A new fix right after the failure must not start a retry during the cooldown.
        routing.error = null
        val further = eastOf(routeStart, 24.0)
        routing.routes = listOf(rerouteRouteFrom(further))
        viewModel.onUserLocationFix(fixAt(further, heading = 90f))
        runCurrent()
        assertEquals("the cooldown blocks a retry loop", 2, routing.calls.size)
        assertTrue(viewModel.navigationState.value!!.isOffRoute)

        // After the cooldown the next off-route fix triggers a fresh reroute that succeeds.
        advanceTimeBy(REROUTE_COOLDOWN_MILLIS)
        runCurrent()
        viewModel.onUserLocationFix(fixAt(further, heading = 90f))
        runCurrent()
        assertEquals(3, routing.calls.size)
        assertEquals(further, routing.calls[2].first)
        val recovered = viewModel.navigationState.value!!
        assertFalse(recovered.isOffRoute)
        assertEquals("Turn left onto New Avenue", recovered.step!!.instruction)
    }

    @Test
    fun rerouteInFlight_isNotDuplicatedByFurtherOffRouteFixes() = runTest(dispatcher) {
        startNorthRoute()
        val off = eastOf(routeStart, 16.0)
        val gate = CompletableDeferred<Unit>()
        routing.beforeReturn = { gate.await() }
        routing.routes = listOf(rerouteRouteFrom(off))
        viewModel.onUserLocationFix(fixAt(off, heading = 90f))
        runCurrent()
        assertEquals(2, routing.calls.size)

        // More off-route fixes while the request is in flight must not start another request.
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 24.0), heading = 90f))
        runCurrent()
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 32.0), heading = 90f))
        runCurrent()
        assertEquals(2, routing.calls.size)
        assertTrue(viewModel.navigationState.value!!.isOffRoute)

        gate.complete(Unit)
        runCurrent()
        routing.beforeReturn = null
        assertFalse(viewModel.navigationState.value!!.isOffRoute)
        assertEquals("Turn left onto New Avenue", viewModel.navigationState.value!!.step!!.instruction)
    }

    @Test
    fun endingNavigation_cancelsInFlightRerouteAndIgnoresLateReply() = runTest(dispatcher) {
        startNorthRoute()
        val off = eastOf(routeStart, 16.0)
        val gate = CompletableDeferred<Unit>()
        routing.beforeReturn = { gate.await() }
        routing.ignoreCancellation = true
        routing.routes = listOf(rerouteRouteFrom(off))
        viewModel.onUserLocationFix(fixAt(off, heading = 90f))
        runCurrent()
        assertEquals(2, routing.calls.size)

        viewModel.onEndNavigation()
        gate.complete(Unit)
        runCurrent()

        assertNull(viewModel.navigationState.value)
        assertEquals(RouteUiState.None, viewModel.routeState.value)
    }

    @Test
    fun endingNavigation_rightAfterOffRoute_cancelsPendingReroute() = runTest(dispatcher) {
        startNorthRoute()
        viewModel.onUserLocationFix(fixAt(eastOf(routeStart, 16.0), heading = 90f))
        assertTrue(viewModel.navigationState.value!!.isOffRoute)

        // Ending navigation before the reroute job runs cancels it, so no request is made.
        viewModel.onEndNavigation()
        runCurrent()

        assertEquals("no reroute request after navigation ends", 1, routing.calls.size)
        assertNull(viewModel.navigationState.value)
    }

    @Test
    fun reroute_keepsAvoidHighwaysPreference() = runTest(dispatcher) {
        routing.routes = listOf(
            routeWithHighway("route-0", distanceMeters = 5000.0, durationSeconds = 300.0),
            routeWithSteps("route-1", distanceMeters = 5600.0, durationSeconds = 360.0),
        )
        viewModel.onUserLocationChanged(routeStart)
        viewModel.onPlaceSelected(testPlace())
        runCurrent()
        viewModel.onAvoidHighwaysChanged(true)
        viewModel.onStartNavigation()
        assertEquals("route-1", (viewModel.routeState.value as RouteUiState.Ready).preview.selectedRouteId)

        val off = eastOf(routeStart, 16.0)
        val streetReroute = rerouteRouteFrom(off, id = "reroute-street")
        val highwayReroute = streetReroute.copy(
            id = "reroute-highway",
            steps = streetReroute.steps.map { step ->
                if (step.id == "new-step-1") step.copy(roadName = "Santa Monica Freeway", ref = "I 10") else step
            },
        )
        routing.routes = listOf(highwayReroute, streetReroute)
        viewModel.onUserLocationFix(fixAt(off, heading = 90f))
        runCurrent()

        val ready = viewModel.routeState.value as RouteUiState.Ready
        assertTrue(ready.preferences.avoidHighways)
        assertEquals("reroute-street", ready.preview.selectedRouteId)
        assertEquals("reroute-street", ready.preview.selectedRoute.id)
        assertEquals("Turn left onto New Avenue", viewModel.navigationState.value!!.step!!.instruction)
    }
}
