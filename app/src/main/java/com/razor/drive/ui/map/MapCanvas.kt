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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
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
import com.razor.drive.model.MapViewMode
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

// Free screen area for the route overview: clear of the top controls (back and settings buttons)
// and the route preview sheet at the bottom.
private val OVERVIEW_SIDE_PADDING = 36.dp
private val OVERVIEW_TOP_PADDING = 104.dp
private val OVERVIEW_BOTTOM_PADDING = 392.dp

// Zoom used when centering the destination pin above the place details sheet.
private const val PLACE_PIN_ZOOM = 15.5

/**
 * Shows the full-screen MapLibre map and connects it to [CameraController] and [MapController].
 *
 * @param styleJson Bundled style JSON to render. Null while the asset is still loading.
 * @param buildings3D True to show the 3D building fill-extrusion layer.
 * @param viewMode Map view mode: tilted 3D, automatic tilt, or flat 2D.
 * @param autoZoom True to change the driving zoom with speed; false keeps the fixed close zoom.
 * @param driveState Latest location and navigation snapshot. Drives the camera behavior.
 * @param recenterRequest Increment this value to re-engage camera following.
 * @param routeOverlay Route preview to draw on the map, or null for none. Each new preview request id
 *   moves the camera once to fit all routes.
 * @param placePin Destination pin for the selected place while its details sheet is open, or null
 *   for none. When no route preview is shown, a new pin moves the camera once to center it.
 * @param savedPins Saved Home and Work pins drawn at their saved coordinates; empty for none.
 * @param offRoute True while active navigation is off the route. The puck then follows the real
 *   location fixes instead of snapping back to the old route line.
 * @param routeTraveledMeters Forward-only progress along the active route from the navigation
 *   tracker, in meters, or null when no route progress is available. The puck uses this same
 *   value as the turn banner.
 * @param locationPuck User-location puck to draw above all map layers, or null for none.
 * @param alertOverlay Live road reports and the alert overlay switches, or null for none.
 * @param spotlightLocation Map position of the tapped alert to spotlight, or null for none.
 * @param onSpotlightPositionChanged Called with the spotlight's screen position in pixels, or
 *   null when it is hidden or scrolled off screen.
 * @param upcomingCallouts Compact street callout bubbles for the next cross-streets or maneuvers
 *   ahead; empty for none.
 * @param onPuckScreenPositionChanged Called with the puck's live screen position in pixels, or
 *   null when there is no puck or it is off screen.
 * @param onCameraZoomChanged Called with the live camera zoom when the map starts and whenever
 *   the zoom changes during a camera move, glide, or gesture.
 * @param onAlertTapped Called with the live road report the user taps on the map.
 * @param onMapTapped Called when the user taps the map away from any pin, line, or route.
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
    viewMode: MapViewMode,
    autoZoom: Boolean,
    driveState: DriveState,
    recenterRequest: Int,
    routeOverlay: RouteOverlayState?,
    placePin: PlacePinState? = null,
    savedPins: List<SavedPlacePin> = emptyList(),
    offRoute: Boolean = false,
    routeTraveledMeters: Double? = null,
    locationPuck: LocationPuckState?,
    alertOverlay: AlertOverlayState?,
    spotlightLocation: GeoPoint? = null,
    onSpotlightPositionChanged: (Offset?) -> Unit = {},
    upcomingCallouts: List<UpcomingStreetCallout> = emptyList(),
    onPuckScreenPositionChanged: (Offset?) -> Unit = {},
    onCameraZoomChanged: (Float) -> Unit = {},
    onAlertTapped: (AlertTap) -> Unit,
    onMapTapped: () -> Unit = {},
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
    val latestStyleJson = rememberUpdatedState(styleJson)
    val latestRouteOverlay = rememberUpdatedState(routeOverlay)
    val latestOnMapCenterChanged = rememberUpdatedState(onMapCenterChanged)
    val latestOnFollowChanged = rememberUpdatedState(onFollowChanged)
    val latestOnAlertTapped = rememberUpdatedState(onAlertTapped)
    val latestOnMapTapped = rememberUpdatedState(onMapTapped)
    val latestOnSpotlightPositionChanged = rememberUpdatedState(onSpotlightPositionChanged)
    val latestOnPuckScreenPositionChanged = rememberUpdatedState(onPuckScreenPositionChanged)
    val latestOnCameraZoomChanged = rememberUpdatedState(onCameraZoomChanged)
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
                // Apply the bundled style at once, without waiting for the next composition, so
                // tile requests start as soon as the map is ready.
                latestStyleJson.value?.let { json ->
                    controller.applyStyle(styleJson = json, showBuildings3D = latestBuildings3D)
                }
            },
            onCameraCenterChanged = { center -> latestOnMapCenterChanged.value(center) },
            onSpotlightPositionChanged = { position -> latestOnSpotlightPositionChanged.value(position) },
            onPuckScreenPositionChanged = { position -> latestOnPuckScreenPositionChanged.value(position) },
            onCameraZoomChanged = { zoom -> latestOnCameraZoomChanged.value(zoom) },
            onAlertTapped = { tap -> latestOnAlertTapped.value(tap) },
            onMapTapped = { latestOnMapTapped.value() },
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

    LaunchedEffect(viewMode) {
        host.setViewMode(viewMode)
    }

    LaunchedEffect(autoZoom) {
        host.setAutoZoom(autoZoom)
    }

    LaunchedEffect(mapController, routeOverlay) {
        mapController?.setRouteOverlay(routeOverlay)
    }

    LaunchedEffect(mapController, placePin) {
        mapController?.setPlacePin(placePin)
    }

    LaunchedEffect(mapController, savedPins) {
        mapController?.setSavedPins(savedPins)
    }

    LaunchedEffect(mapController, locationPuck) {
        if (mapController == null) return@LaunchedEffect
        host.onLocationPuck(locationPuck)
    }

    LaunchedEffect(mapController, alertOverlay) {
        mapController?.setAlertOverlay(alertOverlay)
    }

    LaunchedEffect(mapController, spotlightLocation) {
        if (mapController == null) return@LaunchedEffect
        host.setSpotlight(spotlightLocation)
    }

    LaunchedEffect(mapController, upcomingCallouts) {
        mapController?.setUpcomingStreetCallouts(upcomingCallouts)
    }

    // The puck and camera follow the glided position and heading, so both are fed to the host
    // together. While navigation is active the selected route line guides the puck; while off the
    // route the puck follows the real fixes instead of the old line. The route progress comes from
    // the navigation tracker, so the puck target and the turn banner use the same value. The host
    // also stores these inputs before the map is ready, so a saved location seed sets the first
    // camera pose and the style and tiles load at the driver's area instead of the fallback city.
    LaunchedEffect(driveState, routeOverlay, offRoute, routeTraveledMeters) {
        val route = if (driveState.isNavigating) routeOverlay?.preview?.selectedRoute else null
        host.onDriveInputs(
            driveState = driveState,
            route = route,
            offRoute = offRoute && route != null,
            routeTraveledMeters = if (driveState.isNavigating) routeTraveledMeters else null,
        )
    }

    LaunchedEffect(cameraAnimator, recenterRequest) {
        if (recenterRequest <= 0) return@LaunchedEffect
        if (cameraAnimator == null) return@LaunchedEffect
        host.recenter()
    }

    val overviewRequestId = routeOverlay?.preview?.requestId
    val placePinId = placePin?.place?.id
    val navigating = driveState.isNavigating
    // Center the selected place while its details sheet is open. A route preview owns the camera
    // instead, so this runs again when the preview closes and the details sheet returns.
    LaunchedEffect(mapController, cameraAnimator, placePinId, overviewRequestId, navigating) {
        if (placePinId == null || overviewRequestId != null || navigating) return@LaunchedEffect
        if (mapController == null || cameraAnimator == null) return@LaunchedEffect
        val pin = placePin ?: return@LaunchedEffect
        host.showOverview(
            CameraPose(target = pin.place.coordinate, zoom = PLACE_PIN_ZOOM, tilt = 0.0, bearing = 0.0),
        )
    }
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
        // A size change (for example a rotation) recalculates the driving viewport padding.
        modifier = modifier.onSizeChanged { host.onViewportChanged() },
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
    private var rawRoute: DrivingRoute? = null
    private var rawOffRoute: Boolean = false
    private var rawRouteTraveledMeters: Double? = null
    private var gliding = false
    private var onFollowChanged: ((Boolean) -> Unit)? = null
    private var reportedFollowing: Boolean? = null
    private var spotlightLocation: GeoPoint? = null
    private var onSpotlightPositionChanged: ((Offset?) -> Unit)? = null
    private var onPuckScreenPositionChanged: ((Offset?) -> Unit)? = null
    private var onCameraZoomChanged: ((Float) -> Unit)? = null
    private var mapLibreMap: MapLibreMap? = null
    private var reportedZoom: Float? = null

    private val cameraMoveListener = MapLibreMap.OnCameraMoveListener {
        publishSpotlight()
        publishPuckPosition()
        publishCameraZoom()
    }

    private val moveStartedListener = MapLibreMap.OnCameraMoveStartedListener { reason ->
        // MapLibre reports pan, pinch, rotate, tilt, and double tap gestures with this reason.
        // Camera moves made by the app report other reasons and never break following.
        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
            onUserGesture()
        }
    }

    private val moveListener = object : MapLibreMap.OnMoveListener {
        override fun onMoveBegin(detector: MoveGestureDetector) = onUserGesture()
        override fun onMove(detector: MoveGestureDetector) = Unit
        override fun onMoveEnd(detector: MoveGestureDetector) = Unit
    }

    private val scaleListener = object : MapLibreMap.OnScaleListener {
        override fun onScaleBegin(detector: StandardScaleGestureDetector) = onUserGesture()
        override fun onScale(detector: StandardScaleGestureDetector) = Unit
        override fun onScaleEnd(detector: StandardScaleGestureDetector) = Unit
    }

    /**
     * A user touch gesture starts: stop following at once, cancel any camera motion, and keep the
     * camera where the user leaves it until recenter, navigation start, or driving at speed.
     */
    private fun onUserGesture() {
        cameraAnimator?.onUserGestureStarted()
        syncFollow()
    }

    private val glideFrameCallback = Choreographer.FrameCallback { _ -> onGlideFrame() }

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
            publishPuckPosition()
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

    /**
     * Feeds the latest drive state, navigation flag, active route line, off-route state, and
     * forward-only route progress from the navigation tracker.
     */
    fun onDriveInputs(
        driveState: DriveState,
        route: DrivingRoute?,
        offRoute: Boolean = false,
        routeTraveledMeters: Double? = null,
    ) {
        rawDriveState = driveState
        rawRoute = route
        rawOffRoute = offRoute
        rawRouteTraveledMeters = routeTraveledMeters
        if (mapController == null || cameraAnimator == null) return
        applyDriveInputs()
    }

    /** Applies the stored drive inputs once the map is ready, or on every later change. */
    private fun applyDriveInputs() {
        if (mapController == null || cameraAnimator == null) return
        if (rawOffRoute) {
            glide.leaveRoute()
        } else {
            glide.setRoute(rawRoute)
            val traveled = rawRouteTraveledMeters
            if (rawRoute != null && traveled != null) {
                glide.setRouteTraveled(traveled)
            }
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
            // During guidance the puck switches to the larger active-route icon with a crisp
            // directional arrow that follows the route direction even when the glide speed drops
            // at a stop or between fixes. Free driving keeps the small dot and heading beam.
            val glidedPuck = puck.copy(
                location = glidedLocation,
                forceHeading = rawDriveState.isNavigating,
                isActiveRoute = rawDriveState.isNavigating,
            )
            if (forcePuckRefresh) {
                controller.setLocationPuck(glidedPuck)
            } else {
                controller.setLocationPuckPosition(glidedPuck)
            }
        }
        val animator = cameraAnimator ?: return
        // The glided position and heading move the camera smoothly with the puck. Speed stays the
        // raw device speed: glide pace can spike from GPS jitter at rest, and such a spike must
        // not re-engage following or change the driving zoom after the user pans away.
        cameraController.onDriveState(cameraDriveState(rawDriveState, frame))
        animator.onDriveStateChanged()
        syncFollow()
        publishPuckPosition()
        publishCameraZoom()
    }

    /** The map view changed size; recalculate the driving viewport padding smoothly. */
    fun onViewportChanged() {
        cameraAnimator?.onViewportChanged()
    }

    /** Applies a map view mode change to the camera at once. */
    fun setViewMode(mode: MapViewMode) {
        if (cameraController.viewMode == mode) return
        cameraController.setViewMode(mode)
        cameraAnimator?.onCameraSettingsChanged()
    }

    /** Applies an Auto zoom change to the camera at once. */
    fun setAutoZoom(enabled: Boolean) {
        if (cameraController.autoZoom == enabled) return
        cameraController.setAutoZoom(enabled)
        cameraAnimator?.onCameraSettingsChanged()
    }

    /** Zooms smoothly to a tapped cluster and pauses following until the driver recenters. */
    private fun onClusterTap(target: GeoPoint, zoom: Double) {
        val current = mapLibreMap?.cameraPosition?.toCameraPose() ?: return
        cameraController.browseTo(current.copy(target = target, zoom = zoom))
        cameraAnimator?.onCameraSettingsChanged()
        syncFollow()
    }

    /** Centers the map spotlight on [location], or clears it when null. */
    fun setSpotlight(location: GeoPoint?) {
        spotlightLocation = location
        publishSpotlight()
    }

    /**
     * Projects the spotlight's map position to screen pixels so the Compose overlay stays on the
     * pin while the camera moves. Reports null when there is no spotlight or it leaves the view.
     */
    private fun publishSpotlight() {
        val callback = onSpotlightPositionChanged ?: return
        val controller = mapController
        val location = spotlightLocation
        if (controller == null || location == null) {
            callback(null)
            return
        }
        val screen = controller.projectToScreen(location)
        val inside = screen != null &&
            screen.x.isFinite() && screen.y.isFinite() &&
            screen.x in 0f..mapView.width.toFloat() &&
            screen.y in 0f..mapView.height.toFloat()
        callback(if (inside) Offset(screen!!.x, screen!!.y) else null)
    }

    /**
     * Projects the live puck position (the glided frame while moving) to screen pixels so the
     * current-street pill follows the puck on every location update and camera change. Reports
     * null when there is no puck or it leaves the view.
     */
    private fun publishPuckPosition() {
        val callback = onPuckScreenPositionChanged ?: return
        val controller = mapController
        val coordinate = glide.current?.coordinate ?: rawPuck?.location?.coordinate
        if (controller == null || coordinate == null) {
            callback(null)
            return
        }
        val screen = controller.projectToScreen(coordinate)
        val inside = screen != null &&
            screen.x.isFinite() && screen.y.isFinite() &&
            screen.x in 0f..mapView.width.toFloat() &&
            screen.y in 0f..mapView.height.toFloat()
        callback(if (inside) Offset(screen!!.x, screen!!.y) else null)
    }

    /** Reports the live MapLibre camera zoom when it changes, so overlays can gate on zoom level. */
    private fun publishCameraZoom() {
        val callback = onCameraZoomChanged ?: return
        val zoom = mapLibreMap?.cameraPosition?.zoom?.toFloat() ?: return
        if (!zoom.isFinite() || zoom == reportedZoom) return
        reportedZoom = zoom
        callback(zoom)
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

    private fun onGlideFrame() {
        if (!gliding || released) {
            gliding = false
            return
        }
        // Use the same clock as onFix. With the vsync timestamp a fix that lands after this
        // frame's vsync could move the glide clock forward, and the next frame would then apply
        // zero time and freeze the puck for one frame.
        glide.advance(nowSeconds())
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
     * @param onSpotlightPositionChanged Runs with the spotlight's screen position when the map moves.
     * @param onPuckScreenPositionChanged Runs with the puck's screen position when the map or puck moves.
     * @param onCameraZoomChanged Runs with the camera zoom when the map starts or the zoom changes.
     * @param onAlertTapped Runs on the main thread when the user taps an alert pin or a jam line.
     * @param onMapTapped Runs on the main thread when the user taps the map away from any pin,
     *   line, or route.
     * @param onCameraTapped Runs on the main thread when the user taps a DeFlock camera pin.
     * @param onRouteTapped Runs on the main thread when the user taps a route line or route bubble.
     * @param onFollowChanged Runs with true when the camera follows the puck again and with false
     *   after a user gesture or an overview moves it away.
     */
    fun start(
        onReady: (MapController, MapCameraAnimator) -> Unit,
        onCameraCenterChanged: (GeoPoint) -> Unit,
        onSpotlightPositionChanged: (Offset?) -> Unit,
        onPuckScreenPositionChanged: (Offset?) -> Unit,
        onCameraZoomChanged: (Float) -> Unit,
        onAlertTapped: (AlertTap) -> Unit,
        onMapTapped: () -> Unit,
        onCameraTapped: (String) -> Unit,
        onRouteTapped: (String) -> Unit,
        onFollowChanged: (Boolean) -> Unit,
    ) {
        mapView.getMapAsync { map ->
            if (released) return@getMapAsync
            this.onFollowChanged = onFollowChanged
            this.onSpotlightPositionChanged = onSpotlightPositionChanged
            this.onPuckScreenPositionChanged = onPuckScreenPositionChanged
            this.onCameraZoomChanged = onCameraZoomChanged
            mapLibreMap = map
            val controller = MapController(map, mapView.context)
            controller.configureUi()
            controller.onAlertTapped = onAlertTapped
            controller.onMapTapped = onMapTapped
            controller.onCameraTapped = onCameraTapped
            controller.onClusterTapped = ::onClusterTap
            controller.onRouteTapped = onRouteTapped
            map.addOnCameraMoveStartedListener(moveStartedListener)
            map.addOnCameraMoveListener(cameraMoveListener)
            map.addOnMoveListener(moveListener)
            map.addOnScaleListener(scaleListener)
            map.addOnCameraIdleListener(
                MapLibreMap.OnCameraIdleListener {
                    cameraAnimator?.onCameraIdle()
                    publishSpotlight()
                    publishPuckPosition()
                    publishCameraZoom()
                    // While the glide follows the driver it moves the camera every frame, so idle
                    // events are not a settled view. The center is reported again at the next stop
                    // or whenever the driver browses the map by hand.
                    if (gliding && cameraController.isFollowing) return@OnCameraIdleListener
                    map.cameraPosition.target?.toGeoPointOrNull()?.let(onCameraCenterChanged)
                },
            )

            val animator = MapCameraAnimator(map, cameraController)
            // Seed the camera with the latest fix, including a saved start-up location, before
            // the first frame. The style and tiles then load for the driver's area instead of
            // the fallback city while the map waits for a fresh GPS fix.
            cameraController.onDriveState(rawDriveState)
            val initialPose = cameraController.desiredPose
            map.moveCamera(CameraUpdateFactory.newCameraPosition(initialPose.toMapLibre()))
            animator.resetTo(initialPose)

            mapController = controller
            cameraAnimator = animator
            onCameraCenterChanged(initialPose.target)
            publishCameraZoom()
            syncFollow()
            onReady(controller, animator)
            applyDriveInputs()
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
        onSpotlightPositionChanged = null
        onPuckScreenPositionChanged = null
        onCameraZoomChanged = null
        mapLibreMap = null
        reportedZoom = null
        spotlightLocation = null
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
