package com.razor.drive

import android.app.Application
import android.content.Context
import com.razor.drive.data.AssetMapStyleAssetSource
import com.razor.drive.data.DataStoreSettingsRepository
import com.razor.drive.data.alerts.DeFlockCameraRepository
import com.razor.drive.data.alerts.OverpassDeFlockCameraRepository
import com.razor.drive.data.alerts.OverpassDeFlockCameraSource
import com.razor.drive.data.alerts.RoadAlertRepository
import com.razor.drive.data.alerts.WazeDriverReports
import com.razor.drive.data.alerts.WazeFeedApi
import com.razor.drive.data.alerts.WazeRoadAlertRepository
import com.razor.drive.data.MapStyleAssetSource
import com.razor.drive.data.SettingsRepository
import com.razor.drive.data.location.AndroidLocationSource
import com.razor.drive.data.location.LocationSeedStore
import com.razor.drive.data.location.LocationSource
import com.razor.drive.data.location.SharedPreferencesLocationSeedStore
import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.data.places.DataStoreSavedPlacesRepository
import com.razor.drive.data.places.GoogleWebSearchService
import com.razor.drive.data.places.NominatimPlaceSearchService
import com.razor.drive.data.places.NominatimRoadNameRepository
import com.razor.drive.data.places.NominatimRoadNameSource
import com.razor.drive.data.places.OsmPlaceDetailsRepository
import com.razor.drive.data.places.PhotonPlaceSearchService
import com.razor.drive.data.places.PlaceDetailsRepository
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.data.places.RoadNameRepository
import com.razor.drive.data.places.SavedPlacesRepository
import com.razor.drive.data.roads.OverpassSpeedLimitRepository
import com.razor.drive.data.roads.OverpassSpeedLimitSource
import com.razor.drive.data.roads.SpeedLimitRepository
import com.razor.drive.data.routing.CorridorRoutingService
import com.razor.drive.data.routing.GoogleTrafficRouteSource
import com.razor.drive.data.routing.OsrmRoutingService
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.data.routing.ValhallaRoutingService
import com.razor.drive.data.voice.AlertVoice
import com.razor.drive.data.voice.AndroidAlertVoice
import com.razor.drive.data.voice.AndroidNavigationVoice
import com.razor.drive.data.voice.NavigationVoice
import kotlinx.coroutines.flow.first
import org.maplibre.android.MapLibre

/** App-wide dependencies, created once by [RazorDriveApplication]. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val httpClient = JsonHttpClient(JsonHttpClient.createClient())

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    val mapStyleAssetSource: MapStyleAssetSource = AssetMapStyleAssetSource(appContext)

    val locationSource: LocationSource = AndroidLocationSource(appContext)

    val locationSeedStore: LocationSeedStore = SharedPreferencesLocationSeedStore(appContext)

    val placeSearchRepository: PlaceSearchRepository = PlaceSearchRepository(
        google = GoogleWebSearchService(httpClient),
        photon = PhotonPlaceSearchService(httpClient),
        nominatim = NominatimPlaceSearchService(httpClient),
    )

    val placeDetailsRepository: PlaceDetailsRepository = OsmPlaceDetailsRepository(httpClient)

    val roadNameRepository: RoadNameRepository = NominatimRoadNameRepository(
        source = NominatimRoadNameSource(httpClient),
    )

    val routingService: RoutingService = CorridorRoutingService(
        corridorSource = GoogleTrafficRouteSource(httpClient),
        osrm = OsrmRoutingService(httpClient),
        valhalla = ValhallaRoutingService(httpClient),
        corridorAllowed = { !settingsRepository.settings.first().useWithoutGoogle },
    )

    val roadAlertRepository: RoadAlertRepository = WazeRoadAlertRepository(
        driverReports = WazeDriverReports(),
        feed = WazeFeedApi(httpClient),
    )

    val deFlockCameraRepository: DeFlockCameraRepository = OverpassDeFlockCameraRepository(
        source = OverpassDeFlockCameraSource(httpClient),
    )

    val speedLimitRepository: SpeedLimitRepository = OverpassSpeedLimitRepository(
        source = OverpassSpeedLimitSource(httpClient),
    )

    val savedPlacesRepository: SavedPlacesRepository = DataStoreSavedPlacesRepository(appContext)

    val alertVoice: AlertVoice = AndroidAlertVoice(appContext)

    // Created at app start, so the speech engine is ready before the first active route.
    val navigationVoice: NavigationVoice = AndroidNavigationVoice(appContext)
}

class RazorDriveApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // MapLibre must be initialized before the first MapView is created.
        MapLibre.getInstance(this)
        container = AppContainer(this)
    }
}
