package com.razor.drive.ui.map

import androidx.lifecycle.viewModelScope
import com.razor.drive.FakeAlertVoice
import com.razor.drive.FakeDeFlockCameraRepository
import com.razor.drive.FakeLocationSeedStore
import com.razor.drive.FakeLocationSource
import com.razor.drive.FakeMapStyleAssetSource
import com.razor.drive.FakeRoadAlertRepository
import com.razor.drive.FakeSettingsRepository
import com.razor.drive.FakeSpeedLimitRepository
import com.razor.drive.data.location.LocationFix
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.DriveState
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.TrafficJam
import com.razor.drive.testAlert
import com.razor.drive.testCamera
import com.razor.drive.testJam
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val settings = FakeSettingsRepository()
    private val locationSource = FakeLocationSource()
    private val alerts = FakeRoadAlertRepository()
    private val deFlock = FakeDeFlockCameraRepository()
    private val speedLimit = FakeSpeedLimitRepository()
    private val voice = FakeAlertVoice()
    private var now = 1_700_000_000_000L
    private lateinit var viewModel: MapViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = MapViewModel(
            settingsRepository = settings,
            styleAssetSource = FakeMapStyleAssetSource(),
            locationSource = locationSource,
            alertRepository = alerts,
            deFlockRepository = deFlock,
            speedLimitRepository = speedLimit,
            alertVoice = voice,
            nowMillis = { now },
        )
    }

    @After
    fun tearDown() {
        // Stop GPS collection and stateIn jobs so nothing resumes on Main after resetMain.
        viewModel.stopLocationUpdates()
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    /**
     * Keeps the [MapViewModel.uiState] flow active, as the map screen does. Waits until the style JSON
     * arrives from its real IO thread, so later state updates reach [MapViewModel.uiState] at once.
     */
    private fun TestScope.collectUiState() {
        backgroundScope.launch { viewModel.uiState.collect {} }
        runCurrent()
        val deadline = System.currentTimeMillis() + 5_000L
        while (viewModel.uiState.value.styleJson == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L)
            runCurrent()
        }
    }

    /** Builds a MapViewModel whose style and seed loads run on the test dispatcher. */
    private fun seededViewModel(seedStore: FakeLocationSeedStore): MapViewModel = MapViewModel(
        settingsRepository = settings,
        styleAssetSource = FakeMapStyleAssetSource(),
        locationSource = locationSource,
        alertRepository = alerts,
        deFlockRepository = deFlock,
        speedLimitRepository = speedLimit,
        alertVoice = voice,
        nowMillis = { now },
        locationSeedStore = seedStore,
        ioDispatcher = dispatcher,
    )

    @Test
    fun savedLocationSeed_setsInitialCameraAndPuckBeforeAnyFreshFix() = runTest(dispatcher) {
        val cached = LocationFix(
            coordinate = GeoPoint(39.9626, -76.7277),
            accuracyMeters = 12f,
            speedMph = 25f,
            headingDegrees = 90f,
        )
        val seeded = seededViewModel(FakeLocationSeedStore(cached))
        backgroundScope.launch { seeded.uiState.collect {} }
        runCurrent()
        seeded.startLocationUpdates()
        runCurrent()

        val state = seeded.uiState.value
        assertEquals(cached.coordinate, state.driveState.fix)
        assertEquals(cached.coordinate, state.userLocation?.coordinate)
        assertEquals(0f, state.driveState.speedMph)
        assertEquals(0f, state.userLocation?.speedMph)
        assertEquals(90f, state.driveState.headingDegrees)
        assertTrue(state.styleJson != null)
        seeded.stopLocationUpdates()
        seeded.viewModelScope.cancel()
    }

    @Test
    fun platformLastKnownSeed_isUsedWhenNoSavedSeedExists() = runTest(dispatcher) {
        val platformFix = LocationFix(
            coordinate = GeoPoint(40.0, -75.0),
            accuracyMeters = 30f,
            speedMph = 12f,
            headingDegrees = null,
        )
        locationSource.seedFix = platformFix
        val seeded = seededViewModel(FakeLocationSeedStore())
        backgroundScope.launch { seeded.uiState.collect {} }
        seeded.startLocationUpdates()
        runCurrent()

        assertEquals(platformFix.coordinate, seeded.uiState.value.driveState.fix)
        assertEquals(platformFix.coordinate, seeded.uiState.value.userLocation?.coordinate)
        assertEquals(0f, seeded.uiState.value.driveState.speedMph)
        seeded.stopLocationUpdates()
        seeded.viewModelScope.cancel()
    }

    @Test
    fun freshFix_replacesSavedSeedAndIsSavedForNextStart() = runTest(dispatcher) {
        val cached = LocationFix(GeoPoint(39.9626, -76.7277), 12f, 0f, 90f)
        val seedStore = FakeLocationSeedStore(cached)
        val seeded = seededViewModel(seedStore)
        backgroundScope.launch { seeded.uiState.collect {} }
        seeded.startLocationUpdates()
        runCurrent()

        val fresh = LocationFix(GeoPoint(39.9500, -76.7300), 5f, 30f, 180f)
        locationSource.emit(fresh)
        runCurrent()

        assertEquals(fresh.coordinate, seeded.uiState.value.driveState.fix)
        assertEquals(fresh.speedMph, seeded.uiState.value.driveState.speedMph)
        assertEquals(fresh.coordinate, seeded.uiState.value.userLocation?.coordinate)
        assertEquals(listOf(fresh), seedStore.writes)
        seeded.stopLocationUpdates()
        seeded.viewModelScope.cancel()
    }

    @Test
    fun beforeAnyFix_thereIsNoUserLocationAndNoDriveFix() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()

        assertNull(viewModel.uiState.value.userLocation)
        assertNull(viewModel.uiState.value.driveState.fix)
        assertEquals(1, locationSource.activeCollectors)
        // Stop polling so the virtual-time scheduler can go idle at the end of the test.
        viewModel.stopLocationUpdates()
    }

    @Test
    fun realFix_updatesUserLocationAndDriveState() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val paris = GeoPoint(48.8584, 2.2945)

        locationSource.emit(
            LocationFix(coordinate = paris, accuracyMeters = 6f, speedMph = 32f, headingDegrees = 95f),
        )
        runCurrent()

        val state = viewModel.uiState.value
        val userLocation = state.userLocation!!
        assertEquals(paris, userLocation.coordinate)
        assertEquals(6f, userLocation.accuracyMeters, 0f)
        assertEquals(32f, userLocation.speedMph, 0f)
        assertEquals(95f, userLocation.headingDegrees!!, 0f)
        assertEquals(DriveState(fix = paris, speedMph = 32f, headingDegrees = 95f), state.driveState)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun fixWithoutBearing_keepsPreviousHeadingForDrivingView() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val first = GeoPoint(48.8584, 2.2945)
        val second = GeoPoint(48.8600, 2.3000)
        locationSource.emit(LocationFix(first, accuracyMeters = 5f, speedMph = 30f, headingDegrees = 120f))
        runCurrent()

        locationSource.emit(LocationFix(second, accuracyMeters = 5f, speedMph = 30f, headingDegrees = null))
        runCurrent()

        val state = viewModel.uiState.value
        assertNull(state.userLocation!!.headingDegrees)
        assertEquals(120f, state.driveState.headingDegrees, 0f)
        assertEquals(second, state.driveState.fix)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun stopLocationUpdates_endsCollectionAndKeepsLastFix() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val paris = GeoPoint(48.8584, 2.2945)
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()

        viewModel.stopLocationUpdates()
        runCurrent()

        assertEquals(0, locationSource.activeCollectors)
        assertEquals(paris, viewModel.uiState.value.driveState.fix)
    }

    @Test
    fun startLocationUpdates_twice_keepsOneCollection() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.startLocationUpdates()
        runCurrent()

        assertEquals(1, locationSource.activeCollectors)
        // Stop polling so the virtual-time scheduler can go idle at the end of the test.
        viewModel.stopLocationUpdates()
    }

    @Test
    fun recenterAndMapCenter_areReportedSeparatelyFromUserLocation() = runTest(dispatcher) {
        collectUiState()
        val center = GeoPoint(40.0, -74.0)
        viewModel.onMapCenterChanged(center)
        viewModel.onRecenterRequested()
        runCurrent()

        assertEquals(center, viewModel.uiState.value.mapCenter)
        assertEquals(1, viewModel.uiState.value.recenterRequest)
        assertNull(viewModel.uiState.value.userLocation)
    }

    @Test
    fun setNavigating_marksDriveStateForCameraAndClearsItOnEnd() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val paris = GeoPoint(48.8584, 2.2945)
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = 90f))
        runCurrent()

        viewModel.setNavigating(true)
        runCurrent()
        val navigating = viewModel.uiState.value.driveState
        assertTrue(navigating.isNavigating)
        assertEquals(paris, navigating.fix)
        assertEquals(90f, navigating.headingDegrees, 0f)

        viewModel.setNavigating(false)
        runCurrent()
        assertFalse(viewModel.uiState.value.driveState.isNavigating)
        assertEquals(paris, viewModel.uiState.value.driveState.fix)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun newFixDuringNavigation_keepsNavigationFlag() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.setNavigating(true)
        runCurrent()
        val moved = GeoPoint(48.8600, 2.3000)

        locationSource.emit(LocationFix(moved, accuracyMeters = 5f, speedMph = 20f, headingDegrees = 100f))
        runCurrent()

        val state = viewModel.uiState.value.driveState
        assertTrue(state.isNavigating)
        assertEquals(moved, state.fix)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alerts_loadForUserLocationAndFilterImmediatelyWithSwitches() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(
                testAlert("police-1", RoadAlertCategory.POLICE),
                testAlert("camera-1", RoadAlertCategory.SPEED_CAMERA),
                testAlert("crash-1", RoadAlertCategory.CRASH),
                testAlert("roadworks-1", RoadAlertCategory.ROADWORKS),
            ),
            jams = listOf(testJam("jam-1")),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val paris = GeoPoint(48.8584, 2.2945)
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals(1, alerts.refreshes.size)
        val refresh = alerts.refreshes.single()
        assertEquals(paris.latitude, refresh.center.latitude, 1e-9)
        assertEquals(paris.longitude, refresh.center.longitude, 1e-9)
        assertTrue(refresh.includeAlerts)
        assertTrue(refresh.includeTraffic)
        assertEquals(4, viewModel.uiState.value.alerts.size)
        assertEquals(listOf("jam-1"), viewModel.uiState.value.trafficJams.map { it.id })

        settings.settings.value = settings.settings.value.copy(alertPolice = false)
        runCurrent()
        assertEquals(listOf("crash-1", "roadworks-1"), viewModel.uiState.value.alerts.map { it.id })
        assertEquals("filtering must not wait for a new fetch", 1, alerts.refreshes.size)

        settings.settings.value = settings.settings.value.copy(alertTrafficJams = false)
        runCurrent()
        assertTrue(viewModel.uiState.value.trafficJams.isEmpty())

        settings.settings.value = settings.settings.value.copy(alertsEnabled = false)
        runCurrent()
        assertTrue(viewModel.uiState.value.alerts.isEmpty())
        assertTrue(viewModel.uiState.value.trafficJams.isEmpty())
        assertEquals(1, alerts.clearCount)

        settings.settings.value = settings.settings.value.copy(alertsEnabled = true)
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertEquals(listOf("crash-1", "roadworks-1"), viewModel.uiState.value.alerts.map { it.id })
        viewModel.stopLocationUpdates()
    }

    @Test
    fun closureAndTrafficJamSwitches_filterEachCategoryIndependently() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(
                testAlert("closure-1", RoadAlertCategory.CLOSURE),
                testAlert("hazard-1", RoadAlertCategory.HAZARD),
            ),
            jams = listOf(testJam("jam-1")),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()

        assertEquals(listOf("closure-1", "hazard-1"), viewModel.uiState.value.alerts.map { it.id })
        assertEquals(listOf("jam-1"), viewModel.uiState.value.trafficJams.map { it.id })
        viewModel.onAlertTapped(AlertTap("closure-1", RoadAlertCategory.CLOSURE))
        runCurrent()
        assertEquals("closure-1", viewModel.uiState.value.selectedAlert?.id)

        // Turning closures off hides only closure reports and closes the open closure card.
        settings.settings.value = settings.settings.value.copy(alertClosures = false)
        runCurrent()
        assertEquals(listOf("hazard-1"), viewModel.uiState.value.alerts.map { it.id })
        assertNull("the open closure card closes when closures are switched off", viewModel.uiState.value.selectedAlert)
        assertEquals("traffic jam lines stay visible", listOf("jam-1"), viewModel.uiState.value.trafficJams.map { it.id })

        // Turning closures on and traffic jams off shows closure reports and hides only the lines.
        settings.settings.value = settings.settings.value.copy(alertClosures = true, alertTrafficJams = false)
        runCurrent()
        assertEquals(listOf("closure-1", "hazard-1"), viewModel.uiState.value.alerts.map { it.id })
        assertTrue("traffic jam lines hide when traffic jams are switched off", viewModel.uiState.value.trafficJams.isEmpty())
        viewModel.stopLocationUpdates()
    }

    @Test
    fun stoppedCarsSwitch_filtersOnlyStoppedCarHazardsAndClosesItsCard() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(
                testAlert("stopped-1", RoadAlertCategory.HAZARD, subtype = RoadAlertSubtype.CAR_STOPPED),
                testAlert("hazard-1", RoadAlertCategory.HAZARD),
                testAlert("closure-1", RoadAlertCategory.CLOSURE),
            ),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()
        assertEquals(
            listOf("stopped-1", "hazard-1", "closure-1"),
            viewModel.uiState.value.alerts.map { it.id },
        )

        viewModel.onAlertTapped(AlertTap("stopped-1", RoadAlertCategory.HAZARD))
        runCurrent()
        assertEquals("stopped-1", viewModel.uiState.value.selectedAlert?.id)

        // Turning stopped cars off hides only that subtype and closes its open card.
        settings.settings.value = settings.settings.value.copy(alertStoppedCars = false)
        runCurrent()
        assertEquals(listOf("hazard-1", "closure-1"), viewModel.uiState.value.alerts.map { it.id })
        assertNull("the open stopped-car card closes when its switch is off", viewModel.uiState.value.selectedAlert)

        // General hazards and closures stay on the Hazards and Road closures switches.
        settings.settings.value = settings.settings.value.copy(alertStoppedCars = true, alertHazards = false)
        runCurrent()
        assertEquals(listOf("closure-1"), viewModel.uiState.value.alerts.map { it.id })

        settings.settings.value = settings.settings.value.copy(alertHazards = true)
        runCurrent()
        assertEquals(
            "turning both switches back on restores the stopped car",
            listOf("stopped-1", "hazard-1", "closure-1"),
            viewModel.uiState.value.alerts.map { it.id },
        )
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alertNotThere_hidesReportSendsItToWazeAndClosesCard() = runTest(dispatcher) {
        val closure = testAlert("closure-1", RoadAlertCategory.CLOSURE)
        val crash = testAlert("crash-1", RoadAlertCategory.CRASH)
        alerts.feed = AlertFeed(alerts = listOf(closure, crash), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()
        assertEquals(listOf("closure-1", "crash-1"), viewModel.uiState.value.alerts.map { it.id })

        viewModel.onAlertTapped(AlertTap("closure-1", RoadAlertCategory.CLOSURE))
        runCurrent()
        assertEquals("closure-1", viewModel.uiState.value.selectedAlert?.id)

        viewModel.onAlertNotThere("closure-1")
        runCurrent()
        assertEquals("the report is hidden at once", listOf("crash-1"), viewModel.uiState.value.alerts.map { it.id })
        assertNull("the open card closes", viewModel.uiState.value.selectedAlert)
        assertEquals("Waze gets one Not there report", listOf("closure-1"), alerts.notThereRequests)
        assertEquals("the dismissal is saved on the device", setOf("closure-1"), settings.dismissedAlerts.value)

        viewModel.onAlertNotThere("closure-1")
        runCurrent()
        assertEquals("an already hidden report is not sent again", 1, alerts.notThereRequests.size)

        // A later poll that still returns the stale report keeps it hidden.
        now += 60_000
        viewModel.onMapCenterChanged(GeoPoint(48.90, 2.35))
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertEquals(listOf("crash-1"), viewModel.uiState.value.alerts.map { it.id })
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alertNotThere_ignoresNonClosureReports() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(
                testAlert("police-1", RoadAlertCategory.POLICE),
                testAlert("closure-1", RoadAlertCategory.CLOSURE),
            ),
            jams = emptyList(),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        viewModel.onAlertNotThere("police-1")
        runCurrent()

        assertEquals(
            "a police report stays on the map",
            listOf("police-1", "closure-1"),
            viewModel.uiState.value.alerts.map { it.id },
        )
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)
        assertTrue("nothing is sent for a non-closure report", alerts.notThereRequests.isEmpty())
        assertTrue("nothing is saved for a non-closure report", settings.dismissedAlerts.value.isEmpty())
        viewModel.stopLocationUpdates()
    }

    @Test
    fun persistedDismissedClosure_staysHiddenAfterReload() = runTest(dispatcher) {
        settings.dismissedAlerts.value = setOf("closure-1")
        alerts.feed = AlertFeed(
            alerts = listOf(
                testAlert("closure-1", RoadAlertCategory.CLOSURE),
                testAlert("crash-1", RoadAlertCategory.CRASH),
            ),
            jams = emptyList(),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()

        assertEquals(
            "a saved Not there report stays hidden after the map reloads",
            listOf("crash-1"),
            viewModel.uiState.value.alerts.map { it.id },
        )
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alerts_useMapCenterWithoutFixAndRespectRateAndDistanceLimits() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val center = GeoPoint(48.8584, 2.2945)
        viewModel.onMapCenterChanged(center)
        runCurrent()

        assertEquals(1, alerts.refreshes.size)
        assertEquals(center, alerts.refreshes.single().center)

        now += 5_000
        val moved = GeoPoint(48.8584 + 0.03, 2.2945)
        viewModel.onMapCenterChanged(moved)
        runCurrent()
        assertEquals("requests must be at least 8 s apart", 1, alerts.refreshes.size)

        now += 4_000
        viewModel.onMapCenterChanged(moved)
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertEquals(moved, alerts.refreshes[1].center)

        now += 15_000
        viewModel.onMapCenterChanged(moved)
        runCurrent()
        assertEquals("standing still refreshes at most once a minute", 2, alerts.refreshes.size)

        now += 50_000
        viewModel.onMapCenterChanged(moved)
        runCurrent()
        assertEquals(3, alerts.refreshes.size)

        viewModel.stopLocationUpdates()
        now += 120_000
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("no requests after leaving the map", 3, alerts.refreshes.size)
    }

    @Test
    fun trafficJamsToggle_restoresCachedLinesAtOnceAndWakesTrafficRefresh() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE)),
            jams = listOf(testJam("jam-1")),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(48.8584, 2.2945))
        runCurrent()
        assertEquals(1, alerts.refreshes.size)
        assertEquals(listOf("jam-1"), viewModel.uiState.value.trafficJams.map { it.id })

        settings.settings.value = settings.settings.value.copy(alertTrafficJams = false)
        runCurrent()
        assertTrue(
            "turning traffic jams off must clear the lines at once",
            viewModel.uiState.value.trafficJams.isEmpty(),
        )

        // The next poll runs without traffic, and a feed with no jam lines keeps the cached ones.
        alerts.feed = AlertFeed(alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE)), jams = emptyList())
        now += 16_000
        viewModel.onMapCenterChanged(GeoPoint(48.90, 2.35))
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertFalse("a poll while traffic jams are off must not ask for traffic", alerts.refreshes.last().includeTraffic)
        assertTrue(viewModel.uiState.value.trafficJams.isEmpty())

        settings.settings.value = settings.settings.value.copy(alertTrafficJams = true)
        runCurrent()
        assertEquals(
            "turning traffic jams back on must show the cached lines without a new fetch",
            listOf("jam-1"),
            viewModel.uiState.value.trafficJams.map { it.id },
        )

        // The switch wakes the poll loop, which asks for traffic again on the next fetch.
        now += 16_000
        viewModel.onMapCenterChanged(GeoPoint(48.95, 2.40))
        runCurrent()
        assertEquals(3, alerts.refreshes.size)
        assertTrue("a poll while traffic jams are on must ask for traffic", alerts.refreshes.last().includeTraffic)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun trafficJamOnlySwitch_fetchesOnlyTheTrafficFeed() = runTest(dispatcher) {
        settings.settings.value = settings.settings.value.copy(
            alertPolice = false,
            alertCrashes = false,
            alertHazards = false,
            alertRoadworks = false,
            alertClosures = false,
            alertTrafficJams = true,
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val center = GeoPoint(48.8584, 2.2945)
        viewModel.onMapCenterChanged(center)
        runCurrent()

        assertEquals(1, alerts.refreshes.size)
        assertFalse(alerts.refreshes.single().includeAlerts)
        assertTrue(alerts.refreshes.single().includeTraffic)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun useWithoutGoogle_stopsWazeRequestsAndClearsReports() = runTest(dispatcher) {
        alerts.feed = AlertFeed(
            alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE)),
            jams = listOf(testJam("jam-1")),
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val paris = GeoPoint(48.8584, 2.2945)
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, alerts.refreshes.size)
        assertEquals(1, viewModel.uiState.value.alerts.size)

        settings.settings.value = settings.settings.value.copy(useWithoutGoogle = true)
        runCurrent()
        assertTrue(viewModel.uiState.value.alerts.isEmpty())
        assertTrue(viewModel.uiState.value.trafficJams.isEmpty())
        assertEquals(1, alerts.clearCount)

        now += 120_000
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("no Waze requests while Use without Google is on", 1, alerts.refreshes.size)

        settings.settings.value = settings.settings.value.copy(useWithoutGoogle = false)
        runCurrent()
        assertEquals("live Waze reports resume when the switch is off", 2, alerts.refreshes.size)
        assertEquals(1, viewModel.uiState.value.alerts.size)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alertTap_showsDetailsForTappedReportUntilDismissed() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val police = RoadAlert(
            id = "police-1",
            category = RoadAlertCategory.POLICE,
            location = GeoPoint(48.8580, 2.2940),
            roadName = "Avenue Anatole France",
            context = "Near Champ de Mars",
            description = "Speed trap",
            reporter = "wazer_1",
            reportedAtMillis = now - 600_000L,
            thumbsUpCount = 14,
        )
        val crash = testAlert("crash-1", RoadAlertCategory.CRASH)
        val jam = TrafficJam(
            id = "jam-1",
            level = 4,
            points = listOf(GeoPoint(48.8600, 2.3000), GeoPoint(48.8650, 2.3100)),
            street = "Quai Branly",
        )
        alerts.feed = AlertFeed(alerts = listOf(police, crash), jams = listOf(jam))
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertNull(viewModel.uiState.value.selectedAlert)

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        val details = viewModel.uiState.value.selectedAlert!!
        assertEquals("police-1", details.id)
        assertEquals(RoadAlertCategory.POLICE, details.category)
        assertEquals(police.location, details.location)
        assertEquals("Avenue Anatole France", details.roadName)
        assertEquals("Near Champ de Mars", details.context)
        assertEquals("Speed trap", details.description)
        assertEquals("wazer_1", details.reporter)
        assertEquals(now - 600_000L, details.reportedAtMillis)
        assertEquals(14, details.thumbsUpCount)
        val miles = details.distanceMilesFrom(paris)
        assertTrue("distance must be in miles from the user location, was $miles", miles in 0.01..0.1)

        viewModel.onAlertTapped(AlertTap("crash-1", RoadAlertCategory.CRASH))
        runCurrent()
        assertEquals(
            "tapping another alert must update the card at once",
            "crash-1",
            viewModel.uiState.value.selectedAlert?.id,
        )
        assertEquals(0, viewModel.uiState.value.selectedAlert?.thumbsUpCount)

        viewModel.onAlertTapped(AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM))
        runCurrent()
        val jamDetails = viewModel.uiState.value.selectedAlert!!
        assertEquals(RoadAlertCategory.TRAFFIC_JAM, jamDetails.category)
        assertEquals("Quai Branly", jamDetails.roadName)
        assertEquals(4, jamDetails.jamLevel)
        assertEquals(jam.points, jamDetails.jamPoints)

        viewModel.onAlertTapped(AlertTap("missing", RoadAlertCategory.POLICE))
        runCurrent()
        assertNull(viewModel.uiState.value.selectedAlert)

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)
        viewModel.onAlertDismissed()
        runCurrent()
        assertNull(viewModel.uiState.value.selectedAlert)
        assertEquals("selecting reports must not trigger new fetches", 1, alerts.refreshes.size)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alertThumbsUp_sendsConfirmationAndCountsOnlyAfterWazeAccepts() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val police = RoadAlert(
            id = "police-1",
            category = RoadAlertCategory.POLICE,
            location = GeoPoint(48.8580, 2.2940),
            thumbsUpCount = 14,
        )
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertEquals(14, viewModel.uiState.value.selectedAlert?.thumbsUpCount)
        assertTrue(viewModel.uiState.value.confirmedAlertIds.isEmpty())

        viewModel.onAlertThumbsUp("police-1")
        viewModel.onAlertThumbsUp("police-1")
        runCurrent()
        assertEquals("the alert id is sent once", listOf("police-1"), alerts.thumbsUpRequests)
        assertEquals("the count goes up only after Waze accepts", 15, viewModel.uiState.value.selectedAlert?.thumbsUpCount)
        assertEquals(setOf("police-1"), viewModel.uiState.value.confirmedAlertIds)
        assertTrue(viewModel.uiState.value.thumbsUpPendingIds.isEmpty())

        viewModel.onAlertThumbsUp("police-1")
        runCurrent()
        assertEquals("an accepted alert is never sent again", 1, alerts.thumbsUpRequests.size)
        assertEquals(15, viewModel.uiState.value.selectedAlert?.thumbsUpCount)

        // The next poll includes the vote Waze counted, so the local bump must not add twice.
        alerts.feed = AlertFeed(alerts = listOf(police.copy(thumbsUpCount = 15)), jams = emptyList())
        now += 60_000
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertEquals("the server count is not doubled", 15, viewModel.uiState.value.selectedAlert?.thumbsUpCount)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun alertThumbsUp_failureKeepsCountAndAllowsRetry() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val police = RoadAlert(
            id = "police-1",
            category = RoadAlertCategory.POLICE,
            location = GeoPoint(48.8580, 2.2940),
            thumbsUpCount = 14,
        )
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        alerts.thumbsUpResult = false
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        viewModel.onAlertThumbsUp("police-1")
        runCurrent()
        assertEquals("a rejected send leaves the count unchanged", 14, viewModel.uiState.value.selectedAlert?.thumbsUpCount)
        assertTrue(viewModel.uiState.value.confirmedAlertIds.isEmpty())
        assertTrue(viewModel.uiState.value.thumbsUpPendingIds.isEmpty())
        assertEquals(listOf("police-1"), alerts.thumbsUpRequests)

        alerts.thumbsUpResult = true
        viewModel.onAlertThumbsUp("police-1")
        runCurrent()
        assertEquals("a retry after a failure can still succeed", 15, viewModel.uiState.value.selectedAlert?.thumbsUpCount)
        assertEquals(setOf("police-1"), viewModel.uiState.value.confirmedAlertIds)
        assertEquals(listOf("police-1", "police-1"), alerts.thumbsUpRequests)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun drivingAlert_showsCompactPassivePopupAndTapInspectionReplacesIt() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // About 133 m north: inside the 143 m normal lead at 40 mph when heading north.
        val police = testAlert(
            "police-1",
            RoadAlertCategory.POLICE,
            GeoPoint(paris.latitude + 0.0012, paris.longitude),
        )
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals("a driving approach opens the compact passive card", "police-1", viewModel.uiState.value.passiveAlert?.id)
        assertNull("a passive pop-up does not open the tapped card", viewModel.uiState.value.selectedAlert)

        viewModel.onPassiveAlertDismissed()
        runCurrent()
        assertNull(viewModel.uiState.value.passiveAlert)

        // Leaving and approaching again re-arms the pop-up, and a tap clears it.
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.05, paris.longitude), 5f, 40f, 0f))
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals("police-1", viewModel.uiState.value.passiveAlert?.id)

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertNull("tapping a report closes the passive pop-up", viewModel.uiState.value.passiveAlert)
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun selectedAlert_closesWhenFilteredOutOrGoneFromFeed() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val fullFeed = AlertFeed(
            alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE), testAlert("crash-1", RoadAlertCategory.CRASH)),
            jams = listOf(testJam("jam-1")),
        )
        alerts.feed = fullFeed
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 0f, headingDegrees = null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, alerts.refreshes.size)

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)

        settings.settings.value = settings.settings.value.copy(alertPolice = false)
        runCurrent()
        assertNull(viewModel.uiState.value.selectedAlert)

        settings.settings.value = settings.settings.value.copy(alertPolice = true)
        runCurrent()
        assertNull("re-enabling a category must not reopen a closed card", viewModel.uiState.value.selectedAlert)

        viewModel.onAlertTapped(AlertTap("crash-1", RoadAlertCategory.CRASH))
        runCurrent()
        assertEquals("crash-1", viewModel.uiState.value.selectedAlert?.id)

        alerts.feed = AlertFeed(alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE)), jams = listOf(testJam("jam-1")))
        now += 60_000
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(2, alerts.refreshes.size)
        assertNull("a report that drops out of the feed must close the card", viewModel.uiState.value.selectedAlert)

        alerts.feed = fullFeed
        now += 60_000
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(3, alerts.refreshes.size)
        assertNull("a report that returns later must not reopen the card", viewModel.uiState.value.selectedAlert)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun deFlockCameras_loadAndWarnOnceInsideThreshold() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // Near is about 111 m ahead (inside the 143 m lead at 40 mph); middle is about 2.3 km away.
        val near = testCamera("deflock_near", GeoPoint(paris.latitude + 0.001, paris.longitude))
        val middle = testCamera("deflock_middle", GeoPoint(paris.latitude + 0.021, paris.longitude))
        deFlock.cameras = listOf(near, middle)
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 40f, headingDegrees = 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals(listOf(near, middle), viewModel.uiState.value.deFlockCameras)
        assertEquals(paris, deFlock.requests.first())
        assertEquals("the nearest camera in range warns once", listOf("deflock_near"), voice.announcedCameras.map { it.id })

        // More location updates near the same camera do not repeat the warning.
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.0005, paris.longitude), 5f, 40f, 0f))
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(1, voice.announcedCameras.size)

        // Driving far past the camera forgets it, so a new approach warns again.
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.03, paris.longitude), 5f, 40f, 0f))
        runCurrent()
        assertEquals("a camera behind or far away does not warn", 1, voice.announcedCameras.size)
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(listOf("deflock_near", "deflock_near"), voice.announcedCameras.map { it.id })
        viewModel.stopLocationUpdates()
    }

    @Test
    fun cameraVoiceAndDeFlockSwitches_controlWarningsAndPins() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // About 111 m north: inside the 143 m normal lead at 40 mph heading north.
        val near = testCamera("deflock_1", GeoPoint(paris.latitude + 0.001, paris.longitude))
        deFlock.cameras = listOf(near)
        settings.settings.value = settings.settings.value.copy(alertVoiceEnabled = false)
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(near), viewModel.uiState.value.deFlockCameras)
        assertTrue("voice switch off silences the warning", voice.announcedCameras.isEmpty())

        // Turning voice back on warns for the camera that is already in range.
        settings.settings.value = settings.settings.value.copy(alertVoiceEnabled = true)
        runCurrent()
        assertEquals(listOf("deflock_1"), voice.announcedCameras.map { it.id })

        // Turning DeFlock off clears the pins, clears the cache, and stops warnings.
        settings.settings.value = settings.settings.value.copy(deFlockEnabled = false)
        runCurrent()
        assertTrue(viewModel.uiState.value.deFlockCameras.isEmpty())
        assertEquals(1, deFlock.clearCount)
        voice.announcedCameras.clear()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue("no warnings while DeFlock is off", voice.announcedCameras.isEmpty())

        // Turning DeFlock back on loads the cameras at once and warns once for the approach.
        settings.settings.value = settings.settings.value.copy(deFlockEnabled = true)
        runCurrent()
        assertEquals(listOf(near), viewModel.uiState.value.deFlockCameras)
        assertEquals(listOf("deflock_1"), voice.announcedCameras.map { it.id })
        viewModel.stopLocationUpdates()
    }

    @Test
    fun cameraTap_opensCardAndClosesWhenCameraRemoved() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val near = testCamera("deflock_1", GeoPoint(paris.latitude + 0.003, paris.longitude), operatorName = "SFPD")
        deFlock.cameras = listOf(near)
        alerts.feed = AlertFeed(alerts = listOf(testAlert("police-1", RoadAlertCategory.POLICE)), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 0f, null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(1, alerts.refreshes.size)

        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)

        viewModel.onCameraTapped("deflock_1")
        runCurrent()
        assertNull("opening a camera card closes the report card", viewModel.uiState.value.selectedAlert)
        assertEquals("deflock_1", viewModel.uiState.value.selectedCamera?.id)

        viewModel.onMapTapped()
        runCurrent()
        assertNull("a map tap outside the card closes the camera card", viewModel.uiState.value.selectedCamera)

        // Tapping a report clears the camera card, and the other way round.
        viewModel.onCameraTapped("deflock_1")
        runCurrent()
        viewModel.onAlertTapped(AlertTap("police-1", RoadAlertCategory.POLICE))
        runCurrent()
        assertNull(viewModel.uiState.value.selectedCamera)
        assertEquals("police-1", viewModel.uiState.value.selectedAlert?.id)
        viewModel.onCameraTapped("deflock_1")
        runCurrent()

        // Switching DeFlock off closes the camera card and clears the pins.
        settings.settings.value = settings.settings.value.copy(deFlockEnabled = false)
        runCurrent()
        assertTrue(viewModel.uiState.value.deFlockCameras.isEmpty())
        assertNull(viewModel.uiState.value.selectedCamera)
        settings.settings.value = settings.settings.value.copy(deFlockEnabled = true)
        runCurrent()
        assertEquals(listOf(near), viewModel.uiState.value.deFlockCameras)
        assertNull("re-enabling DeFlock must not reopen a closed camera card", viewModel.uiState.value.selectedCamera)

        // A camera that drops out of the next refresh closes the card.
        viewModel.onCameraTapped("deflock_1")
        runCurrent()
        assertEquals("deflock_1", viewModel.uiState.value.selectedCamera?.id)
        deFlock.cameras = emptyList()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(emptyList<DeFlockCamera>(), viewModel.uiState.value.deFlockCameras)
        assertNull("a camera gone from the feed must close the card", viewModel.uiState.value.selectedCamera)

        // An unknown camera id never opens a card.
        viewModel.onCameraTapped("missing")
        runCurrent()
        assertNull(viewModel.uiState.value.selectedCamera)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun wazeAlerts_announceOnceInsideThresholdAndRespectCategorySwitches() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // Crash is about 70 m north and police about 111 m north, both inside the 143 m lead at 40 mph.
        val crash = testAlert("crash-1", RoadAlertCategory.CRASH, GeoPoint(paris.latitude + 0.00063, paris.longitude))
        val police = testAlert("police-1", RoadAlertCategory.POLICE, GeoPoint(paris.latitude + 0.001, paris.longitude))
        alerts.feed = AlertFeed(alerts = listOf(crash, police), jams = emptyList())
        settings.settings.value = settings.settings.value.copy(alertCrashes = false)
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf("police-1"), viewModel.uiState.value.alerts.map { it.id })
        assertEquals("only the enabled category warns", listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        assertEquals("a moving approach shows the passive card", "police-1", viewModel.uiState.value.passiveAlert?.id)

        // More location updates near the same alert do not repeat the warning.
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.0005, paris.longitude), 5f, 40f, 0f))
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(1, voice.announcedAlerts.size)

        // Enabling the crash category lets its nearby alert warn once.
        settings.settings.value = settings.settings.value.copy(alertCrashes = true)
        runCurrent()
        assertEquals(listOf("crash-1", "police-1"), viewModel.uiState.value.alerts.map { it.id })
        assertEquals(listOf(RoadAlertCategory.POLICE, RoadAlertCategory.CRASH), voice.announcedAlerts)
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(2, voice.announcedAlerts.size)

        // Driving far away forgets both alerts, so a new approach warns again, nearest first.
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.03, paris.longitude), 5f, 40f, 0f))
        runCurrent()
        assertEquals(2, voice.announcedAlerts.size)
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(
            listOf(RoadAlertCategory.POLICE, RoadAlertCategory.CRASH, RoadAlertCategory.CRASH, RoadAlertCategory.POLICE),
            voice.announcedAlerts,
        )
        viewModel.stopLocationUpdates()
    }

    @Test
    fun wazeAlerts_voiceSwitchAndAlertDistance_controlWarnings() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // About 190 m north. At 60 mph: Near leads about 161 m, Normal about 215 m, Early is capped at 250 m.
        val police = testAlert("police-1", RoadAlertCategory.POLICE, GeoPoint(paris.latitude + 0.0017, paris.longitude))
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        settings.settings.value = settings.settings.value.copy(
            alertVoiceEnabled = false,
            alertDistance = AlertDistance.NEAR,
        )
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 0f, null))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(police), viewModel.uiState.value.alerts)
        assertTrue("voice switch off silences Waze alert warnings", voice.announcedAlerts.isEmpty())

        // Voice on while stationary: still no warning, and the alert is not marked as delivered.
        settings.settings.value = settings.settings.value.copy(alertVoiceEnabled = true)
        runCurrent()
        assertTrue("a stationary car must not warn when voice turns on", voice.announcedAlerts.isEmpty())

        // Moving at 60 mph with Near timing: 190 m is outside the 161 m lead, so no warning yet.
        locationSource.emit(LocationFix(paris, 5f, 60f, 0f))
        runCurrent()
        assertTrue("the near lead must not warn at about 190 m at 60 mph", voice.announcedAlerts.isEmpty())

        // Normal timing gives about 215 m at 60 mph and announces the police alert once.
        settings.settings.value = settings.settings.value.copy(alertDistance = AlertDistance.NORMAL)
        runCurrent()
        assertEquals(listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        locationSource.emit(LocationFix(paris, 5f, 60f, 0f))
        runCurrent()
        assertEquals(1, voice.announcedAlerts.size)

        // Turning the Waze master switch off drops the feed and clears the notified set.
        settings.settings.value = settings.settings.value.copy(alertsEnabled = false)
        runCurrent()
        assertTrue(viewModel.uiState.value.alerts.isEmpty())
        voice.announcedAlerts.clear()
        locationSource.emit(LocationFix(paris, 5f, 60f, 0f))
        runCurrent()
        assertTrue("no Waze alert warnings while live reports are off", voice.announcedAlerts.isEmpty())

        // Turning live reports back on loads the feed and warns again for the new approach.
        settings.settings.value = settings.settings.value.copy(alertsEnabled = true)
        runCurrent()
        assertEquals(listOf(police), viewModel.uiState.value.alerts)
        assertEquals(listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun freeDriveAlerts_warnOnlyWhenMovingAheadAfterGuard_forWazeAndCameras() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        // Police is about 70 m north and the camera about 80 m north; both are inside the 100 m
        // minimum lead at 25 mph when the car heads north.
        val police = testAlert("police-1", RoadAlertCategory.POLICE, GeoPoint(paris.latitude + 0.00063, paris.longitude))
        val camera = testCamera("camera-1", GeoPoint(paris.latitude + 0.00072, paris.longitude))
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        deFlock.cameras = listOf(camera)
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 25f, 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS / 2
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(police), viewModel.uiState.value.alerts)
        assertEquals(listOf(camera), viewModel.uiState.value.deFlockCameras)
        assertTrue("the startup guard blocks Waze warnings", voice.announcedAlerts.isEmpty())
        assertTrue("the startup guard blocks camera warnings", voice.announcedCameras.isEmpty())
        assertNull(viewModel.uiState.value.passiveAlert)

        // The guard has passed, but a 1 mph fix is treated as stationary.
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        locationSource.emit(LocationFix(paris, 5f, 1f, 0f))
        runCurrent()
        assertTrue("a 1 mph fix does not warn", voice.announcedAlerts.isEmpty() && voice.announcedCameras.isEmpty())
        assertNull(viewModel.uiState.value.passiveAlert)

        // Moving with a valid bearing east while both items are north: 90 degrees off, so no warning.
        locationSource.emit(LocationFix(paris, 5f, 25f, 90f))
        runCurrent()
        assertTrue("alerts outside the heading cone do not warn", voice.announcedAlerts.isEmpty() && voice.announcedCameras.isEmpty())
        assertNull(viewModel.uiState.value.passiveAlert)

        // Moving north at 25 mph: both items are ahead within the tight window, so both warn.
        locationSource.emit(LocationFix(paris, 5f, 25f, 0f))
        runCurrent()
        assertEquals(listOf("camera-1"), voice.announcedCameras.map { it.id })
        assertEquals(listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        assertEquals("police-1", viewModel.uiState.value.passiveAlert?.id)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun activeRouteAlerts_warnForOnRouteItemsAhead_andIgnoreParallelBehindAndFarItems() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val route = DrivingRoute(
            id = "route-1",
            distanceMeters = 1_000.0,
            durationSeconds = 90.0,
            geometry = listOf(paris, GeoPoint(paris.latitude + 0.01, paris.longitude)),
        )
        val eastOffset = 0.0008 // about 65 m east at this latitude, outside the 30 m corridor
        val cameraOnRoute = testCamera("camera-on-route", GeoPoint(paris.latitude + 0.0012, paris.longitude))
        val cameraParallel = testCamera("camera-parallel", GeoPoint(paris.latitude + 0.0012, paris.longitude + eastOffset))
        val cameraBehind = testCamera("camera-behind", GeoPoint(paris.latitude - 0.0005, paris.longitude))
        val cameraFar = testCamera("camera-far", GeoPoint(paris.latitude + 0.003, paris.longitude))
        deFlock.cameras = listOf(cameraOnRoute, cameraParallel, cameraBehind, cameraFar)
        val wazeOnRoute = testAlert("waze-on-route", RoadAlertCategory.POLICE, GeoPoint(paris.latitude + 0.0011, paris.longitude))
        val wazeParallel = testAlert("waze-parallel", RoadAlertCategory.CRASH, GeoPoint(paris.latitude + 0.0011, paris.longitude + eastOffset))
        val wazeBehind = testAlert("waze-behind", RoadAlertCategory.POLICE, GeoPoint(paris.latitude - 0.0004, paris.longitude))
        val wazeFar = testAlert("waze-far", RoadAlertCategory.CRASH, GeoPoint(paris.latitude + 0.004, paris.longitude))
        alerts.feed = AlertFeed(alerts = listOf(wazeOnRoute, wazeParallel, wazeBehind, wazeFar), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.setNavigating(true)
        viewModel.setActiveRoute(route, traveledMeters = 0.0, offRoute = false)
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()

        assertEquals("only the camera on the route ahead warns", listOf("camera-on-route"), voice.announcedCameras.map { it.id })
        assertEquals("only the Waze report on the route ahead warns", listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        assertEquals("waze-on-route", viewModel.uiState.value.passiveAlert?.id)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun activeRouteAlerts_stayQuietWhileStationaryAtStart_thenWarnWhenMoving() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val route = DrivingRoute(
            id = "route-1",
            distanceMeters = 1_000.0,
            durationSeconds = 90.0,
            geometry = listOf(paris, GeoPoint(paris.latitude + 0.01, paris.longitude)),
        )
        val camera = testCamera("camera-1", GeoPoint(paris.latitude + 0.001, paris.longitude))
        val police = testAlert("police-1", RoadAlertCategory.POLICE, GeoPoint(paris.latitude + 0.0009, paris.longitude))
        deFlock.cameras = listOf(camera)
        alerts.feed = AlertFeed(alerts = listOf(police), jams = emptyList())
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        viewModel.setNavigating(true)
        viewModel.setActiveRoute(route, traveledMeters = 0.0, offRoute = false)
        locationSource.emit(LocationFix(paris, 5f, 0f, null))
        runCurrent()
        now += AlertApproachPolicy.STARTUP_GUARD_MILLIS
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(camera), viewModel.uiState.value.deFlockCameras)
        assertEquals(listOf(police), viewModel.uiState.value.alerts)
        assertTrue("a stationary car at the route start gets no Waze warning", voice.announcedAlerts.isEmpty())
        assertTrue("a stationary car at the route start gets no camera warning", voice.announcedCameras.isEmpty())
        assertNull(viewModel.uiState.value.passiveAlert)

        // A route progress refresh while still stationary also stays quiet.
        viewModel.setActiveRoute(route, traveledMeters = 0.0, offRoute = false)
        runCurrent()
        assertTrue(voice.announcedAlerts.isEmpty() && voice.announcedCameras.isEmpty())

        // Once the car moves on the route, both on-route items ahead warn.
        locationSource.emit(LocationFix(paris, 5f, 40f, 0f))
        runCurrent()
        assertEquals(listOf("camera-1"), voice.announcedCameras.map { it.id })
        assertEquals(listOf(RoadAlertCategory.POLICE), voice.announcedAlerts)
        assertEquals("police-1", viewModel.uiState.value.passiveAlert?.id)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun speedLimit_loadsAtFixAndUpdatesOnLaterFixes() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        assertNull("no limit before the first fix or map center", viewModel.uiState.value.speedLimitMph)
        val paris = GeoPoint(48.8584, 2.2945)
        speedLimit.limitMph = 25

        locationSource.emit(LocationFix(paris, accuracyMeters = 5f, speedMph = 30f, headingDegrees = null))
        runCurrent()

        assertEquals(25, viewModel.uiState.value.speedLimitMph)
        assertEquals(paris, speedLimit.requests.last())
        val moved = GeoPoint(48.8600, 2.3000)
        speedLimit.limitMph = 35
        locationSource.emit(LocationFix(moved, accuracyMeters = 5f, speedMph = 40f, headingDegrees = null))
        runCurrent()
        assertEquals(35, viewModel.uiState.value.speedLimitMph)
        assertEquals(moved, speedLimit.requests.last())

        speedLimit.limitMph = null
        locationSource.emit(LocationFix(GeoPoint(48.8700, 2.3100), accuracyMeters = 5f, speedMph = 20f, headingDegrees = null))
        runCurrent()
        assertNull("an unknown road limit clears the sign badge", viewModel.uiState.value.speedLimitMph)
        viewModel.stopLocationUpdates()
    }

    @Test
    fun speedLimit_usesMapCenterWithoutFixAndStopsAfterLeaving() = runTest(dispatcher) {
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        val center = GeoPoint(40.0, -74.0)
        speedLimit.limitMph = 30

        viewModel.onMapCenterChanged(center)
        runCurrent()
        assertEquals(30, viewModel.uiState.value.speedLimitMph)
        assertEquals(center, speedLimit.requests.last())
        val requestsBeforeStop = speedLimit.requests.size

        viewModel.stopLocationUpdates()
        now += 120_000
        advanceTimeBy(120_000)
        runCurrent()
        viewModel.onMapCenterChanged(GeoPoint(41.0, -75.0))
        runCurrent()
        assertEquals("no speed limit lookups after leaving the map", requestsBeforeStop, speedLimit.requests.size)
    }

    @Test
    fun trafficJams_neverTriggerVoiceWarnings() = runTest(dispatcher) {
        val paris = GeoPoint(48.8584, 2.2945)
        val jam = testJam(
            "jam-1",
            points = listOf(
                GeoPoint(paris.latitude + 0.001, paris.longitude),
                GeoPoint(paris.latitude + 0.002, paris.longitude),
            ),
        )
        alerts.feed = AlertFeed(alerts = emptyList(), jams = listOf(jam))
        collectUiState()
        viewModel.startLocationUpdates()
        runCurrent()
        locationSource.emit(LocationFix(paris, 5f, 0f, null))
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf(jam), viewModel.uiState.value.trafficJams)
        locationSource.emit(LocationFix(GeoPoint(paris.latitude + 0.001, paris.longitude), 5f, 0f, null))
        runCurrent()
        assertTrue("traffic jam lines are not announced", voice.announcedAlerts.isEmpty())
        viewModel.stopLocationUpdates()
    }
}
