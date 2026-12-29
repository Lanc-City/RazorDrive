package com.razor.drive.ui.search

import androidx.lifecycle.viewModelScope
import com.razor.drive.FakePlaceSearchService
import com.razor.drive.FakeRoutingService
import com.razor.drive.FakeSettingsRepository
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.model.AppSettings
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import com.razor.drive.testPlace
import com.razor.drive.testRoute
import java.io.IOException
import java.net.SocketTimeoutException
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
    private val now = 1_700_000_000_000L
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = SearchViewModel(
            placeSearchRepository = PlaceSearchRepository(google, photon, nominatim),
            routingService = routing,
            settingsRepository = settings,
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
    fun movingMapCenter_researchesWithNewBiasAfterDebounce() = runTest(dispatcher) {
        photon.results = listOf(testPlace())
        collectUiState()

        focusAndType("blue")
        advanceTimeBy(350)
        runCurrent()
        assertEquals(1, photon.calls.size)

        val newCenter = GeoPoint(34.05, -118.24)
        viewModel.onMapCenterChanged(newCenter)
        advanceTimeBy(150)
        runCurrent()
        assertEquals("bias change must be debounced too", 1, photon.calls.size)

        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, photon.calls.size)
        assertEquals(newCenter, photon.calls[1].second)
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
    fun movingUserLocation_researchesOpenPanelWithNewGpsBias() = runTest(dispatcher) {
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

        viewModel.onUserLocationChanged(second)
        advanceTimeBy(350)
        runCurrent()

        assertEquals(2, photon.calls.size)
        assertEquals(second, photon.calls[1].second)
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
}
