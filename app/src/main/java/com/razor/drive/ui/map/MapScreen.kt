package com.razor.drive.ui.map

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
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
import com.razor.drive.ui.navigation.NavigationInstructionBanner
import com.razor.drive.ui.navigation.NavigationTripBar
import com.razor.drive.ui.search.RoutePreviewCard
import com.razor.drive.ui.search.RouteUiState
import com.razor.drive.ui.search.SearchBarPill
import com.razor.drive.ui.search.SearchResultsPanel
import com.razor.drive.ui.search.SearchViewModel
import com.razor.drive.ui.search.formatDuration
import com.razor.drive.ui.search.formatMetersAsMiles
import java.util.Date

/**
 * Map screen: a full-screen MapLibre map with the search pill and Settings button at the top, the
 * search results panel under the pill, the route preview card and recenter button at the bottom.
 *
 * During active navigation the search bar and route card give way to a top turn-by-turn instruction
 * banner and a compact bottom trip bar with ETA, remaining time and distance, and the End button.
 * The camera follows the tilted 3D heading-up driving view on the selected route.
 *
 * Real device location is collected while the screen is visible and drives the location puck, the
 * camera, the search bias, the route origin, and navigation progress.
 *
 * All controls sit inside the safe drawing insets, so they stay clear of the status bar, display
 * cutouts, and the navigation bar on every device.
 */
@Composable
fun MapScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MapViewModel = viewModel(factory = AppViewModelProvider.Factory),
    searchViewModel: SearchViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val searchState by searchViewModel.uiState.collectAsStateWithLifecycle()
    val routeState by searchViewModel.routeState.collectAsStateWithLifecycle()
    val navigationState by searchViewModel.navigationState.collectAsStateWithLifecycle()

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }

    val navigation = navigationState
    val isNavigating = navigation != null

    // Track real device location while the map screen is visible. Collection starts again on every
    // start, so a location permission granted in Android Settings takes effect on return.
    LifecycleStartEffect(viewModel) {
        viewModel.startLocationUpdates()
        onStopOrDispose { viewModel.stopLocationUpdates() }
    }

    // Keep the camera in the 3D driving view for the whole time navigation is active.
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
    val routeOverlay = visiblePreview?.let { preview -> RouteOverlayState(preview = preview, palette = routePalette) }
    val locationPuck = uiState.userLocation?.let { location ->
        LocationPuckState(location = location, palette = puckPalette)
    }
    val alertOverlay = if (uiState.alerts.isEmpty() && uiState.trafficJams.isEmpty() && uiState.deFlockCameras.isEmpty()) {
        null
    } else {
        AlertOverlayState(
            alerts = uiState.alerts,
            trafficJams = uiState.trafficJams,
            cameras = uiState.deFlockCameras,
        )
    }
    val selectedAlert = uiState.selectedAlert
    val selectedCamera = uiState.selectedCamera

    // Search bias and route origin: real device location first, map center only as a fallback.
    LaunchedEffect(uiState.userLocation?.coordinate) {
        searchViewModel.onUserLocationChanged(uiState.userLocation?.coordinate)
    }
    LaunchedEffect(uiState.mapCenter) {
        uiState.mapCenter?.let(searchViewModel::onMapCenterChanged)
    }

    Box(modifier = modifier.fillMaxSize()) {
        MapCanvas(
            styleJson = uiState.styleJson,
            buildings3D = uiState.settings.buildings3D,
            driveState = uiState.driveState,
            recenterRequest = uiState.recenterRequest,
            routeOverlay = routeOverlay,
            locationPuck = locationPuck,
            alertOverlay = alertOverlay,
            onAlertTapped = viewModel::onAlertTapped,
            onCameraTapped = viewModel::onCameraTapped,
            onMapCenterChanged = viewModel::onMapCenterChanged,
            modifier = Modifier.fillMaxSize(),
        )

        // Single overlay layer for all controls. The safe drawing insets keep the controls below the
        // status bar icons and above the navigation bar.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            if (navigation != null) {
                NavigationInstructionBanner(
                    instruction = navigation.step?.instruction
                        ?: stringResource(R.string.navigation_follow_route),
                    icon = navigation.step?.icon ?: ManeuverIcon.STRAIGHT,
                    distanceMeters = navigation.distanceToStepMeters,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )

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
                    } else if (selectedAlert != null) {
                        AlertDetailsCard(
                            details = selectedAlert,
                            userLocation = uiState.userLocation?.coordinate,
                            onDismiss = viewModel::onAlertDismissed,
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        RecenterButton(onClick = viewModel::onRecenterRequested)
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
            } else {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SearchBarPill(
                            query = searchState.query,
                            onQueryChange = searchViewModel::onQueryChange,
                            onFocusChanged = searchViewModel::onSearchFieldFocusChanged,
                            modifier = Modifier.weight(1f),
                        )
                        MapActionButton(
                            onClick = onOpenSettings,
                            contentDescription = stringResource(R.string.open_settings),
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                    AnimatedVisibility(
                        visible = searchState.isPanelVisible,
                        enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
                    ) {
                        SearchResultsPanel(
                            state = searchState,
                            onPlaceClick = { place ->
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                searchViewModel.onPlaceSelected(place)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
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
                    // The route card steps aside while the results panel is open, so the two never overlap.
                    // While an alert card is open it takes the bottom slot, and the route card returns on close.
                    val showRouteCard = routeState !is RouteUiState.None && !searchState.isPanelVisible
                    if (selectedCamera != null) {
                        CameraDetailsCard(
                            camera = selectedCamera,
                            userLocation = uiState.userLocation?.coordinate,
                            onDismiss = viewModel::onCameraDismissed,
                        )
                        Spacer(Modifier.height(12.dp))
                    } else if (selectedAlert != null) {
                        AlertDetailsCard(
                            details = selectedAlert,
                            userLocation = uiState.userLocation?.coordinate,
                            onDismiss = viewModel::onAlertDismissed,
                        )
                        Spacer(Modifier.height(12.dp))
                    } else if (showRouteCard) {
                        RoutePreviewCard(
                            state = routeState,
                            onSelectRoute = searchViewModel::onRouteSelected,
                            onRetry = searchViewModel::onRouteRetry,
                            onDismiss = searchViewModel::onRoutePreviewDismissed,
                            onStart = searchViewModel::onStartNavigation,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        RecenterButton(onClick = viewModel::onRecenterRequested)
                    }
                }
            }
        }
    }
}
