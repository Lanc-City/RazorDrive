package com.razor.drive.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.MapStyleAssetSource
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.alerts.DeFlockCameraRepository
import com.razor.drive.data.alerts.RoadAlertRepository
import com.razor.drive.data.location.LocationFix
import com.razor.drive.data.location.LocationSeedStore
import com.razor.drive.data.location.LocationSource
import com.razor.drive.data.places.RoadNameRepository
import com.razor.drive.data.roads.SpeedLimitRepository
import com.razor.drive.data.voice.AlertVoice
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.AppSettings
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.UserLocation
import com.razor.drive.model.distanceMiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** UI state of the map screen. */
data class MapUiState(
    val settings: AppSettings = AppSettings(),
    val styleJson: String? = null,
    val driveState: DriveState = DriveState(),
    val recenterRequest: Int = 0,
    val mapCenter: GeoPoint? = null,
    /**
     * Latest device location, seeded from the saved last fix before the first fresh fix arrives,
     * or null while permission is missing or no fix exists.
     */
    val userLocation: UserLocation? = null,
    /** Live road reports that pass the alert switches, ready to draw as pins. */
    val alerts: List<RoadAlert> = emptyList(),
    /** Live traffic jam lines that pass the alert switches. */
    val trafficJams: List<TrafficJam> = emptyList(),
    /** Live report picked on the map for the full details card, or null when none is open. */
    val selectedAlert: AlertDetails? = null,
    /** Compact alert that popped while driving, or null when none is shown. */
    val passiveAlert: AlertDetails? = null,
    /** Ids of alerts the driver confirmed with the thumbs-up pill and Waze accepted. */
    val confirmedAlertIds: Set<String> = emptySet(),
    /** Ids of alerts with a thumbs-up request in flight. */
    val thumbsUpPendingIds: Set<String> = emptySet(),
    /** DeFlock cameras around the driver, ready to draw as pins; empty while the switch is off. */
    val deFlockCameras: List<DeFlockCamera> = emptyList(),
    /** DeFlock camera picked on the map for the details card, or null when no card is open. */
    val selectedCamera: DeFlockCamera? = null,
    /** Posted speed limit in miles per hour for the current road, or null when unknown. */
    val speedLimitMph: Int? = null,
    /** Reverse-geocoded name of the current road for free drive or off-route, or null when unknown. */
    val currentRoadName: String? = null,
)

/**
 * Owns the map screen state: map-related settings, the loaded style JSON, real device location for
 * the camera, puck, and alert queries, recenter requests, the current map center, live road reports
 * from [alertRepository], and DeFlock cameras from [deFlockRepository].
 *
 * The map only falls back to [com.razor.drive.model.DefaultLocation] through [CameraController] when
 * there is no device fix yet. While a fix exists, [MapUiState.driveState] and
 * [MapUiState.userLocation] carry the device coordinates only.
 *
 * Alert polling runs only while location updates are active and at least one alert category is
 * switched on. It asks for a window around the device location (map center when no fix exists), at
 * most once per [MIN_ALERT_REQUEST_INTERVAL_MILLIS] and at most every [ALERT_POLL_INTERVAL_MILLIS].
 * The switches filter [MapUiState.alerts] and [MapUiState.trafficJams] as soon as they change.
 *
 * DeFlock camera polling runs while location updates are active and the DeFlock switch is on. On
 * every location fix, [ProximityAlertTracker] checks the enabled DeFlock cameras and the enabled
 * Waze alerts against the driver, and [alertVoice] speaks a short warning once per camera or alert.
 * Both kinds use the shared [AlertApproachPolicy]: no warning while stationary or during the brief
 * start-up guard, a tight speed-scaled lead distance, a heading cone in free driving, and
 * projection onto the route ahead while navigating on an active route. Traffic jam lines are never
 * announced.
 *
 * The posted speed limit under the driver comes from [speedLimitRepository] while location updates
 * are active. Each fix wakes the lookup, and the repository reuses cached roads so the HUD updates
 * smoothly without a request on every fix.
 */
class MapViewModel(
    private val settingsRepository: SettingsRepository,
    styleAssetSource: MapStyleAssetSource,
    private val locationSource: LocationSource,
    private val alertRepository: RoadAlertRepository,
    private val deFlockRepository: DeFlockCameraRepository,
    private val speedLimitRepository: SpeedLimitRepository,
    private val alertVoice: AlertVoice,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val roadNameRepository: RoadNameRepository = RoadNameRepository.None,
    private val locationSeedStore: LocationSeedStore = LocationSeedStore.None,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val recenterRequests = MutableStateFlow(0)
    private val mapCenter = MutableStateFlow<GeoPoint?>(null)
    private val location = MutableStateFlow(LocationSnapshot())
    private val navigationActive = MutableStateFlow(false)
    private val alertFeed = MutableStateFlow(AlertFeed.EMPTY)
    private val dismissedAlertIds = MutableStateFlow<Set<String>>(emptySet())
    private val selectedAlertTap = MutableStateFlow<AlertTap?>(null)
    private val passiveAlertId = MutableStateFlow<String?>(null)
    private val confirmedAlertCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val thumbsUpPendingIds = MutableStateFlow<Set<String>>(emptySet())
    private val alertWake = Channel<Unit>(Channel.CONFLATED)
    private val deFlockCameras = MutableStateFlow<List<DeFlockCamera>>(emptyList())
    private val selectedCameraId = MutableStateFlow<String?>(null)
    private val cameraWake = Channel<Unit>(Channel.CONFLATED)
    private val cameraProximity = ProximityAlertTracker(nowMillis)
    private val alertProximity = ProximityAlertTracker(nowMillis)
    private val speedLimitMph = MutableStateFlow<Int?>(null)
    private val speedLimitWake = Channel<Unit>(Channel.CONFLATED)
    private val currentRoadName = MutableStateFlow<String?>(null)
    private val roadNameWake = Channel<Unit>(Channel.CONFLATED)

    // Active route supplied by the navigation layer. While the driver is on this route, alert
    // approach checks project candidates onto its line ahead of routeTraveledMeters.
    private var activeAlertRoute: DrivingRoute? = null
    private var activeAlertRoutePath: AlertRoutePath? = null
    private var activeRouteTraveledMeters: Double = 0.0
    private var activeRouteOffRoute: Boolean = false

    // Start of the startup guard: set by the first fix of each location or navigation session.
    private var approachStartedAtMillis: Long? = null

    private var locationJob: Job? = null
    private var alertJob: Job? = null
    private var deFlockJob: Job? = null
    private var speedLimitJob: Job? = null
    private var roadNameJob: Job? = null
    private var locationUpdatesActive: Boolean = false

    @Volatile
    private var alertCategories: Set<RoadAlertCategory> = emptySet()

    @Volatile
    private var deFlockEnabled: Boolean = true

    @Volatile
    private var alertVoiceEnabled: Boolean = true

    @Volatile
    private var alertDistance: AlertDistance = AlertDistance.NORMAL

    @Volatile
    private var alertStoppedCars: Boolean = true

    private val styleJson: Flow<String> = settingsRepository.settings
        .map { it.mapStyle }
        .distinctUntilChanged()
        .map(styleAssetSource::load)
        .flowOn(ioDispatcher)

    init {
        seedInitialLocation()
        viewModelScope.launch {
            settingsRepository.settings
                .map {
                    MapSafetyPrefs(
                        alertCategories = it.visibleAlertCategories,
                        alertStoppedCars = it.alertStoppedCars,
                        deFlockEnabled = it.deFlockEnabled,
                        alertVoiceEnabled = it.alertVoiceEnabled,
                        alertDistance = it.alertDistance,
                    )
                }
                .distinctUntilChanged()
                .collect(::onSafetyPrefsChanged)
        }
        viewModelScope.launch {
            try {
                settingsRepository.dismissedAlertIds.collect { ids ->
                    dismissedAlertIds.update { current -> current + ids }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep session-only Not there hides when stored hides cannot load.
            }
        }
    }

    /** Device location with the active navigation flag layered on the drive state. */
    private val driveInput: Flow<LocationSnapshot> = combine(location, navigationActive) { snapshot, navigating ->
        snapshot.copy(driveState = snapshot.driveState.copy(isNavigating = navigating))
    }

    /** Settings with the stored alert feed filtered by the alert switches and Not there reports. */
    private val settingsAndAlerts: Flow<Pair<AppSettings, AlertFeed>> = combine(
        settingsRepository.settings,
        alertFeed,
        dismissedAlertIds,
    ) { settings, feed, dismissed ->
        settings to AlertFeed(
            alerts = feed.alerts.filter { alert ->
                alert.category != RoadAlertCategory.TRAFFIC_JAM &&
                    alert.id !in dismissed &&
                    settings.isAlertVisible(alert)
            },
            jams = if (settings.isAlertCategoryVisible(RoadAlertCategory.TRAFFIC_JAM)) feed.jams else emptyList(),
        )
    }

    /** Settings, filtered reports, and the picked and passive reports resolved against them. */
    private val selectionState: Flow<AlertSelectionState> = combine(
        settingsAndAlerts,
        selectedAlertTap,
        passiveAlertId,
        confirmedAlertCounts,
        thumbsUpPendingIds,
    ) { (settings, feed), tap, passiveId, confirmedCounts, pendingIds ->
        AlertSelectionState(
            settings = settings,
            feed = feed,
            selected = tap?.resolveIn(feed)?.withThumbsUp(confirmedCounts),
            passive = passiveId?.let { id -> AlertTap(id, null).resolveIn(feed) }?.withThumbsUp(confirmedCounts),
            confirmedAlertIds = confirmedCounts.keys,
            thumbsUpPendingIds = pendingIds,
        )
    }

    /** DeFlock cameras filtered by the DeFlock switch, and the picked camera resolved against them. */
    private val cameraState: Flow<CameraSelectionState> = combine(
        settingsRepository.settings.map { it.deFlockEnabled }.distinctUntilChanged(),
        deFlockCameras,
        selectedCameraId,
    ) { enabled, cameras, selectedId ->
        val visible = if (enabled) cameras else emptyList()
        CameraSelectionState(cameras = visible, selected = visible.firstOrNull { it.id == selectedId })
    }

    /** Report selection and camera selection combined, so both cards never open together. */
    private val mapSelectionState: Flow<MapSelectionState> = combine(
        selectionState,
        cameraState,
    ) { alerts, cameras -> MapSelectionState(alertSelection = alerts, cameraSelection = cameras) }

    /** Recenter request count and map center boxed together for the UI state combine. */
    private val recenterAndCenter: Flow<Pair<Int, GeoPoint?>> = combine(
        recenterRequests,
        mapCenter,
    ) { recenter, center -> recenter to center }

    /** Posted speed limit and reverse-geocoded road name boxed together for the UI state combine. */
    private val speedLimitAndRoadName: Flow<Pair<Int?, String?>> = combine(
        speedLimitMph,
        currentRoadName,
    ) { limit, road -> limit to road }

    val uiState: StateFlow<MapUiState> = combine(
        mapSelectionState,
        styleJson,
        driveInput,
        speedLimitAndRoadName,
        recenterAndCenter,
    ) { selection, json, snapshot, speedAndRoad, recenterCenter ->
        val alertSelection = selection.alertSelection
        val (limit, roadName) = speedAndRoad
        MapUiState(
            settings = alertSelection.settings,
            styleJson = json,
            driveState = snapshot.driveState,
            recenterRequest = recenterCenter.first,
            mapCenter = recenterCenter.second,
            userLocation = snapshot.userLocation,
            alerts = alertSelection.feed.alerts,
            trafficJams = alertSelection.feed.jams,
            selectedAlert = alertSelection.selected,
            passiveAlert = alertSelection.passive,
            confirmedAlertIds = alertSelection.confirmedAlertIds,
            thumbsUpPendingIds = alertSelection.thumbsUpPendingIds,
            deFlockCameras = selection.cameraSelection.cameras,
            selectedCamera = selection.cameraSelection.selected,
            speedLimitMph = limit,
            currentRoadName = roadName,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = MapUiState(),
    )

    /**
     * Opens the map at the most recent saved fix, or at the platform's last known location when no
     * fix is saved, so the style and tiles load for the driver's area instead of the fallback
     * city. The read runs off the main thread and never waits for a fresh GPS fix. The first real
     * fix replaces the seed when it arrives.
     */
    private fun seedInitialLocation() {
        viewModelScope.launch {
            val seed = withContext(ioDispatcher) {
                locationSeedStore.read() ?: locationSource.lastKnownSeed()
            } ?: return@launch
            if (location.value.driveState.fix != null) return@launch
            location.value = LocationSnapshot(
                userLocation = UserLocation(
                    coordinate = seed.coordinate,
                    accuracyMeters = seed.accuracyMeters,
                    speedMph = 0f,
                    headingDegrees = seed.headingDegrees,
                ),
                driveState = DriveState(
                    fix = seed.coordinate,
                    speedMph = 0f,
                    headingDegrees = seed.headingDegrees ?: 0f,
                ),
            )
        }
    }

    /**
     * Starts fetching device location and, when alerts or DeFlock cameras are on, their poll loops.
     * Call from the screen's start lifecycle event. Does nothing when updates are already running.
     */
    fun startLocationUpdates() {
        locationUpdatesActive = true
        approachStartedAtMillis = null
        if (locationJob?.isActive != true) {
            locationJob = viewModelScope.launch {
                locationSource.locationUpdates().collect(::onLocationFix)
            }
        }
        ensureAlertJob(wake = false)
        ensureDeFlockJob(wake = false)
        ensureSpeedLimitJob()
        ensureRoadNameJob()
    }

    /**
     * Stops device location updates and live report polling. The last fix and the reports already
     * shown stay on the map until new data arrives after the next [startLocationUpdates].
     */
    fun stopLocationUpdates() {
        locationJob?.cancel()
        locationJob = null
        locationUpdatesActive = false
        alertJob?.cancel()
        alertJob = null
        deFlockJob?.cancel()
        deFlockJob = null
        speedLimitJob?.cancel()
        speedLimitJob = null
        roadNameJob?.cancel()
        roadNameJob = null
    }

    /** Re-engages camera following. */
    fun onRecenterRequested() {
        recenterRequests.update { it + 1 }
    }

    /**
     * Records the current map center. It is the route origin fallback and the alert and camera query
     * center while no device fix exists. A pan wakes the pollers so new data loads right away.
     */
    fun onMapCenterChanged(center: GeoPoint) {
        mapCenter.value = center
        if (alertJob?.isActive == true) alertWake.trySend(Unit)
        if (deFlockJob?.isActive == true) cameraWake.trySend(Unit)
        if (speedLimitJob?.isActive == true) speedLimitWake.trySend(Unit)
        if (roadNameJob?.isActive == true) roadNameWake.trySend(Unit)
    }

    /**
     * Marks whether turn-by-turn navigation is active. While active, the camera stays in the
     * tilted 3D heading-up driving view and follows the puck even when the user is not moving.
     * Starting navigation re-arms the alert startup guard at the next fix, so alerts do not fire
     * at the first instant of guidance. Ending navigation clears the active alert route.
     */
    fun setNavigating(active: Boolean) {
        val wasActive = navigationActive.value
        navigationActive.value = active
        if (active && !wasActive) {
            approachStartedAtMillis = null
        }
        if (!active) {
            activeAlertRoute = null
            activeAlertRoutePath = null
            activeRouteTraveledMeters = 0.0
            activeRouteOffRoute = false
        }
    }

    /**
     * Supplies the active guidance route and forward progress for alert checks. Pass null when no
     * route is active. While a route is active and the driver is on it, cameras and Waze alerts are
     * projected onto the route line and only those on the route ahead can warn. While off-route,
     * the old line is ignored and the free-driving heading check applies.
     */
    fun setActiveRoute(route: DrivingRoute?, traveledMeters: Double, offRoute: Boolean) {
        if (route !== activeAlertRoute) {
            activeAlertRoute = route
            activeAlertRoutePath = route?.let { AlertRoutePath(it.geometry) }
        }
        activeRouteTraveledMeters = traveledMeters
        activeRouteOffRoute = offRoute
        evaluateCameraProximity()
        evaluateAlertProximity()
    }

    /** Opens the full details card for the live report the user tapped, or updates it to another report. */
    fun onAlertTapped(tap: AlertTap) {
        selectedAlertTap.value = tap
        selectedCameraId.value = null
        passiveAlertId.value = null
    }

    /** Closes the live report details card. */
    fun onAlertDismissed() {
        selectedAlertTap.value = null
    }

    /**
     * Sends an anonymous thumbs-up for [alertId] to Waze. The count goes up by one only after
     * Waze accepts it. A failed send leaves the count unchanged so the driver can try again, and
     * an accepted alert is never sent a second time.
     */
    fun onAlertThumbsUp(alertId: String) {
        if (alertId.isBlank()) return
        if (alertId in confirmedAlertCounts.value || alertId in thumbsUpPendingIds.value) return
        val baselineCount = alertFeed.value.alerts.firstOrNull { it.id == alertId }?.thumbsUpCount ?: 0
        thumbsUpPendingIds.update { ids -> ids + alertId }
        viewModelScope.launch {
            val accepted = try {
                alertRepository.thumbsUp(alertId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            } finally {
                thumbsUpPendingIds.update { ids -> ids - alertId }
            }
            if (accepted) {
                confirmedAlertCounts.update { counts -> counts + (alertId to baselineCount) }
            }
        }
    }

    /**
     * Tells Waze that the report [alertId] is not there, as the Waze "Not there" button does.
     * Only road closures have this action. The report is hidden at once on the map and in the
     * cards, the hide is saved on the device, and the report stays hidden even when Waze cannot
     * accept it, such as for a feed-only closure.
     */
    fun onAlertNotThere(alertId: String) {
        if (alertId.isBlank() || alertId in dismissedAlertIds.value) return
        val alert = alertFeed.value.alerts.firstOrNull { it.id == alertId }
        if (alert != null && !alert.category.showsNotThereButton()) return
        dismissedAlertIds.update { ids -> ids + alertId }
        selectedAlertTap.update { tap -> tap?.takeIf { it.id != alertId } }
        passiveAlertId.update { id -> id?.takeIf { it != alertId } }
        viewModelScope.launch {
            try {
                settingsRepository.dismissAlert(alertId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The report stays hidden for this session even when saving fails.
            }
            try {
                alertRepository.notThere(alertId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The report stays hidden even when the send fails.
            }
        }
    }

    /** Closes the compact alert that popped while driving. */
    fun onPassiveAlertDismissed() {
        passiveAlertId.value = null
    }

    /** Opens the details card for the DeFlock camera the user tapped, and closes any report card. */
    fun onCameraTapped(cameraId: String) {
        selectedCameraId.value = cameraId
        selectedAlertTap.value = null
        passiveAlertId.value = null
    }

    /** Closes the DeFlock camera details card. */
    fun onCameraDismissed() {
        selectedCameraId.value = null
    }

    /** Closes any open alert or camera details card after a tap on the map outside it. */
    fun onMapTapped() {
        onAlertDismissed()
        onCameraDismissed()
    }

    private fun onLocationFix(fix: LocationFix) {
        if (approachStartedAtMillis == null) approachStartedAtMillis = nowMillis()
        val previous = location.value
        location.value = LocationSnapshot(
            userLocation = UserLocation(
                coordinate = fix.coordinate,
                accuracyMeters = fix.accuracyMeters,
                speedMph = fix.speedMph,
                headingDegrees = fix.headingDegrees,
            ),
            driveState = DriveState(
                fix = fix.coordinate,
                speedMph = fix.speedMph,
                headingDegrees = fix.headingDegrees ?: previous.driveState.headingDegrees,
                isNavigating = previous.driveState.isNavigating,
            ),
        )
        saveLocationSeed(fix)
        evaluateCameraProximity()
        evaluateAlertProximity()
        if (speedLimitJob?.isActive == true) speedLimitWake.trySend(Unit)
        if (roadNameJob?.isActive == true) roadNameWake.trySend(Unit)
    }

    /** Saves the last real fix so the next app start can open the map at the driver's area. */
    private fun saveLocationSeed(fix: LocationFix) {
        try {
            locationSeedStore.write(fix)
        } catch (_: Exception) {
            // A failed save only means the next start has no saved location seed.
        }
    }

    /** Applies stored switch changes to polling and closes cards that are no longer shown. */
    private fun onSafetyPrefsChanged(prefs: MapSafetyPrefs) {
        alertCategories = prefs.alertCategories
        alertStoppedCars = prefs.alertStoppedCars
        deFlockEnabled = prefs.deFlockEnabled
        alertVoiceEnabled = prefs.alertVoiceEnabled
        alertDistance = prefs.alertDistance
        // Close the card when its category or stopped-car subtype is switched off, so the switch
        // does not reopen it later.
        selectedAlertTap.update { tap ->
            tap?.takeIf { item ->
                val details = item.resolveIn(alertFeed.value)
                if (details != null) {
                    isAlertShown(details.category, details.subtype, prefs)
                } else {
                    item.category == null || item.category in prefs.alertCategories
                }
            }
        }
        passiveAlertId.update { id ->
            val details = id?.let { AlertTap(it, null).resolveIn(alertFeed.value) }
            id.takeIf { details != null && isAlertShown(details.category, details.subtype, prefs) }
        }
        if (prefs.alertCategories.isEmpty()) {
            // Master switch or every category is off: stop requests and drop all reports at once.
            alertJob?.cancel()
            alertJob = null
            alertFeed.value = AlertFeed.EMPTY
            alertRepository.clear()
            alertProximity.clear()
        } else {
            ensureAlertJob(wake = true)
            evaluateAlertProximity()
        }
        if (!prefs.deFlockEnabled) {
            // DeFlock switch off: stop camera requests, drop the pins, and close the camera card.
            deFlockJob?.cancel()
            deFlockJob = null
            deFlockCameras.value = emptyList()
            selectedCameraId.value = null
            deFlockRepository.clear()
            cameraProximity.clear()
        } else {
            ensureDeFlockJob(wake = true)
            evaluateCameraProximity()
        }
    }

    private fun ensureAlertJob(wake: Boolean) {
        if (!locationUpdatesActive || alertCategories.isEmpty()) return
        if (alertJob?.isActive != true) {
            alertJob = viewModelScope.launch { alertPollLoop() }
            alertWake.trySend(Unit)
            return
        }
        if (wake) alertWake.trySend(Unit)
    }

    private fun ensureSpeedLimitJob() {
        if (!locationUpdatesActive) return
        if (speedLimitJob?.isActive != true) {
            speedLimitJob = viewModelScope.launch { speedLimitPollLoop() }
        }
    }

    /**
     * Timer loop for the posted speed limit. Each pass asks [speedLimitRepository] for the limit at
     * the device location (map center when no fix exists), then waits for the next fix, map pan, or
     * [SPEED_LIMIT_POLL_INTERVAL_MILLIS]. Cached roads make most passes free of network work.
     */
    private suspend fun speedLimitPollLoop() {
        while (currentCoroutineContext().isActive) {
            val center = location.value.userLocation?.coordinate ?: mapCenter.value
            if (center != null) {
                speedLimitMph.value = speedLimitRepository.limitMphNear(center)
            }
            withTimeoutOrNull(SPEED_LIMIT_POLL_INTERVAL_MILLIS) { speedLimitWake.receive() }
        }
    }

    private fun ensureRoadNameJob() {
        if (!locationUpdatesActive) return
        // No road lookup is configured: keep the loop off so it costs nothing.
        if (roadNameRepository === RoadNameRepository.None) return
        if (roadNameJob?.isActive != true) {
            roadNameRepository.clear()
            currentRoadName.value = null
            roadNameJob = viewModelScope.launch { roadNamePollLoop() }
        }
    }

    /**
     * Timer loop for the current road name used by the phone current-street pill in free drive
     * and off-route. Each pass asks [roadNameRepository] for the road at the device location (map
     * center when no fix exists), then waits for the next fix, map pan, or
     * [ROAD_NAME_POLL_INTERVAL_MILLIS]. The repository caches nearby results and keeps the last
     * known name on transient failures so the pill does not flicker.
     */
    private suspend fun roadNamePollLoop() {
        while (currentCoroutineContext().isActive) {
            val center = location.value.userLocation?.coordinate ?: mapCenter.value
            if (center != null) {
                currentRoadName.value = roadNameRepository.roadNameNear(center)
            }
            withTimeoutOrNull(ROAD_NAME_POLL_INTERVAL_MILLIS) { roadNameWake.receive() }
        }
    }

    private fun ensureDeFlockJob(wake: Boolean) {
        if (!locationUpdatesActive || !deFlockEnabled) return
        if (deFlockJob?.isActive != true) {
            // The loop runs its first pass at once, so a new job needs no wake signal.
            deFlockJob = viewModelScope.launch { deFlockPollLoop() }
            return
        }
        if (wake) cameraWake.trySend(Unit)
    }

    /**
     * Timer loop for live reports. Each pass runs at most one fetch, at least
     * [MIN_ALERT_REQUEST_INTERVAL_MILLIS] apart. A fetch runs when the center moved at least
     * [ALERT_REQUERY_DISTANCE_METERS] since the last one, or after [ALERT_STILL_REFRESH_MILLIS].
     * The query center is the device location when known, otherwise the map center.
     */
    private suspend fun alertPollLoop() {
        var lastFetchAtMillis = 0L
        var lastAnchor: GeoPoint? = null
        while (currentCoroutineContext().isActive) {
            val categories = alertCategories
            if (categories.isEmpty()) break
            val now = nowMillis()
            if (now - lastFetchAtMillis >= MIN_ALERT_REQUEST_INTERVAL_MILLIS) {
                val center = location.value.userLocation?.coordinate ?: mapCenter.value
                if (center != null) {
                    val movedMeters = lastAnchor?.let { distanceMiles(it, center) * DrivingRoute.METERS_PER_MILE } ?: Double.MAX_VALUE
                    val stillTooSoon = lastAnchor != null &&
                        movedMeters < ALERT_REQUERY_DISTANCE_METERS &&
                        now - lastFetchAtMillis < ALERT_STILL_REFRESH_MILLIS
                    if (!stillTooSoon) {
                        val includeAlerts = categories.any { it != RoadAlertCategory.TRAFFIC_JAM }
                        val includeTraffic = RoadAlertCategory.TRAFFIC_JAM in categories
                        val feed = alertRepository.refresh(center, includeAlerts, includeTraffic)
                        if (alertCategories.isEmpty()) break
                        // Keep the last jam lines while the traffic switch is off, so turning it
                        // back on shows them at once instead of waiting for the next poll.
                        val nextFeed = if (!includeTraffic && feed.jams.isEmpty()) {
                            feed.copy(jams = alertFeed.value.jams)
                        } else {
                            feed
                        }
                        alertFeed.value = nextFeed
                        // Close cards for reports that are no longer in the feed.
                        selectedAlertTap.update { tap -> tap?.takeIf { it.resolveIn(nextFeed) != null } }
                        passiveAlertId.update { id -> id?.takeIf { AlertTap(it, null).resolveIn(nextFeed) != null } }
                        evaluateAlertProximity()
                        lastFetchAtMillis = nowMillis()
                        lastAnchor = center
                    }
                }
            }
            val elapsed = if (lastFetchAtMillis == 0L) 0L else nowMillis() - lastFetchAtMillis
            val waitMillis = if (lastFetchAtMillis == 0L) {
                ALERT_POLL_INTERVAL_MILLIS
            } else {
                (ALERT_POLL_INTERVAL_MILLIS - elapsed).coerceAtLeast(MIN_ALERT_REQUEST_INTERVAL_MILLIS)
            }
            withTimeoutOrNull(waitMillis) { alertWake.receive() }
        }
    }

    /**
     * Timer loop for DeFlock cameras. Each pass asks [deFlockRepository] for cameras near the driver,
     * which reuses its cache until the cache expires or the driver moves away. The query center is
     * the device location when known, otherwise the map center.
     */
    private suspend fun deFlockPollLoop() {
        while (currentCoroutineContext().isActive) {
            if (!deFlockEnabled) break
            val center = location.value.userLocation?.coordinate ?: mapCenter.value
            if (center != null) {
                val cameras = deFlockRepository.camerasNear(center)
                if (!deFlockEnabled) break
                if (cameras != null) {
                    deFlockCameras.value = cameras
                    // Close the camera card when the selected camera is no longer in the list.
                    selectedCameraId.update { id -> id?.takeIf { selected -> cameras.any { it.id == selected } } }
                    evaluateCameraProximity()
                }
            }
            withTimeoutOrNull(CAMERA_POLL_INTERVAL_MILLIS) { cameraWake.receive() }
        }
    }

    /**
     * Shared driver state for both camera and Waze approach checks, or null before the first fix
     * or during the brief start-up guard after a location or navigation session starts.
     */
    private fun alertApproachContext(): AlertApproachContext? {
        val startedAt = approachStartedAtMillis ?: return null
        if (nowMillis() - startedAt < AlertApproachPolicy.STARTUP_GUARD_MILLIS) return null
        val user = location.value.userLocation ?: return null
        return AlertApproachContext(
            position = user.coordinate,
            speedMph = user.speedMph,
            headingDegrees = user.headingDegrees,
            routePath = activeAlertRoutePath.takeIf { navigationActive.value },
            traveledMeters = activeRouteTraveledMeters,
            offRoute = activeRouteOffRoute,
        )
    }

    /** Announces the nearest approaching DeFlock camera once, when voice alerts are on. */
    private fun evaluateCameraProximity() {
        if (!deFlockEnabled || !alertVoiceEnabled) return
        val approach = alertApproachContext() ?: return
        val camera = cameraProximity.nextAlert(
            approach = approach,
            candidates = deFlockCameras.value,
            distancePreference = alertDistance,
            idOf = DeFlockCamera::id,
            locationOf = DeFlockCamera::location,
            nowMillis = nowMillis(),
        ) ?: return
        alertVoice.announceCameraAhead(camera)
    }

    /**
     * Announces the nearest approaching Waze alert once, when voice alerts are on. Only pin reports
     * of enabled categories count. Traffic jam lines are drawn on the map but never announced.
     */
    private fun evaluateAlertProximity() {
        val categories = alertCategories
        if (categories.isEmpty()) return
        val approach = alertApproachContext() ?: return
        val driving = isDriving()
        if (!alertVoiceEnabled && !driving) return
        val stoppedCarsVisible = alertStoppedCars
        val dismissed = dismissedAlertIds.value
        val alerts = alertFeed.value.alerts.filter {
            it.category in categories && it.category != RoadAlertCategory.TRAFFIC_JAM &&
                it.id !in dismissed &&
                (it.subtype != RoadAlertSubtype.CAR_STOPPED || stoppedCarsVisible)
        }
        val alert = alertProximity.nextAlert(
            approach = approach,
            candidates = alerts,
            distancePreference = alertDistance,
            idOf = RoadAlert::id,
            locationOf = RoadAlert::location,
            nowMillis = nowMillis(),
        ) ?: return
        if (alertVoiceEnabled) alertVoice.announceRoadAlert(alert.category)
        // While driving or navigating, the same approach also shows a compact card that stays out
        // of the way. A tapped report being inspected takes precedence over a passive pop-up.
        if (driving && selectedAlertTap.value == null && selectedCameraId.value == null) {
            passiveAlertId.value = alert.id
        }
    }

    /** True while the car is moving at least the shared alert speed threshold. */
    private fun isDriving(): Boolean {
        val speedMph = location.value.userLocation?.speedMph ?: location.value.driveState.speedMph
        return speedMph >= AlertApproachPolicy.MIN_SPEED_MPH
    }

    private data class LocationSnapshot(
        val userLocation: UserLocation? = null,
        val driveState: DriveState = DriveState(),
    )

    private data class AlertSelectionState(
        val settings: AppSettings,
        val feed: AlertFeed,
        val selected: AlertDetails?,
        val passive: AlertDetails?,
        val confirmedAlertIds: Set<String>,
        val thumbsUpPendingIds: Set<String>,
    )

    private data class CameraSelectionState(
        val cameras: List<DeFlockCamera>,
        val selected: DeFlockCamera?,
    )

    private data class MapSelectionState(
        val alertSelection: AlertSelectionState,
        val cameraSelection: CameraSelectionState,
    )

    /** True when a report of [category] and [subtype] passes the stored alert switches. */
    private fun isAlertShown(
        category: RoadAlertCategory,
        subtype: RoadAlertSubtype,
        prefs: MapSafetyPrefs,
    ): Boolean = category in prefs.alertCategories &&
        (subtype != RoadAlertSubtype.CAR_STOPPED || prefs.alertStoppedCars)

    private data class MapSafetyPrefs(
        val alertCategories: Set<RoadAlertCategory>,
        val alertStoppedCars: Boolean,
        val deFlockEnabled: Boolean,
        val alertVoiceEnabled: Boolean,
        val alertDistance: AlertDistance,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val ALERT_POLL_INTERVAL_MILLIS = 15_000L
        const val MIN_ALERT_REQUEST_INTERVAL_MILLIS = 8_000L
        const val ALERT_STILL_REFRESH_MILLIS = 60_000L
        const val ALERT_REQUERY_DISTANCE_METERS = 2_500.0
        const val CAMERA_POLL_INTERVAL_MILLIS = 15_000L
        const val SPEED_LIMIT_POLL_INTERVAL_MILLIS = 15_000L
        const val ROAD_NAME_POLL_INTERVAL_MILLIS = 8_000L
    }
}

private fun AlertDetails.withThumbsUp(confirmedCounts: Map<String, Int>): AlertDetails {
    val baseline = confirmedCounts[id] ?: return this
    val confirmedCount = baseline + 1
    return if (thumbsUpCount >= confirmedCount) this else copy(thumbsUpCount = confirmedCount)
}
