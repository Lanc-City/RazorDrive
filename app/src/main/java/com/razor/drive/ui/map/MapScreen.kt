package com.razor.drive.ui.map

import android.text.format.DateFormat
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
import com.razor.drive.ui.navigation.NavigationInstructionBanner
import com.razor.drive.ui.navigation.NavigationTripBar
import com.razor.drive.ui.search.ROUTE_PREVIEW_SHEET_COMPACT_HEIGHT
import com.razor.drive.ui.search.ROUTE_PREVIEW_SHEET_HEIGHT
import com.razor.drive.ui.search.RoutePreviewSheet
import com.razor.drive.ui.search.RouteUiState
import com.razor.drive.ui.search.SearchViewModel
import com.razor.drive.ui.search.SheetContainerColor
import com.razor.drive.ui.search.SheetContentColor
import com.razor.drive.ui.search.WhereToSheet
import com.razor.drive.ui.search.formatDuration
import com.razor.drive.ui.search.formatMetersAsMiles
import java.util.Date
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

// Height of the resting sheet content above the navigation bar in the peek state: drag handle,
// search bar, status line, the Home / Work pills, and a small bottom margin.
private val SHEET_PEEK_CONTENT_HEIGHT = 162.dp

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
    val routeState by searchViewModel.routeState.collectAsStateWithLifecycle()
    val navigationState by searchViewModel.navigationState.collectAsStateWithLifecycle()
    val savedPlaces by savedPlacesViewModel.savedPlaces.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    val scope = rememberCoroutineScope()

    val navigation = navigationState
    val isNavigating = navigation != null
    // True while the route preview (routes loading, ready, or failed) takes the place of the
    // "Where to?" sheet. It ends when the preview is closed or guidance starts.
    val previewActive = !isNavigating &&
        routeState !is RouteUiState.None &&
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

    // Keep the camera in the driving view for the whole time navigation is active.
    LaunchedEffect(isNavigating) {
        viewModel.setNavigating(isNavigating)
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
    )
    val puckPalette = LocationPuckPalette(
        dotColor = colorScheme.primary.toArgb(),
        strokeColor = colorScheme.surface.toArgb(),
        headingColor = colorScheme.primary.toArgb(),
        accuracyColor = colorScheme.primary.toArgb(),
    )
    val routePreview = (routeState as? RouteUiState.Ready)?.preview
    // During navigation only the selected route stays on the map, so alternatives do not distract.
    val visiblePreview = if (isNavigating) {
        routePreview?.let { preview -> preview.copy(routes = listOf(preview.selectedRoute)) }
    } else {
        routePreview
    }
    // While navigating, the puck marks the position, so the route start dot is left out to keep a
    // single dot on the map, and the route bubbles are left out too. The preview shows both, with a
    // bubble on every route option.
    val routeOverlay = visiblePreview?.let { preview ->
        RouteOverlayState(
            preview = preview,
            palette = routePalette,
            showOrigin = !isNavigating,
            showBadges = !isNavigating,
        )
    }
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
    var shortcutTarget by remember { mutableStateOf<PlaceShortcut?>(null) }
    var focusSignal by remember { mutableStateOf(0) }
    var sheetExpanded by remember { mutableStateOf(false) }
    // True while the speed HUD and alert cards are not hidden by an active search or open sheet.
    val hudVisible = !searchState.isFieldFocused && !sheetExpanded
    // The full tapped-alert card and its map spotlight show near the top while inspecting. They
    // stay away from the route preview, where the sheet already owns the screen.
    val showTappedAlert = selectedAlert != null && !previewActive && (isNavigating || hudVisible)
    val tappedAlert = selectedAlert?.takeIf { showTappedAlert }
    val passiveAlert = uiState.passiveAlert
    // Screen position of the tapped alert pin, updated by the map as the camera moves.
    var spotlightPosition by remember { mutableStateOf<Offset?>(null) }
    // True while the camera follows the puck. The Recenter button shows only when it is false.
    var cameraFollowing by remember { mutableStateOf(true) }
    val showRecenter = !cameraFollowing
    val density = LocalDensity.current
    val bottomBarInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val peekContentHeight = SHEET_PEEK_CONTENT_HEIGHT
    // The sheet is out of the way during navigation and while the route preview sheet is shown.
    val sheetPeekHeight = if (isNavigating || previewActive) 0.dp else peekContentHeight + bottomBarInset

    fun hideSearchInput() {
        focusManager.clearFocus()
        keyboardController?.hide()
        searchViewModel.onSearchFieldFocusChanged(false)
    }

    fun collapseSheet() {
        hideSearchInput()
        shortcutTarget = null
        searchViewModel.onQueryChange("")
        scope.launch { sheetState.partialExpand() }
    }

    fun selectPlace(place: PlaceResult) {
        val target = shortcutTarget
        if (target != null) {
            savedPlacesViewModel.onShortcutChanged(target, place)
            shortcutTarget = null
        }
        savedPlacesViewModel.onPlaceChosen(place)
        hideSearchInput()
        searchViewModel.onQueryChange("")
        searchViewModel.onPlaceSelected(place)
        scope.launch { sheetState.partialExpand() }
    }

    fun resetSearch() {
        searchViewModel.onQueryChange("")
        collapseSheet()
    }

    fun goToPlace(place: PlaceResult) {
        val target = shortcutTarget
        if (target != null) {
            savedPlacesViewModel.onShortcutChanged(target, place)
            shortcutTarget = null
        }
        savedPlacesViewModel.onPlaceChosen(place)
        hideSearchInput()
        searchViewModel.onQueryChange("")
        searchViewModel.onGoToPlace(place)
        scope.launch { sheetState.partialExpand() }
    }

    fun chooseShortcut(shortcut: PlaceShortcut) {
        val saved = savedPlaces.shortcut(shortcut)
        if (saved != null) {
            selectPlace(saved)
        } else {
            shortcutTarget = shortcut
            searchViewModel.onQueryChange("")
            scope.launch {
                sheetState.expand()
                focusSignal += 1
            }
        }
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
                    shortcutTarget = null
                    searchViewModel.onQueryChange("")
                }
            }
    }

    // Back closes the route preview, resets an active search, or collapses the open sheet, instead
    // of leaving the map screen.
    BackHandler(
        enabled = !isNavigating &&
            (previewActive || sheetExpanded || searchState.isFieldFocused || shortcutTarget != null),
    ) {
        when {
            searchState.isFieldFocused -> resetSearch()
            previewActive -> searchViewModel.onRoutePreviewDismissed()
            else -> collapseSheet()
        }
    }

    BottomSheetScaffold(
        modifier = modifier.fillMaxSize(),
        scaffoldState = scaffoldState,
        sheetPeekHeight = sheetPeekHeight,
        sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetContainerColor = SheetContainerColor,
        sheetContentColor = SheetContentColor,
        sheetDragHandle = null,
        sheetContent = {
            if (!isNavigating && !previewActive) {
                WhereToSheet(
                    searchState = searchState,
                    savedPlaces = savedPlaces,
                    shortcutTarget = shortcutTarget,
                    isExpanded = sheetExpanded,
                    focusSignal = focusSignal,
                    onQueryChange = searchViewModel::onQueryChange,
                    onFocusChanged = { focused ->
                        searchViewModel.onSearchFieldFocusChanged(focused)
                        if (focused) scope.launch { sheetState.expand() }
                    },
                    onPlaceClick = ::selectPlace,
                    onGoClick = ::goToPlace,
                    onBackClick = ::resetSearch,
                    onShortcutClick = ::chooseShortcut,
                    onCancelShortcut = ::collapseSheet,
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
                offRoute = navigation?.isOffRoute == true,
                locationPuck = locationPuck,
                alertOverlay = alertOverlay,
                spotlightLocation = tappedAlert?.location,
                onSpotlightPositionChanged = { position -> spotlightPosition = position },
                onAlertTapped = viewModel::onAlertTapped,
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
                        NavigationInstructionBanner(
                            instruction = navigation.step?.instruction
                                ?: stringResource(R.string.navigation_follow_route),
                            icon = navigation.step?.icon ?: ManeuverIcon.STRAIGHT,
                            distanceMeters = navigation.distanceToStepMeters,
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
                                onDismiss = viewModel::onAlertDismissed,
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
                                onDismiss = viewModel::onCameraDismissed,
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
                    // The route preview puts a back button at the top-left, like Waze, to close the
                    // preview and return to the "Where to?" sheet.
                    if (previewActive) {
                        MapActionButton(
                            onClick = searchViewModel::onRoutePreviewDismissed,
                            contentDescription = stringResource(R.string.route_close),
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
                            onDismiss = viewModel::onAlertDismissed,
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
                    val hudBottom = (if (previewActive) previewSheetHeight else peekContentHeight) + 12.dp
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
                                    onDismiss = viewModel::onCameraDismissed,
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
                // Route preview sheet: dark bottom panel with the route summary, route options,
                // the "Avoid highways" toggle, and "Go now". It starts at the screen bottom and
                // keeps its buttons above the navigation bar.
                if (previewActive) {
                    RoutePreviewSheet(
                        state = routeState,
                        onSelectRoute = searchViewModel::onRouteSelected,
                        onAvoidHighwaysChanged = searchViewModel::onAvoidHighwaysChanged,
                        onRetry = searchViewModel::onRouteRetry,
                        onStart = searchViewModel::onStartNavigation,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(previewSheetHeight + bottomBarInset),
                    )
                }
            }
        }
    }
}
