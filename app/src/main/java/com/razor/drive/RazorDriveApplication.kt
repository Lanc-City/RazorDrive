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
import com.razor.drive.data.location.LocationSource
import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.data.places.GoogleWebSearchService
import com.razor.drive.data.places.NominatimPlaceSearchService
import com.razor.drive.data.places.PhotonPlaceSearchService
import com.razor.drive.data.places.PlaceSearchRepository
import com.razor.drive.data.routing.OsrmRoutingService
import com.razor.drive.data.routing.RoutingService
import com.razor.drive.data.voice.AlertVoice
import com.razor.drive.data.voice.AndroidAlertVoice
import org.maplibre.android.MapLibre

/** App-wide dependencies, created once by [RazorDriveApplication]. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val httpClient = JsonHttpClient(JsonHttpClient.createClient())

    val settingsRepository: SettingsRepository = DataStoreSettingsRepository(appContext)

    val mapStyleAssetSource: MapStyleAssetSource = AssetMapStyleAssetSource(appContext)

    val locationSource: LocationSource = AndroidLocationSource(appContext)

    val placeSearchRepository: PlaceSearchRepository = PlaceSearchRepository(
        google = GoogleWebSearchService(httpClient),
        photon = PhotonPlaceSearchService(httpClient),
        nominatim = NominatimPlaceSearchService(httpClient),
    )

    val routingService: RoutingService = OsrmRoutingService(httpClient)

    val roadAlertRepository: RoadAlertRepository = WazeRoadAlertRepository(
        driverReports = WazeDriverReports(),
        feed = WazeFeedApi(httpClient),
    )

    val deFlockCameraRepository: DeFlockCameraRepository = OverpassDeFlockCameraRepository(
        source = OverpassDeFlockCameraSource(httpClient),
    )

    val alertVoice: AlertVoice = AndroidAlertVoice(appContext)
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
