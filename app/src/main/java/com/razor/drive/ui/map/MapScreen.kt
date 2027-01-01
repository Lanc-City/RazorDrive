package com.razor.drive.ui.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.razor.drive.AppViewModelProvider
import com.razor.drive.R
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.ui.navigation.CurrentStreetPill
import com.razor.drive.ui.navigation.FinalApproachPolicy
import com.razor.drive.ui.navigation.NavigationInstructionBanner
import com.razor.drive.ui.navigation.NavigationTripBar
import com.razor.drive.ui.navigation.followUpPreview
import com.razor.drive.ui.search.PLACE_DETAILS_COLLAPSED_HEIGHT
import com.razor.drive.ui.search.PlaceDetailsSheet
import com.razor.drive.ui.search.ROUTE_PREVIEW_SHEET_COMPACT_HEIGHT
import com.razor.drive.ui.search.ROUTE_PREVIEW_SHEET_HEIGHT
import com.razor.drive.ui.search.RoutePreviewSheet
import com.razor.drive.ui.search.RouteUiState
import com.razor.drive.ui.search.SearchViewModel
import com.razor.drive.ui.search.SheetContainerColor
import com.razor.drive.ui.search.SheetContentColor
import com.razor.drive.ui.search.ShortcutSetupCard
import com.razor.drive.ui.search.ShortcutSetupSelection
import com.razor.drive.ui.search.ShortcutSetupState
import com.razor.drive.ui.search.WHERE_TO_COLLAPSED_CONTENT_HEIGHT
import com.razor.drive.ui.search.WhereToSheet
import com.razor.drive.ui.search.closeAddressSearch
import com.razor.drive.ui.search.currentLocationPlace
import com.razor.drive.ui.search.formatDuration
import com.razor.drive.ui.search.formatMetersAsMiles
import com.razor.drive.ui.search.openAddressSearch
import com.razor.drive.ui.search.placeGeoUri
import com.razor.drive.ui.search.placeShareText
import com.razor.drive.ui.search.placeWebMapUrl
import com.razor.drive.ui.search.selectCurrentLocation
import com.razor.drive.ui.search.selectSearchResult
import com.razor.drive.ui.search.shortcutSetupFor
import java.util.Date
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val LOG_TAG = "RazorDrive"

/**
 * Map screen: a full-screen MapLibre map with the Waze-style speed HUD, a "Where to?" search sheet
 * that pulls up and down, live alert and DeFlock camera pop-ups, and route previews.
 *
 * Free driving:
 * - Settings sits at the top-right, clear of the GPS puck at the lower-left driving anchor. The
 *   floating Recenter button sits at the bottom-left, just above the resting sheet and across from
 *   the speed HUD, so it stays usable while a tapped alert card is open near the top. It shows only
 *   while the camera is not following the puck. A pan, drag, or zoom gesture on the map breaks
 *   following and fades the button in; tapping it eases the camera back to the puck and fades the
 *   button out again.
 * - The circular MPH readout and the US speed limit sign sit at the bottom-right, anchored just
 *   above the resting dark bottom sheet and clear of the Recenter button. They fade out while the
 *   search bar is focused and the keyboard is open.
 * - The dark bottom sheet peeks from the bottom with a drag handle, the "Where to?" search bar
 *   (no microphone), a subtle progress/status line below the bar, and Home and Work quick-action
 *   pills, with the navigation bar inset below the pills. There is no bottom navigation bar.
 *   Pulling the sheet up shows recent destinations. Tapping the search bar opens the keyboard and
 *   switches to the active search look: a back arrow, a clear (X) button, a top match card above
 *   the bar, and a scrollable results list with "Go" buttons. Pulling the sheet down, pressing
 *   Back, or tapping the dimmed map returns to the resting peek state, clears focus, and hides
 *   the keyboard.
 * - Selecting a destination opens a Waze-style route preview. The "Where to?" sheet gives way to
 *   a back button at the top-left and a dark route preview sheet at the bottom: the selected
 *   route's travel time and distance, its destination, the main roads it uses, a status line, one
 *   chip per route option, an "Avoid highways" toggle, and a "Go now" button that starts
 *   guidance. On the map the selected route is drawn thick in the route color and the other
 *   routes thin and quiet, each with a time and distance bubble; tapping another route line or
 *   bubble selects it. The camera fits all routes flat and north-up in the free space above the
 *   sheet, while the speed cluster moves up just above the preview sheet.
 * - A tapped alert opens a full details card near the top below the status bar, with a soft
 *   spotlight on the map centered on the pin so the card and pin work together while the bottom
 *   controls stay clear. A passive alert that pops while driving stays compact at the bottom above
 *   the search bar. The camera card and compact alert stack above the speed cluster and step
 *   aside while the sheet is open, so they never collide with search results.
 *
 * During navigation the search sheet gives way to the top turn-by-turn banner and a compact bottom
 * trip bar, with the speed cluster on the right above the trip bar and the Recenter button on the
 * left, shown only while the camera is not following the puck.
 *
 * Real device location is collected while the screen is visible and drives the location puck, the
 * camera, the search bias, the route origin, navigation progress, and the speed HUD.
 *
 * All controls sit inside the safe drawing insets, so they stay clear of the status bar, display
 * cutouts, and the navigation bar on every device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MapViewModel = viewModel(factory = AppViewModelProvider.Factory),
    searchViewModel: SearchViewModel = viewModel(factory = AppViewModelProvider.Factory),
    savedPlacesViewModel: SavedPlacesViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchState by searchViewModel.uiState.collectAsStateWithLifecycle()
    val placeDetailsState by searchViewModel.placeDetails.collectAsStateWithLifecycle()
    val routeState by searchViewModel.routeState.collectAsStateWithLifecycle()
    val navigationState by searchViewModel.navigationState.collectAsStateWithLifecycle()
    val savedPlaces by savedPlacesViewModel.savedPlaces.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    val scope = rememberCoroutineScope()

    val navigation = navigationState
    val routePreview = (routeState as? RouteUiState.Ready)?.preview
    val isNavigating = navigation != null
    // True while the route preview (routes loading, ready, or failed) takes the place of the
    // "Where to?" sheet. It ends when the preview is closed or guidance starts.
    val previewActive = !isNavigating &&
        routeState !is RouteUiState.None &&
        !searchState.isPanelVisible
    // True while the place details sheet is open, before routes are requested or after the route
    // preview is closed. The destination pin stays on the map in this step.
    val placeDetailsActive = !isNavigating &&
        placeDetailsState != null &&
        routeState is RouteUiState.None &&
        !searchState.isPanelVisible
    // Height of the preview sheet content above the navigation bar.
    val previewSheetHeight = if (routeState is RouteUiState.Ready) {
        ROUTE_PREVIEW_SHEET_HEIGHT
    } else {
        ROUTE_PREVIEW_SHEET_COMPACT_HEIGHT
    }

    // Track real device location while the map screen is visible. Collection starts again on every
    // start, so a location permission granted in Android Settings takes effect on return.
    LifecycleStartEffect(viewModel) {
        viewModel.startLocationUpdates()
        onStopOrDispose { viewModel.stopLocationUpdates() }
    }

    // Keep the camera in the driving view for the whole time navigation is active, and give the
    // alert tracker the route ahead so cameras and Waze alerts are matched to the active corridor.
    LaunchedEffect(
        isNavigating,
        routePreview?.selectedRoute,
        navigation?.traveledMeters,
        navigation?.isOffRoute,
    ) {
        viewModel.setNavigating(isNavigating)
        viewModel.setActiveRoute(
            route = if (isNavigating) routePreview?.selectedRoute else null,
            traveledMeters = navigation?.traveledMeters ?: 0.0,
            offRoute = navigation?.isOffRoute == true,
        )
    }

    // Log guidance state changes so Logcat shows off-route, reroute recovery, and progress.
    LaunchedEffect(navigation) {
        if (navigation == null) {
            Log.i(LOG_TAG, "Navigation inactive")
        } else {
            Log.i(
                LOG_TAG,
                "Navigation state offRoute=${navigation.isOffRoute} " +
                    "step=${navigation.step?.instruction ?: "none"} " +
                    "toStepM=${navigation.distanceToStepMeters.toInt()} " +
                    "remainingM=${navigation.remainingDistanceMeters.toInt()} " +
                    "traveledM=${navigation.traveledMeters.toInt()}",
            )
        }
    }
    LaunchedEffect(uiState.passiveAlert?.id) {
        uiState.passiveAlert?.let { alert ->
            Log.i(LOG_TAG, "Passive alert shown category=${alert.category} id=${alert.id}")
        }
    }
    LaunchedEffect(uiState.selectedAlert?.id) {
        uiState.selectedAlert?.let { alert ->
            Log.i(LOG_TAG, "Selected alert shown category=${alert.category} id=${alert.id}")
        }
    }
    LaunchedEffect(uiState.alerts.size, uiState.trafficJams.size, uiState.deFlockCameras.size) {
        Log.i(
            LOG_TAG,
            "Alerts loaded reports=${uiState.alerts.size} jams=${uiState.trafficJams.size} " +
                "cameras=${uiState.deFlockCameras.size}",
        )
    }

    // Route and puck colors follow the active Appearance theme (light/dark, dynamic color).
    val colorScheme = MaterialTheme.colorScheme
    val routePalette = RouteOverlayPalette(
        selectedRouteColor = colorScheme.primary.toArgb(),
        alternativeRouteColor = colorScheme.onSurfaceVariant.toArgb(),
        casingColor = colorScheme.surface.toArgb(),
        originColor = colorScheme.primary.toArgb(),
        destinationColor = colorScheme.tertiary.toArgb(),
        markerStrokeColor = colorScheme.surface.toArgb(),
        badgeTextColor = colorScheme.onPrimary.toArgb(),
        alternativeBadgeColor = colorScheme.surfaceContainerHighest.toArgb(),
        alternativeBadgeTextColor = colorScheme.onSurface.toArgb(),
        // Fixed traffic colors stay readable on every map style and in light or dark themes.
        moderateTrafficColor = 0xFFF2B134.toInt(),
        slowTrafficColor = 0xFFF07A1A.toInt(),
        heavyTrafficColor = 0xFFD9362B.toInt(),
        stoppedTrafficColor = 0xFFB31722.toInt(),
    )
    val puckPalette = LocationPuckPalette(
        dotColor = colorScheme.primary.toArgb(),
        strokeColor = colorScheme.surface.toArgb(),
        headingColor = colorScheme.primary.toArgb(),
        accuracyColor = colorScheme.primary.toArgb(),
    )
    // During navigation only the selected route stays on the map, so alternatives do not distract.
    val visiblePreview = if (isNavigating) {
        routePreview?.let { preview -> preview.copy(routes = listOf(preview.selectedRoute)) }
    } else {
        routePreview
    }
    // While navigating, the puck marks the position, so the route start dot is left out to keep a
    // single dot on the map, and the route bubbles are left out too. The preview shows both, with a
    // bubble on every route option.
    // While navigating, the active route line is trimmed at the same forward-only snapped
    // progress that drives the puck and the banner, so passed road is no longer highlighted.
    // While off-route that old line no longer leads where the driver is, so it is hidden until
    // the reroute puts the new route on the map.
    val routeOverlay = visiblePreview?.let { preview ->
        RouteOverlayState(
            preview = preview,
            palette = routePalette,
            showOrigin = !isNavigating,
            showBadges = !isNavigating,
            isNavigating = isNavigating,
            trimFromMeters = if (isNavigating) navigation?.traveledMeters else null,
            showSelectedRoute = navigation?.isOffRoute != true,
            // The intentional open destination ring appears only on the final approach, while
            // still on the route; route preview keeps its normal destination marker.
            showDestinationMarker = FinalApproachPolicy.shouldShowDestinationMarker(
                isNavigating = isNavigating,
                offRoute = navigation?.isOffRoute == true,
                remainingDistanceMeters = navigation?.remainingDistanceMeters,
            ),
        )
    }
    // Compact callout bubbles for the next 2-3 cross-streets or maneuvers ahead of the puck.
    val upcomingCallouts = if (navigation != null && !navigation.isOffRoute) {
        upcomingStreetCallouts(
            steps = routePreview?.selectedRoute?.steps.orEmpty(),
            stepIndex = navigation.stepIndex,
        )
    } else {
        emptyList()
    }
    // On-route uses the active step's road name; off-route and free drive use the current road
    // resolved by the reverse geocoder. Street-name abbreviations are applied by the pill.
    val currentStreetName = if (
        navigation != null &&
        !navigation.isOffRoute &&
        navigation.currentRoadName.isNotBlank()
    ) {
        navigation.currentRoadName
    } else {
        uiState.currentRoadName
    }
    val placePin = if (placeDetailsActive) {
        placeDetailsState?.place?.let { place -> PlacePinState(place = place, palette = routePalette) }
    } else {
        null
    }
    // Saved Home and Work pins follow the saved places flow: changing a shortcut moves its pin
    // and clearing it removes the pin on the next recomposition.
    val savedPins = savedPlacePins(savedPlaces)
    val locationPuck = uiState.userLocation?.let { location ->
        LocationPuckState(location = location, palette = puckPalette)
    }
    // The switches ride along with the overlay, so toggling live reports or traffic jams updates
    // the map layers at once without waiting for the next poll.
    val alertOverlay = AlertOverlayState(
        alerts = uiState.alerts,
        trafficJams = uiState.trafficJams,
        cameras = uiState.deFlockCameras,
        liveWazeReportsEnabled = uiState.settings.liveWazeReportsActive,
        trafficJamsEnabled = uiState.settings.isAlertCategoryVisible(RoadAlertCategory.TRAFFIC_JAM),
    )
    val selectedAlert = uiState.selectedAlert
    val selectedCamera = uiState.selectedCamera
    val hudState = speedHudState(
        speedMph = uiState.userLocation?.speedMph ?: uiState.driveState.speedMph,
        speedLimitMph = uiState.speedLimitMph,
        warningEnabled = uiState.settings.speedLimitWarning,
    )

    // Search bias and route origin: real device location first, map center only as a fallback.
    LaunchedEffect(uiState.userLocation) {
        searchViewModel.onUserLocationFix(uiState.userLocation)
    }
    LaunchedEffect(uiState.mapCenter) {
        uiState.mapCenter?.let(searchViewModel::onMapCenterChanged)
    }

    // Pull-up sheet state. The sheet is kept out of the way during navigation (zero peek height
    // and empty content), so the map instance stays alive across the navigation switch.
    val sheetState = rememberStandardBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded,
        skipHiddenState = true,
    )
    val scaffoldState = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)
    var shortcutSetup by remember { mutableStateOf<ShortcutSetupState?>(null) }
    val shortcutSearchTarget = shortcutSetup?.takeIf { it.addressSearchOpen }?.shortcut
    var focusSignal by remember { mutableStateOf(0) }
    var sheetExpanded by remember { mutableStateOf(false) }
    // True while the speed HUD and alert cards are not hidden by an active search, open sheet, or
    // the place details sheet.
    val hudVisible = !searchState.isFieldFocused && !sheetExpanded && !placeDetailsActive
    // The full tapped-alert card and its map spotlight show near the top while inspecting. They
    // stay away from the route preview, where the sheet already owns the screen.
    val showTappedAlert = selectedAlert != null && !previewActive && (isNavigating || hudVisible)
    val tappedAlert = selectedAlert?.takeIf { showTappedAlert }
    val passiveAlert = uiState.passiveAlert
    // Screen position of the tapped alert pin, updated by the map as the camera moves.
    var spotlightPosition by remember { mutableStateOf<Offset?>(null) }
    // Live screen position of the puck, updated by the map on every glided frame and camera move.
    var puckScreenPosition by remember { mutableStateOf<Offset?>(null) }
    // Live camera zoom, used to show the current-street pill only at street-level zoom.
    var cameraZoom by remember { mutableStateOf<Float?>(null) }
    // True while the camera follows the puck. The Recenter button shows only when it is false.
    var cameraFollowing by remember { mutableStateOf(true) }
    val showRecenter = !cameraFollowing
    val density = LocalDensity.current
    val bottomBarInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    // Compact collapsed peek: drag handle and the "Where to?" search bar only. Floating
    // controls (speed HUD, Recenter) sit just above this same height, plus the navigation inset.
    val peekContentHeight = WHERE_TO_COLLAPSED_CONTENT_HEIGHT
    // The sheet is out of the way during navigation, route preview, and place details.
    val sheetPeekHeight = if (isNavigating || previewActive || placeDetailsActive) {
        0.dp
    } else {
        peekContentHeight + bottomBarInset
    }

    fun hideSearchInput() {
        focusManager.clearFocus()
        keyboardController?.hide()
        searchViewModel.onSearchFieldFocusChanged(false)
    }

    fun closeShortcutAddressSearch() {
        val setup = shortcutSetup ?: return
        hideSearchInput()
        searchViewModel.onQueryChange("")
        shortcutSetup = setup.closeAddressSearch()
        sheetExpanded = false
        scope.launch { sheetState.partialExpand() }
    }

    fun cancelShortcutSetup() {
        shortcutSetup = null
        hideSearchInput()
        searchViewModel.onQueryChange("")
        sheetExpanded = false
        scope.launch { sheetState.partialExpand() }
    }

    fun collapseSheet() {
        hideSearchInput()
        val setup = shortcutSetup
        if (setup != null && setup.addressSearchOpen) {
            shortcutSetup = setup.closeAddressSearch()
        }
        searchViewModel.onQueryChange("")
        scope.launch { sheetState.partialExpand() }
    }

    fun selectPlace(place: PlaceResult) {
        val setup = shortcutSetup
        if (setup != null && setup.addressSearchOpen) {
            // Choosing a result for Home or Work fills the card's draft; Save still persists it.
            shortcutSetup = setup.selectSearchResult(place)
            hideSearchInput()
            searchViewModel.onQueryChange("")
            sheetExpanded = false
            scope.launch { sheetState.partialExpand() }
            return
        }
        savedPlacesViewModel.onPlaceChosen(place)
        hideSearchInput()
        searchViewModel.onQueryChange("")
        searchViewModel.onPlaceSelected(place)
        sheetExpanded = false
        scope.launch { sheetState.partialExpand() }
    }

    fun resetSearch() {
        if (shortcutSetup?.addressSearchOpen == true) {
            closeShortcutAddressSearch()
        } else {
            searchViewModel.onQueryChange("")
            collapseSheet()
        }
    }

    fun openShortcutAddressSearch() {
        val setup = shortcutSetup ?: return
        shortcutSetup = setup.openAddressSearch()
        searchViewModel.onQueryChange("")
        scope.launch {
            sheetState.expand()
            focusSignal += 1
        }
    }

    fun chooseShortcut(shortcut: PlaceShortcut) {
        val saved = savedPlaces.shortcut(shortcut)
        if (saved != null) {
            selectPlace(saved)
        } else {
            // Unset Home or Work opens the modal card; the keyboard stays closed until Search is tapped.
            shortcutSetup = shortcutSetupFor(shortcut, savedPlaces)
        }
    }

    fun editShortcut(shortcut: PlaceShortcut) {
        shortcutSetup = shortcutSetupFor(shortcut, savedPlaces)
    }

    fun saveShortcutSetup() {
        val setup = shortcutSetup ?: return
        val place = when (setup.selection) {
            ShortcutSetupSelection.CURRENT_LOCATION -> {
                val location = uiState.userLocation ?: return
                currentLocationPlace(location, context.getString(R.string.shortcut_current_location_name))
            }
            else -> setup.draft ?: return
        }
        savedPlacesViewModel.onShortcutChanged(setup.shortcut, place)
        shortcutSetup = null
    }

    fun removeShortcutSetup() {
        val setup = shortcutSetup ?: return
        savedPlacesViewModel.onShortcutChanged(setup.shortcut, null)
        shortcutSetup = null
    }

    // When the user pulls the sheet back down to the peek state, drop focus, hide the keyboard,
    // and reset the search so the resting sheet shows the "Where to?" bar again.
    LaunchedEffect(sheetState) {
        snapshotFlow { sheetState.currentValue }
            .distinctUntilChanged()
            .collect { value ->
                sheetExpanded = value == SheetValue.Expanded
                if (!sheetExpanded) {
                    hideSearchInput()
                    searchViewModel.onQueryChange("")
                    val setup = shortcutSetup
                    if (setup != null && setup.addressSearchOpen) {
                        shortcutSetup = setup.closeAddressSearch()
                    }
                }
            }
    }

    // Back closes the place details sheet or route preview, resets an active search, or collapses
    // the open sheet, instead of leaving the map screen. During guidance Back is consumed without
    // ending the trip, so only the End button or choosing a new destination leaves navigation.
    BackHandler(
        enabled = isNavigating || previewActive || placeDetailsActive || sheetExpanded ||
            searchState.isFieldFocused || shortcutSetup != null,
    ) {
        when {
            isNavigating -> Unit
            shortcutSetup?.addressSearchOpen == true -> closeShortcutAddressSearch()
            searchState.isFieldFocused -> resetSearch()
            previewActive -> searchViewModel.onRoutePreviewDismissed()
            placeDetailsActive -> searchViewModel.onPlaceDetailsDismissed()
            shortcutSetup != null -> cancelShortcutSetup()
            else -> collapseSheet()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
    BottomSheetScaffold(
        modifier = Modifier.fillMaxSize(),
        scaffoldState = scaffoldState,
        sheetPeekHeight = sheetPeekHeight,
        sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetContainerColor = SheetContainerColor,
        sheetContentColor = SheetContentColor,
        sheetDragHandle = null,
        sheetContent = {
            if (!isNavigating && !previewActive && !placeDetailsActive) {
                WhereToSheet(
                    searchState = searchState,
                    savedPlaces = savedPlaces,
                    shortcutTarget = shortcutSearchTarget,
                    isExpanded = sheetExpanded,
                    focusSignal = focusSignal,
                    onQueryChange = searchViewModel::onQueryChange,
                    onFocusChanged = { focused ->
                        searchViewModel.onSearchFieldFocusChanged(focused)
                        if (focused) scope.launch { sheetState.expand() }
                    },
                    onPlaceClick = ::selectPlace,
                    onBackClick = ::resetSearch,
                    onShortcutClick = ::chooseShortcut,
                    onCancelShortcut = ::cancelShortcutSetup,
                    onShortcutLongClick = ::editShortcut,
                )
            }
        },
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            MapCanvas(
                styleJson = uiState.styleJson,
                buildings3D = uiState.settings.buildings3D,
                viewMode = uiState.settings.mapViewMode,
                autoZoom = uiState.settings.autoZoom,
                driveState = uiState.driveState,
                recenterRequest = uiState.recenterRequest,
                routeOverlay = routeOverlay,
                placePin = placePin,
                savedPins = savedPins,
                offRoute = navigation?.isOffRoute == true,
                routeTraveledMeters = navigation?.takeIf { !it.isOffRoute }?.traveledMeters,
                locationPuck = locationPuck,
                alertOverlay = alertOverlay,
                spotlightLocation = tappedAlert?.location,
                onSpotlightPositionChanged = { position -> spotlightPosition = position },
                upcomingCallouts = upcomingCallouts,
                onPuckScreenPositionChanged = { position -> puckScreenPosition = position },
                onCameraZoomChanged = { zoom -> cameraZoom = zoom },
                onAlertTapped = viewModel::onAlertTapped,
                onMapTapped = viewModel::onMapTapped,
                onCameraTapped = viewModel::onCameraTapped,
                onRouteTapped = searchViewModel::onRouteSelected,
                onMapCenterChanged = viewModel::onMapCenterChanged,
                onFollowChanged = { following -> cameraFollowing = following },
                modifier = Modifier.fillMaxSize(),
            )
            // Soft spotlight on the tapped alert pin, above the map and below the controls and
            // cards. It has no pointer input, so map gestures still work.
            AlertSpotlightOverlay(
                position = if (tappedAlert != null) spotlightPosition else null,
                modifier = Modifier.fillMaxSize(),
            )
            // Compact current-street pill under the puck, above the map and below the controls.
            // It has no pointer input, so map gestures still work.
            CurrentStreetPill(
                streetName = currentStreetName,
                puckPosition = puckScreenPosition,
                puckRadiusPx = with(density) { PhoneNavCameraConfig.PUCK_OUTER_RADIUS_DP.dp.toPx() },
                modifier = Modifier.fillMaxSize(),
                cameraZoom = cameraZoom,
            )

            if (navigation != null) {
                // Active navigation: instruction banner on top, tapped or passive alert below it,
                // HUD, recenter, and trip bar at the bottom. No search sheet is shown, so nothing
                // collides with the panels.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // While off-route and rerouting, the previous route's step is locked out
                        // (null), so the banner only shows the rerouting message and a neutral icon.
                        NavigationInstructionBanner(
                            instruction = navigation.step?.instruction
                                ?: stringResource(R.string.navigation_follow_route),
                            icon = navigation.step?.icon ?: ManeuverIcon.STRAIGHT,
                            distanceMeters = navigation.distanceToStepMeters,
                            isRerouting = navigation.isOffRoute,
                            nextStepPreview = followUpPreview(navigation.step, navigation.nextStep),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // A tapped alert opens the full card below the banner. A passive pop-up
                        // stays compact below the banner, so the maneuver banner is never covered.
                        if (tappedAlert != null) {
                            Spacer(Modifier.height(10.dp))
                            AlertDetailsCard(
                                details = tappedAlert,
                                userLocation = uiState.userLocation?.coordinate,
                                thumbsUpActive = tappedAlert.id in uiState.confirmedAlertIds,
                                onThumbsUpClick = { viewModel.onAlertThumbsUp(tappedAlert.id) },
                                onNotThereClick = { viewModel.onAlertNotThere(tappedAlert.id) },
                            )
                        } else if (passiveAlert != null) {
                            Spacer(Modifier.height(8.dp))
                            CompactAlertDetailsCard(
                                details = passiveAlert,
                                userLocation = uiState.userLocation?.coordinate,
                                thumbsUpActive = passiveAlert.id in uiState.confirmedAlertIds,
                                onThumbsUpClick = { viewModel.onAlertThumbsUp(passiveAlert.id) },
                                onDismiss = viewModel::onPassiveAlertDismissed,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (selectedCamera != null) {
                            CameraDetailsCard(
                                camera = selectedCamera,
                                userLocation = uiState.userLocation?.coordinate,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        // The speed cluster sits on the right and the Recenter button, shown only
                        // while the camera is not following the puck, sits on the left. Neither
                        // overlaps the other or the trip bar below.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AnimatedVisibility(
                                visible = showRecenter,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                RecenterButton(onClick = viewModel::onRecenterRequested)
                            }
                            Spacer(Modifier.weight(1f))
                            SpeedHud(state = hudState)
                        }
                        Spacer(Modifier.height(10.dp))
                        NavigationTripBar(
                            etaText = timeFormat.format(Date(navigation.etaEpochMillis)),
                            remainingTimeText = formatDuration(navigation.remainingDurationSeconds),
                            remainingDistanceText = stringResource(
                                R.string.navigation_remaining_distance,
                                formatMetersAsMiles(navigation.remainingDistanceMeters),
                            ),
                            onEnd = searchViewModel::onEndNavigation,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                // Dim the map behind an open sheet; a tap on the map collapses the sheet.
                if (sheetExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.22f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = ::collapseSheet,
                            ),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                ) {
                    // Settings stays at the top-right above the scrim, so the map stays easy to
                    // control while searching. It steps aside while the tapped alert card fills
                    // the top of the screen; the Recenter button stays at the bottom-left.
                    if (!showTappedAlert) {
                        MapActionButton(
                            onClick = onOpenSettings,
                            contentDescription = stringResource(R.string.open_settings),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = 16.dp, top = 12.dp),
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                    // The place details sheet and route preview put a back button at the top-left,
                    // like Waze. Back from the preview returns to the place details sheet.
                    if (previewActive || placeDetailsActive) {
                        MapActionButton(
                            onClick = {
                                if (previewActive) {
                                    searchViewModel.onRoutePreviewDismissed()
                                } else {
                                    searchViewModel.onPlaceDetailsDismissed()
                                }
                            },
                            contentDescription = stringResource(
                                if (previewActive) R.string.route_close else R.string.place_close,
                            ),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 16.dp, top = 12.dp),
                            icon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                    // Tapped alert inspection card: near the top below the status bar, clear of the
                    // map spotlight in the center and the bottom controls.
                    if (tappedAlert != null) {
                        AlertDetailsCard(
                            details = tappedAlert,
                            userLocation = uiState.userLocation?.coordinate,
                            thumbsUpActive = tappedAlert.id in uiState.confirmedAlertIds,
                            onThumbsUpClick = { viewModel.onAlertThumbsUp(tappedAlert.id) },
                            onNotThereClick = { viewModel.onAlertNotThere(tappedAlert.id) },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        )
                    }

                    // The speed cluster sits at the bottom-right, anchored just above the resting
                    // sheet peek height (or just above the route preview sheet, which is taller)
                    // and clear of the Recenter button and the sheet edge. Cards stack above it.
                    // The speed cluster fades out while the search bar is focused (keyboard open)
                    // or the sheet is expanded.
                    val hudBottom = when {
                        previewActive -> previewSheetHeight
                        placeDetailsActive -> PLACE_DETAILS_COLLAPSED_HEIGHT
                        else -> peekContentHeight
                    } + 12.dp
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = hudBottom),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (hudVisible) {
                            if (selectedCamera != null) {
                                CameraDetailsCard(
                                    camera = selectedCamera,
                                    userLocation = uiState.userLocation?.coordinate,
                                )
                                Spacer(Modifier.height(10.dp))
                            } else if (passiveAlert != null && !showTappedAlert) {
                                // Passive pop-up while driving: compact at the bottom above the
                                // search bar, so it does not cover the map or the top controls.
                                CompactAlertDetailsCard(
                                    details = passiveAlert,
                                    userLocation = uiState.userLocation?.coordinate,
                                    thumbsUpActive = passiveAlert.id in uiState.confirmedAlertIds,
                                    onThumbsUpClick = { viewModel.onAlertThumbsUp(passiveAlert.id) },
                                    onDismiss = viewModel::onPassiveAlertDismissed,
                                )
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        // Recenter sits at the bottom-left, across from the speed HUD, so it stays
                        // usable while a tapped alert card is open at the top and clear of the
                        // sheet and the speed cluster.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AnimatedVisibility(
                                visible = showRecenter,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                RecenterButton(onClick = viewModel::onRecenterRequested)
                            }
                            Spacer(Modifier.weight(1f))
                            AnimatedVisibility(
                                visible = hudVisible,
                                enter = fadeIn(),
                                exit = fadeOut(),
                            ) {
                                SpeedHud(state = hudState)
                            }
                        }
                    }
                }
                // Route preview sheet: dark bottom panel with the selected route summary, the
                // "Avoid" options pill, and "Go now". It starts at the screen bottom and keeps its
                // buttons above the navigation bar.
                if (previewActive) {
                    RoutePreviewSheet(
                        state = routeState,
                        onSelectRoute = searchViewModel::onRouteSelected,
                        onPreferencesChanged = searchViewModel::onRoutePreferencesChanged,
                        onRetry = searchViewModel::onRouteRetry,
                        onStart = searchViewModel::onStartNavigation,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(previewSheetHeight + bottomBarInset),
                    )
                }
                // Place details sheet (step 1): destination details, actions, expandable hours,
                // and the pinned "View routes" button. It floats over the map above the sheet.
                if (placeDetailsActive) {
                    val details = placeDetailsState ?: return@Box
                    val place = details.place
                    PlaceDetailsSheet(
                        place = place,
                        isSaved = savedPlaces.isSaved(place.id),
                        isLoadingDetails = details.isLoadingDetails,
                        onSaveClick = { savedPlacesViewModel.onSavedToggled(place) },
                        onCallClick = { openDialer(context, place.phone) },
                        onShareClick = { sharePlace(context, place) },
                        onMoreClick = { openInMaps(context, place) },
                        onViewRoutesClick = searchViewModel::onViewRoutes,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
        val setupCard = shortcutSetup
        if (setupCard != null && !setupCard.addressSearchOpen) {
            ShortcutSetupCard(
                state = setupCard,
                userLocation = uiState.userLocation,
                onUseCurrentLocation = {
                    val location = uiState.userLocation
                    if (location != null) {
                        shortcutSetup = shortcutSetup?.selectCurrentLocation(
                            location,
                            context.getString(R.string.shortcut_current_location_name),
                        )
                    }
                },
                onSearchClick = ::openShortcutAddressSearch,
                onSaveClick = ::saveShortcutSetup,
                onCancelClick = ::cancelShortcutSetup,
                onRemoveClick = ::removeShortcutSetup,
            )
        }
    }
}

/** Opens the dialer with [phone] filled in. Does nothing when no dialer can handle the intent. */
private fun openDialer(context: Context, phone: String) {
    val number = phone.trim()
    if (number.isEmpty()) return
    val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No dialer on this device: keep the sheet open without crashing.
    }
}

/** Shares the place name, address, and map link through the system share sheet. */
private fun sharePlace(context: Context, place: PlaceResult) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, placeShareText(place))
    }
    try {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.place_share)))
    } catch (_: ActivityNotFoundException) {
        // No app can receive shared text: keep the sheet open without crashing.
    }
}

/** Opens the place in another maps app through a geo URI, or its web map link as a fallback. */
private fun openInMaps(context: Context, place: PlaceResult) {
    val geo = Intent(Intent.ACTION_VIEW, Uri.parse(placeGeoUri(place)))
    try {
        context.startActivity(geo)
    } catch (_: ActivityNotFoundException) {
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(placeWebMapUrl(place)))
        try {
            context.startActivity(web)
        } catch (_: ActivityNotFoundException) {
            // No maps app and no browser: keep the sheet open without crashing.
        }
    }
}
