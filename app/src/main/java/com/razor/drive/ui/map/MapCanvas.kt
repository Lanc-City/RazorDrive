package com.razor.drive.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

// Free screen area for the route overview: clear of the search pill and the route card.
private val OVERVIEW_SIDE_PADDING = 40.dp
private val OVERVIEW_TOP_PADDING = 132.dp
private val OVERVIEW_BOTTOM_PADDING = 256.dp

/**
 * Shows the full-screen MapLibre map and connects it to [CameraController] and [MapController].
 *
 * @param styleJson Bundled style JSON to render. Null while the asset is still loading.
 * @param buildings3D True to show the 3D building fill-extrusion layer.
 * @param driveState Latest location and navigation snapshot. Drives the 2D/3D camera behavior.
 * @param recenterRequest Increment this value to re-engage camera following.
 * @param routeOverlay Route preview to draw on the map, or null for none. Each new preview request id
 *   moves the camera once to fit all routes.
 * @param locationPuck User-location puck to draw above all map layers, or null for none.
 * @param alertOverlay Live road reports to draw, or null for none.
 * @param onAlertTapped Called with the live road report the user taps on the map.
 * @param onCameraTapped Called with the DeFlock camera id the user taps on the map.
 * @param onMapCenterChanged Called with the map center when the map starts and whenever it settles.
 */
@Composable
fun MapCanvas(
    styleJson: String?,
    buildings3D: Boolean,
    driveState: DriveState,
    recenterRequest: Int,
    routeOverlay: RouteOverlayState?,
    locationPuck: LocationPuckState?,
    alertOverlay: AlertOverlayState?,
    onAlertTapped: (AlertTap) -> Unit,
    onCameraTapped: (String) -> Unit,
    onMapCenterChanged: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    val host = remember(context) { MapHost(context) }
    var mapController by remember { mutableStateOf<MapController?>(null) }
    var cameraAnimator by remember { mutableStateOf<MapCameraAnimator?>(null) }
    val latestBuildings3D by rememberUpdatedState(buildings3D)
    val latestRouteOverlay = rememberUpdatedState(routeOverlay)
    val latestOnMapCenterChanged = rememberUpdatedState(onMapCenterChanged)
    val latestOnAlertTapped = rememberUpdatedState(onAlertTapped)
    val latestOnCameraTapped = rememberUpdatedState(onCameraTapped)

    DisposableEffect(host, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> host.onStart()
                Lifecycle.Event.ON_RESUME -> host.onResume()
                Lifecycle.Event.ON_PAUSE -> host.onPause()
                Lifecycle.Event.ON_STOP -> host.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.release()
        }
    }

    DisposableEffect(host) {
        host.start(
            onReady = { controller, animator ->
                mapController = controller
                cameraAnimator = animator
            },
            onCameraCenterChanged = { center -> latestOnMapCenterChanged.value(center) },
            onAlertTapped = { tap -> latestOnAlertTapped.value(tap) },
            onCameraTapped = { cameraId -> latestOnCameraTapped.value(cameraId) },
        )
        onDispose { }
    }

    LaunchedEffect(mapController, styleJson) {
        val controller = mapController ?: return@LaunchedEffect
        val json = styleJson ?: return@LaunchedEffect
        controller.applyStyle(styleJson = json, showBuildings3D = latestBuildings3D)
    }

    LaunchedEffect(mapController, buildings3D) {
        mapController?.setBuildings3D(buildings3D)
    }

    LaunchedEffect(mapController, routeOverlay) {
        mapController?.setRouteOverlay(routeOverlay)
    }

    LaunchedEffect(mapController, locationPuck) {
        mapController?.setLocationPuck(locationPuck)
    }

    LaunchedEffect(mapController, alertOverlay) {
        mapController?.setAlertOverlay(alertOverlay)
    }

    LaunchedEffect(cameraAnimator, driveState) {
        val animator = cameraAnimator ?: return@LaunchedEffect
        host.cameraController.onDriveState(driveState)
        animator.onDriveStateChanged()
    }

    LaunchedEffect(cameraAnimator, recenterRequest) {
        if (recenterRequest <= 0) return@LaunchedEffect
        val animator = cameraAnimator ?: return@LaunchedEffect
        host.cameraController.recenter()
        animator.onRecenterRequested()
    }

    val overviewRequestId = routeOverlay?.preview?.requestId
    LaunchedEffect(mapController, cameraAnimator, overviewRequestId) {
        if (overviewRequestId == null) return@LaunchedEffect
        val controller = mapController ?: return@LaunchedEffect
        val animator = cameraAnimator ?: return@LaunchedEffect
        val preview = latestRouteOverlay.value?.preview ?: return@LaunchedEffect
        val paddingPx = with(density) {
            intArrayOf(
                OVERVIEW_SIDE_PADDING.roundToPx(),
                OVERVIEW_TOP_PADDING.roundToPx(),
                OVERVIEW_SIDE_PADDING.roundToPx(),
                OVERVIEW_BOTTOM_PADDING.roundToPx(),
            )
        }
        val pose = controller.overviewPose(preview.routes, paddingPx) ?: return@LaunchedEffect
        host.cameraController.showOverview(pose)
        animator.onOverviewRequested()
    }

    AndroidView(
        factory = { host.mapView },
        modifier = modifier,
    )
}

/**
 * Owns the MapLibre objects of one [MapCanvas]: the MapView, its lifecycle bridge, the style controller
 * and the camera animator. Use from the main thread only.
 */
private class MapHost(context: Context) {

    val cameraController = CameraController()

    val mapView: MapView = MapView(context).apply { onCreate(null) }

    private val lifecycle = MapViewLifecycle(mapView)
    private var released = false
    private var mapController: MapController? = null
    private var cameraAnimator: MapCameraAnimator? = null

    private val moveStartedListener = MapLibreMap.OnCameraMoveStartedListener { reason ->
        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
            cameraAnimator?.onUserGestureStarted()
        }
    }

    /**
     * Starts the asynchronous map load.
     *
     * @param onReady Runs once when the map is ready.
     * @param onCameraCenterChanged Runs with the map center when the map is ready and after every camera idle.
     * @param onAlertTapped Runs on the main thread when the user taps an alert pin or a jam line.
     * @param onCameraTapped Runs on the main thread when the user taps a DeFlock camera pin.
     */
    fun start(
        onReady: (MapController, MapCameraAnimator) -> Unit,
        onCameraCenterChanged: (GeoPoint) -> Unit,
        onAlertTapped: (AlertTap) -> Unit,
        onCameraTapped: (String) -> Unit,
    ) {
        mapView.getMapAsync { map ->
            if (released) return@getMapAsync
            val controller = MapController(map, mapView.context)
            controller.configureUi()
            controller.onAlertTapped = onAlertTapped
            controller.onCameraTapped = onCameraTapped
            map.addOnCameraMoveStartedListener(moveStartedListener)
            map.addOnCameraIdleListener(
                MapLibreMap.OnCameraIdleListener {
                    cameraAnimator?.onCameraIdle()
                    map.cameraPosition.target?.toGeoPointOrNull()?.let(onCameraCenterChanged)
                },
            )

            val animator = MapCameraAnimator(map, cameraController)
            // Place the camera at the initial browsing pose before the first frame, so the map opens
            // on the right view instead of flying in from the world view.
            val initialPose = cameraController.desiredPose
            map.moveCamera(CameraUpdateFactory.newCameraPosition(initialPose.toMapLibre()))
            animator.resetTo(initialPose)

            mapController = controller
            cameraAnimator = animator
            onCameraCenterChanged(initialPose.target)
            onReady(controller, animator)
        }
    }

    fun onStart() = lifecycle.start()

    fun onResume() = lifecycle.resume()

    fun onPause() = lifecycle.pause()

    fun onStop() = lifecycle.stop()

    /** Stops the camera animation and destroys the MapView. Safe to call more than once. */
    fun release() {
        if (released) return
        released = true
        cameraAnimator?.release()
        cameraAnimator = null
        lifecycle.destroy()
    }
}

private fun LatLng.toGeoPointOrNull(): GeoPoint? =
    if (latitude in -90.0..90.0 && longitude in -180.0..180.0) {
        GeoPoint(latitude = latitude, longitude = longitude)
    } else {
        null
    }

/** Forwards the Android lifecycle to a MapView exactly once per state. */
private class MapViewLifecycle(private val mapView: MapView) {
    private var started = false
    private var resumed = false
    private var destroyed = false

    fun start() {
        if (!started && !destroyed) {
            started = true
            mapView.onStart()
        }
    }

    fun resume() {
        if (!resumed && !destroyed) {
            resumed = true
            mapView.onResume()
        }
    }

    fun pause() {
        if (resumed && !destroyed) {
            resumed = false
            mapView.onPause()
        }
    }

    fun stop() {
        if (started && !destroyed) {
            started = false
            mapView.onStop()
        }
    }

    fun destroy() {
        if (destroyed) return
        pause()
        stop()
        destroyed = true
        mapView.onDestroy()
    }
}
