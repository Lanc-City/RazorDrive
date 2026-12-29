package com.razor.drive.ui.map

import android.content.Context
import android.view.Choreographer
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
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

// Free screen area for the route overview: clear of the top controls (back and settings buttons)
// and the route preview sheet at the bottom.
private val OVERVIEW_SIDE_PADDING = 36.dp
private val OVERVIEW_TOP_PADDING = 104.dp
private val OVERVIEW_BOTTOM_PADDING = 392.dp

/**
 * Shows the full-screen MapLibre map and connects it to [CameraController] and [MapController].
 *
 * @param styleJson Bundled style JSON to render. Null while the asset is still loading.
 * @param buildings3D True to show the 3D building fill-extrusion layer.
 * @param driveState Latest location and navigation snapshot. Drives the 2D/3D camera behavior.
 * @param recenterRequest Increment this value to re-engage camera following.
 * @param routeOverlay Route preview to draw on the map, or null for none. Each new preview request id
 *   moves the camera once to fit all routes.
 * @param offRoute True while active navigation is off the route. The puck then follows the real
 *   location fixes instead of snapping back to the old route line.
 * @param locationPuck User-location puck to draw above all map layers, or null for none.
 * @param alertOverlay Live road reports to draw, or null for none.
 * @param onAlertTapped Called with the live road report the user taps on the map.
 * @param onCameraTapped Called with the DeFlock camera id the user taps on the map.
 * @param onRouteTapped Called with the route id when the user taps a route line or route bubble
 *   in the preview.
 * @param onMapCenterChanged Called with the map center when the map starts and whenever it settles.
 * @param onFollowChanged Called when the camera starts or stops following the puck. Following stops
 *   on a user pan, drag, or zoom gesture and starts again on a recenter request or when driving begins.
 */
@Composable
fun MapCanvas(
    styleJson: String?,
    buildings3D: Boolean,
    driveState: DriveState,
    recenterRequest: Int,
    routeOverlay: RouteOverlayState?,
    offRoute: Boolean = false,
    locationPuck: LocationPuckState?,
    alertOverlay: AlertOverlayState?,
    onAlertTapped: (AlertTap) -> Unit,
    onCameraTapped: (String) -> Unit,
    onRouteTapped: (String) -> Unit,
    onMapCenterChanged: (GeoPoint) -> Unit,
    onFollowChanged: (Boolean) -> Unit,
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
    val latestOnFollowChanged = rememberUpdatedState(onFollowChanged)
    val latestOnAlertTapped = rememberUpdatedState(onAlertTapped)
    val latestOnCameraTapped = rememberUpdatedState(onCameraTapped)
    val latestOnRouteTapped = rememberUpdatedState(onRouteTapped)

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
            onRouteTapped = { routeId -> latestOnRouteTapped.value(routeId) },
            onFollowChanged = { following -> latestOnFollowChanged.value(following) },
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
        if (mapController == null) return@LaunchedEffect
        host.onLocationPuck(locationPuck)
    }

    LaunchedEffect(mapController, alertOverlay) {
        mapController?.setAlertOverlay(alertOverlay)
    }

    // The puck and camera follow the glided position and heading, so both are fed to the host
    // together. While navigation is active the selected route line guides the puck; while off the
    // route the puck follows the real fixes instead of the old line.
    LaunchedEffect(mapController, cameraAnimator, driveState, routeOverlay, offRoute) {
        if (mapController == null || cameraAnimator == null) return@LaunchedEffect
        val route = if (driveState.isNavigating) routeOverlay?.preview?.selectedRoute else null
        host.onDriveInputs(
            driveState = driveState,
            route = route,
            offRoute = offRoute && route != null,
        )
    }

    LaunchedEffect(cameraAnimator, recenterRequest) {
        if (recenterRequest <= 0) return@LaunchedEffect
        if (cameraAnimator == null) return@LaunchedEffect
        host.recenter()
    }

    val overviewRequestId = routeOverlay?.preview?.requestId
    val navigating = driveState.isNavigating
    LaunchedEffect(mapController, cameraAnimator, overviewRequestId, navigating) {
        if (overviewRequestId == null || navigating) return@LaunchedEffect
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
        host.showOverview(pose)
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
    private val glide = NavGlide()
    private val choreographer = Choreographer.getInstance()
    private var released = false
    private var mapController: MapController? = null
    private var cameraAnimator: MapCameraAnimator? = null
    private var rawPuck: LocationPuckState? = null
    private var rawDriveState: DriveState = DriveState()
    private var gliding = false
    private var onFollowChanged: ((Boolean) -> Unit)? = null
    private var reportedFollowing: Boolean? = null

    private val moveStartedListener = MapLibreMap.OnCameraMoveStartedListener { reason ->
        // Only touches on the map (pan, drag, pinch, rotate, tilt, double tap) break following.
        // Camera moves made by the app report other reasons and never break it.
        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
            cameraAnimator?.onUserGestureStarted()
            syncFollow()
        }
    }

    private val glideFrameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        onGlideFrame(frameTimeNanos)
    }

    /**
     * Feeds the latest real location puck. A new fix continues the glide; a palette change only
     * recolors the puck. A null puck removes it and resets the glide.
     */
    fun onLocationPuck(puck: LocationPuckState?) {
        val controller = mapController ?: return
        val previous = rawPuck
        rawPuck = puck
        if (puck == null) {
            stopGlideLoop()
            glide.reset()
            controller.setLocationPuck(null)
            return
        }
        // A null previous puck is handled through the !hasFix check below.
        val fixChanged = previous?.location != puck.location || !glide.hasFix
        if (fixChanged) glide.onFix(puck.location, nowSeconds())
        if (fixChanged || previous?.palette != puck.palette) {
            applyGlide(forcePuckRefresh = true)
        }
        updateGlideLoop()
    }

    /** Feeds the latest drive state, navigation flag, active route line, and off-route state. */
    fun onDriveInputs(driveState: DriveState, route: DrivingRoute?, offRoute: Boolean = false) {
        rawDriveState = driveState
        if (mapController == null || cameraAnimator == null) return
        if (offRoute) {
            glide.leaveRoute()
        } else {
            glide.setRoute(route)
        }
        applyGlide(forcePuckRefresh = false)
        updateGlideLoop()
    }

    /**
     * Draws the puck and aims the camera at the current glide frame. The raw fix is used only for
     * the accuracy radius and the palette. Without a fix, the raw drive state passes straight through.
     */
    private fun applyGlide(forcePuckRefresh: Boolean) {
        val controller = mapController ?: return
        val puck = rawPuck
        val frame = glide.current
        if (puck != null && frame != null) {
            val glidedLocation = puck.location.copy(
                coordinate = frame.coordinate,
                speedMph = frame.speedMph,
                headingDegrees = frame.headingDegrees,
            )
            val glidedPuck = puck.copy(location = glidedLocation)
            if (forcePuckRefresh) {
                controller.setLocationPuck(glidedPuck)
            } else {
                controller.setLocationPuckPosition(glidedPuck)
            }
        }
        val animator = cameraAnimator ?: return
        val drive = rawDriveState
        cameraController.onDriveState(
            if (frame != null) {
                drive.copy(
                    fix = frame.coordinate,
                    // The raw fix speed is the main driving signal. The steady glide pace stands
                    // in for devices that report no speed, so the camera enters and stays in the
                    // 3D driving view while the car moves instead of dropping back to 2D between
                    // fixes.
                    speedMph = maxOf(drive.speedMph, frame.speedMph),
                    headingDegrees = frame.headingDegrees ?: drive.headingDegrees,
                )
            } else {
                drive
            },
        )
        animator.onDriveStateChanged()
        syncFollow()
    }

    /** Re-engages following and eases the camera back to the puck at the current tilt and heading. */
    fun recenter() {
        cameraController.recenter()
        cameraAnimator?.onRecenterRequested()
        syncFollow()
    }

    /** Moves the camera to an overview pose and pauses following until [recenter]. */
    fun showOverview(pose: CameraPose) {
        cameraController.showOverview(pose)
        cameraAnimator?.onOverviewRequested()
        syncFollow()
    }

    /** Tells the UI when the camera starts or stops following the puck. */
    private fun syncFollow() {
        val following = cameraController.isFollowing
        if (following == reportedFollowing) return
        reportedFollowing = following
        onFollowChanged?.invoke(following)
    }

    private fun updateGlideLoop() {
        val shouldRun = !released && glide.isMoving && mapController != null
        if (shouldRun == gliding) return
        if (shouldRun) {
            gliding = true
            choreographer.postFrameCallback(glideFrameCallback)
        } else {
            stopGlideLoop()
        }
    }

    private fun onGlideFrame(frameTimeNanos: Long) {
        if (!gliding || released) {
            gliding = false
            return
        }
        glide.advance(frameTimeNanos / NANOS_PER_SECOND)
        applyGlide(forcePuckRefresh = false)
        if (glide.isMoving) {
            choreographer.postFrameCallback(glideFrameCallback)
        } else {
            gliding = false
        }
    }

    private fun stopGlideLoop() {
        if (!gliding) return
        choreographer.removeFrameCallback(glideFrameCallback)
        gliding = false
    }

    private fun nowSeconds(): Double = System.nanoTime() / NANOS_PER_SECOND

    /**
     * Starts the asynchronous map load.
     *
     * @param onReady Runs once when the map is ready.
     * @param onCameraCenterChanged Runs with the map center when the map is ready and after every camera idle.
     * @param onAlertTapped Runs on the main thread when the user taps an alert pin or a jam line.
     * @param onCameraTapped Runs on the main thread when the user taps a DeFlock camera pin.
     * @param onRouteTapped Runs on the main thread when the user taps a route line or route bubble.
     * @param onFollowChanged Runs with true when the camera follows the puck again and with false
     *   after a user gesture or an overview moves it away.
     */
    fun start(
        onReady: (MapController, MapCameraAnimator) -> Unit,
        onCameraCenterChanged: (GeoPoint) -> Unit,
        onAlertTapped: (AlertTap) -> Unit,
        onCameraTapped: (String) -> Unit,
        onRouteTapped: (String) -> Unit,
        onFollowChanged: (Boolean) -> Unit,
    ) {
        mapView.getMapAsync { map ->
            if (released) return@getMapAsync
            this.onFollowChanged = onFollowChanged
            val controller = MapController(map, mapView.context)
            controller.configureUi()
            controller.onAlertTapped = onAlertTapped
            controller.onCameraTapped = onCameraTapped
            controller.onRouteTapped = onRouteTapped
            map.addOnCameraMoveStartedListener(moveStartedListener)
            map.addOnCameraIdleListener(
                MapLibreMap.OnCameraIdleListener {
                    cameraAnimator?.onCameraIdle()
                    // While the glide follows the driver it moves the camera every frame, so idle
                    // events are not a settled view. The center is reported again at the next stop
                    // or whenever the driver browses the map by hand.
                    if (gliding && cameraController.isFollowing) return@OnCameraIdleListener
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
            syncFollow()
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
        stopGlideLoop()
        cameraAnimator?.release()
        cameraAnimator = null
        lifecycle.destroy()
    }
}

private const val NANOS_PER_SECOND = 1_000_000_000.0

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
