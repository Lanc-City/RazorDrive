package com.razor.drive

import com.razor.drive.data.MapStyleAssetSource
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.alerts.DeFlockCameraRepository
import com.razor.drive.data.alerts.RoadAlertRepository
import com.razor.drive.data.location.LocationFix
import com.razor.drive.data.location.LocationSeedStore
import com.razor.drive.data.location.LocationSource
import com.razor.drive.data.places.PlaceDetailsRepository
import com.razor.drive.data.places.PlaceSearchService
import com.razor.drive.data.places.SavedPlacesRepository
import com.razor.drive.data.roads.SpeedLimitRepository
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.data.routing.TrafficRouteSource
import com.razor.drive.data.voice.AlertVoice
import com.razor.drive.data.voice.NavigationVoice
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.AppSettings
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.MapStyle
import com.razor.drive.model.MapViewMode
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.PlaceType
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RouteStep
import com.razor.drive.model.SavedPlaces
import com.razor.drive.model.TrafficCorridor
import com.razor.drive.model.mergeRecent
import com.razor.drive.model.updateSavedPlaces
import com.razor.drive.model.SearchProvider
import kotlinx.coroutines.CancellationException
import com.razor.drive.model.ThemeMode
import com.razor.drive.model.TrafficJam
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart

/** In-memory [PlaceSearchService] that records calls and returns preset results or throws. */
class FakePlaceSearchService(
    override val provider: SearchProvider,
    var results: List<PlaceResult> = emptyList(),
    var error: Exception? = null,
) : PlaceSearchService {
    val calls = mutableListOf<Pair<String, GeoPoint>>()

    /** Optional hook to hold a search in flight, so tests can check the UI while it runs. */
    var beforeReturn: (suspend () -> Unit)? = null

    /** When true, a cancelled call keeps running and returns its reply, like a late answer. */
    var ignoreCancellation: Boolean = false

    override suspend fun search(query: String, bias: GeoPoint, limit: Int): List<PlaceResult> {
        calls += query to bias
        val reply = results
        try {
            beforeReturn?.invoke()
        } catch (error: CancellationException) {
            if (!ignoreCancellation) throw error
        }
        error?.let { throw it }
        return reply
    }
}

/** In-memory [RoutingService] that records calls and returns preset routes or throws. */
class FakeRoutingService(
    var routes: List<DrivingRoute> = emptyList(),
    var error: Exception? = null,
) : RoutingService {
    val calls = mutableListOf<Pair<GeoPoint, GeoPoint>>()
    val originHeadings = mutableListOf<Float?>()
    val routePreferences = mutableListOf<RoutePreferences>()

    /** Optional hook to hold a route request in flight, so tests can check the UI while it runs. */
    var beforeReturn: (suspend () -> Unit)? = null

    /** When true, a cancelled call keeps running and returns its reply, like a late answer. */
    var ignoreCancellation: Boolean = false

    override suspend fun drivingRoutes(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
        preferences: RoutePreferences,
    ): List<DrivingRoute> {
        calls += origin to destination
        originHeadings += originHeadingDegrees
        routePreferences += preferences
        try {
            beforeReturn?.invoke()
        } catch (error: CancellationException) {
            if (!ignoreCancellation) throw error
        }
        error?.let { throw it }
        return routes
    }

    /**
     * Optional scripted updates for [drivingRouteUpdates]. Each entry waits for its gate (when not
     * null), then emits its route list. When null, [drivingRoutes] is sent once like a normal call.
     */
    var updates: List<Pair<CompletableDeferred<Unit>?, List<DrivingRoute>>>? = null

    override fun drivingRouteUpdates(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
        preferences: RoutePreferences,
    ): Flow<List<DrivingRoute>> = flow {
        val script = updates
        if (script == null) {
            emit(drivingRoutes(origin, destination, originHeadingDegrees, preferences))
            return@flow
        }
        calls += origin to destination
        originHeadings += originHeadingDegrees
        routePreferences += preferences
        for ((gate, reply) in script) {
            gate?.await()
            emit(reply)
        }
    }
}

/** In-memory [TrafficRouteSource] that records calls and returns preset corridors or throws. */
class FakeTrafficRouteSource(
    var corridors: List<TrafficCorridor> = emptyList(),
    var error: Exception? = null,
) : TrafficRouteSource {
    val calls = mutableListOf<Triple<GeoPoint, GeoPoint, RoutePreferences>>()

    override suspend fun corridors(
        origin: GeoPoint,
        destination: GeoPoint,
        preferences: RoutePreferences,
    ): List<TrafficCorridor> {
        calls += Triple(origin, destination, preferences)
        error?.let { throw it }
        return corridors
    }
}

/** In-memory [SettingsRepository] backed by a [MutableStateFlow]. */
class FakeSettingsRepository(
    initial: AppSettings = AppSettings(),
) : SettingsRepository {
    override val settings = MutableStateFlow(initial)

    val dismissedAlerts = MutableStateFlow<Set<String>>(emptySet())

    override val dismissedAlertIds: Flow<Set<String>> = dismissedAlerts

    override suspend fun setMapStyle(style: MapStyle) {
        settings.value = settings.value.copy(mapStyle = style)
    }

    override suspend fun setMapViewMode(mode: MapViewMode) {
        settings.value = settings.value.copy(mapViewMode = mode)
    }

    override suspend fun setAutoZoom(enabled: Boolean) {
        settings.value = settings.value.copy(autoZoom = enabled)
    }

    override suspend fun setBuildings3D(enabled: Boolean) {
        settings.value = settings.value.copy(buildings3D = enabled)
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        settings.value = settings.value.copy(themeMode = mode)
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        settings.value = settings.value.copy(dynamicColor = enabled)
    }

    override suspend fun setSearchFallback(enabled: Boolean) {
        settings.value = settings.value.copy(searchFallback = enabled)
    }

    override suspend fun setUseWithoutGoogle(enabled: Boolean) {
        settings.value = settings.value.copy(useWithoutGoogle = enabled)
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        settings.value = settings.value.copy(onboardingCompleted = completed)
    }

    override suspend fun setAlertsEnabled(enabled: Boolean) {
        settings.value = settings.value.copy(alertsEnabled = enabled)
    }

    override suspend fun setAlertPolice(enabled: Boolean) {
        settings.value = settings.value.copy(alertPolice = enabled)
    }

    override suspend fun setAlertCrashes(enabled: Boolean) {
        settings.value = settings.value.copy(alertCrashes = enabled)
    }

    override suspend fun setAlertHazards(enabled: Boolean) {
        settings.value = settings.value.copy(alertHazards = enabled)
    }

    override suspend fun setAlertStoppedCars(enabled: Boolean) {
        settings.value = settings.value.copy(alertStoppedCars = enabled)
    }

    override suspend fun setAlertRoadworks(enabled: Boolean) {
        settings.value = settings.value.copy(alertRoadworks = enabled)
    }

    override suspend fun setAlertClosures(enabled: Boolean) {
        settings.value = settings.value.copy(alertClosures = enabled)
    }

    override suspend fun setAlertTrafficJams(enabled: Boolean) {
        settings.value = settings.value.copy(alertTrafficJams = enabled)
    }

    override suspend fun setDeFlockEnabled(enabled: Boolean) {
        settings.value = settings.value.copy(deFlockEnabled = enabled)
    }

    override suspend fun setAlertVoiceEnabled(enabled: Boolean) {
        settings.value = settings.value.copy(alertVoiceEnabled = enabled)
    }

    override suspend fun setAlertDistance(distance: AlertDistance) {
        settings.value = settings.value.copy(alertDistance = distance)
    }

    override suspend fun setSpeedLimitWarning(enabled: Boolean) {
        settings.value = settings.value.copy(speedLimitWarning = enabled)
    }

    override suspend fun dismissAlert(alertId: String) {
        dismissedAlerts.value = dismissedAlerts.value + alertId
    }
}

/** In-memory [SpeedLimitRepository] that records lookups and returns a preset limit. */
class FakeSpeedLimitRepository(
    var limitMph: Int? = null,
) : SpeedLimitRepository {
    val requests = mutableListOf<GeoPoint>()
    var clearCount: Int = 0
        private set

    override suspend fun limitMphNear(position: GeoPoint): Int? {
        requests += position
        return limitMph
    }

    override fun clear() {
        clearCount++
    }
}

/** In-memory [SavedPlacesRepository] backed by a [MutableStateFlow]. */
class FakeSavedPlacesRepository(initial: SavedPlaces = SavedPlaces()) : SavedPlacesRepository {
    override val savedPlaces = MutableStateFlow(initial)

    override suspend fun addRecent(place: PlaceResult) {
        savedPlaces.value = savedPlaces.value.copy(recents = mergeRecent(savedPlaces.value.recents, place))
    }

    override suspend fun setShortcut(shortcut: PlaceShortcut, place: PlaceResult?) {
        val current = savedPlaces.value
        savedPlaces.value = when (shortcut) {
            PlaceShortcut.HOME -> current.copy(home = place)
            PlaceShortcut.WORK -> current.copy(work = place)
        }
    }

    override suspend fun setSaved(place: PlaceResult, saved: Boolean) {
        val current = savedPlaces.value
        savedPlaces.value = current.copy(saved = updateSavedPlaces(current.saved, place, saved))
    }
}

/** In-memory [PlaceDetailsRepository] that returns a preset enriched place and records calls. */
class FakePlaceDetailsRepository(
    var enriched: ((PlaceResult) -> PlaceResult)? = null,
    var needs: (PlaceResult) -> Boolean = { false },
) : PlaceDetailsRepository {
    val calls = mutableListOf<PlaceResult>()
    var beforeReturn: (suspend () -> Unit)? = null

    override fun needsDetails(place: PlaceResult): Boolean = needs(place)

    override suspend fun enrich(place: PlaceResult): PlaceResult {
        calls += place
        beforeReturn?.invoke()
        return enriched?.invoke(place) ?: place
    }
}

/** In-memory [RoadAlertRepository] that records refresh calls and returns a preset feed. */
class FakeRoadAlertRepository : RoadAlertRepository {
    data class Refresh(val center: GeoPoint, val includeAlerts: Boolean, val includeTraffic: Boolean)

    var feed: AlertFeed = AlertFeed.EMPTY
    val refreshes = mutableListOf<Refresh>()
    val thumbsUpRequests = mutableListOf<String>()
    var thumbsUpResult: Boolean = true
    val notThereRequests = mutableListOf<String>()
    var notThereResult: Boolean = true
    var clearCount: Int = 0
        private set

    override suspend fun refresh(center: GeoPoint, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed {
        refreshes += Refresh(center, includeAlerts, includeTraffic)
        return feed
    }

    override suspend fun thumbsUp(alertId: String): Boolean {
        thumbsUpRequests += alertId
        return thumbsUpResult
    }

    override suspend fun notThere(alertId: String): Boolean {
        notThereRequests += alertId
        return notThereResult
    }

    override fun clear() {
        clearCount++
    }
}

/** In-memory [DeFlockCameraRepository] that records queries and returns preset cameras. */
class FakeDeFlockCameraRepository : DeFlockCameraRepository {
    var cameras: List<DeFlockCamera>? = emptyList()
    val requests = mutableListOf<GeoPoint>()
    var clearCount: Int = 0
        private set

    override suspend fun camerasNear(center: GeoPoint): List<DeFlockCamera>? {
        requests += center
        return cameras
    }

    override fun clear() {
        clearCount++
    }
}

/** [NavigationVoice] that records preparation, spoken instructions, and stops. */
class FakeNavigationVoice : NavigationVoice {
    data class Spoken(val text: String, val delayMillis: Long)

    val spoken = mutableListOf<Spoken>()
    var prepareCount: Int = 0
        private set
    var stopCount: Int = 0
        private set

    override fun prepare() {
        prepareCount++
    }

    override fun speak(text: String, delayMillis: Long) {
        spoken += Spoken(text, delayMillis)
    }

    override fun stop() {
        stopCount++
    }
}

/** [AlertVoice] that records every announced camera and road alert. */
class FakeAlertVoice : AlertVoice {
    val announcedCameras = mutableListOf<DeFlockCamera>()
    val announcedAlerts = mutableListOf<RoadAlertCategory>()

    override fun announceCameraAhead(camera: DeFlockCamera) {
        announcedCameras += camera
    }

    override fun announceRoadAlert(category: RoadAlertCategory) {
        announcedAlerts += category
    }
}

/** [LocationSource] whose fixes are pushed by the test. Counts active collectors. */
class FakeLocationSource : LocationSource {
    private val fixes = MutableSharedFlow<LocationFix>(extraBufferCapacity = 8)

    var activeCollectors: Int = 0
        private set

    /** Value returned by [lastKnownSeed], or null when no platform last known location exists. */
    var seedFix: LocationFix? = null

    override fun locationUpdates(): Flow<LocationFix> = fixes
        .onStart { activeCollectors++ }
        .onCompletion { activeCollectors-- }

    override fun lastKnownSeed(): LocationFix? = seedFix

    suspend fun emit(fix: LocationFix) {
        fixes.emit(fix)
    }
}

/** In-memory [LocationSeedStore] that returns the stored fix and records writes. */
class FakeLocationSeedStore(var stored: LocationFix? = null) : LocationSeedStore {
    val writes = mutableListOf<LocationFix>()

    override fun read(): LocationFix? = stored

    override fun write(fix: LocationFix) {
        stored = fix
        writes += fix
    }
}

/** [MapStyleAssetSource] that returns a fixed style JSON string. */
class FakeMapStyleAssetSource(private val json: String = "{}") : MapStyleAssetSource {
    override fun load(style: MapStyle): String = json
}

/** A place with plausible values for tests. */
fun testPlace(
    id: String = "p1",
    name: String = "Blue Bottle",
    coordinate: GeoPoint = GeoPoint(37.7955, -122.4019),
): PlaceResult = PlaceResult(
    id = id,
    name = name,
    subtitle = "115 Sansome Street, San Francisco",
    coordinate = coordinate,
    type = PlaceType.FOOD,
    distanceMiles = 1.7,
)

/** A live road report with plausible values for tests. */
fun testAlert(
    id: String,
    category: RoadAlertCategory = RoadAlertCategory.POLICE,
    location: GeoPoint = GeoPoint(37.7749, -122.4194),
    reportedAtMillis: Long? = null,
    subtype: com.razor.drive.model.RoadAlertSubtype = com.razor.drive.model.RoadAlertSubtype.NONE,
): RoadAlert = RoadAlert(
    id = id,
    category = category,
    location = location,
    reportedAtMillis = reportedAtMillis,
    subtype = subtype,
)

/** A DeFlock camera with plausible values for tests. */
fun testCamera(
    id: String,
    location: GeoPoint = GeoPoint(37.7749, -122.4194),
    operatorName: String? = null,
): DeFlockCamera = DeFlockCamera(id = id, location = location, operatorName = operatorName)

/** A two-point traffic jam line with the given level. */
fun testJam(
    id: String,
    level: Int = 3,
    points: List<GeoPoint> = listOf(GeoPoint(37.7749, -122.4194), GeoPoint(37.7800, -122.4100)),
    reportedAtMillis: Long? = null,
): TrafficJam = TrafficJam(id = id, level = level, points = points, reportedAtMillis = reportedAtMillis)

/** A three-point driving route with the given id, distance, duration, and optional steps. */
fun testRoute(
    id: String,
    distanceMeters: Double,
    durationSeconds: Double,
    steps: List<RouteStep> = emptyList(),
): DrivingRoute = DrivingRoute(
    id = id,
    distanceMeters = distanceMeters,
    durationSeconds = durationSeconds,
    geometry = listOf(
        GeoPoint(37.7749, -122.4194),
        GeoPoint(37.7800, -122.4100),
        GeoPoint(37.7955, -122.4019),
    ),
    steps = steps,
)
