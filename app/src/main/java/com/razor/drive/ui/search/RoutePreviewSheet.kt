package com.razor.drive.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.hasRouteAvoidingHighways
import com.razor.drive.model.usesHighways

/** Height of the route preview sheet content above the navigation bar when routes are ready. */
val ROUTE_PREVIEW_SHEET_HEIGHT = 356.dp

/** Shorter height of the route preview sheet while routes load or after a failure. */
val ROUTE_PREVIEW_SHEET_COMPACT_HEIGHT = 176.dp

/** Highest number of route options shown side by side in the sheet. */
private const val MAX_ROUTE_OPTIONS = 3

/**
 * Dark, Waze-style bottom sheet of the multi-route preview.
 *
 * While routes load it shows the destination and a spinner, and on failure the error with a retry
 * button. When routes are ready it shows the selected route's travel time and distance, the
 * destination, the main roads it uses ("Via …"), and a status line: "Best route", "Alternative
 * route", "Avoids highways", or "No route avoids highways". Below that sit one chip per route
 * option with its time and distance (the fastest chip carries the "Best" tag), an "Avoid highways"
 * toggle, and the primary "Go now" button that starts turn-by-turn guidance. The bottom line names
 * the routing data source.
 *
 * The sheet is dark whatever the app theme is, like the "Where to?" sheet. It consumes taps, so a
 * touch on the sheet never reaches the map below.
 *
 * @param state Current route preview state.
 * @param onSelectRoute Called with the id of the route the user picks.
 * @param onAvoidHighwaysChanged Called with the new "Avoid highways" setting.
 * @param onRetry Called when the user retries a failed request.
 * @param onStart Called when the user taps "Go now" to start navigation on the selected route.
 */
@Composable
fun RoutePreviewSheet(
    state: RouteUiState,
    onSelectRoute: (String) -> Unit,
    onAvoidHighwaysChanged: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state is RouteUiState.None) return
    Surface(
        modifier = modifier.pointerInput(Unit) { detectTapGestures { } },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = SheetContainerColor,
        contentColor = SheetContentColor,
        shadowElevation = 12.dp,
    ) {
        MaterialTheme(colorScheme = SheetColorScheme) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp),
            ) {
                SheetGrabber()
                when (state) {
                    RouteUiState.None -> Unit
                    is RouteUiState.Loading -> PreviewMessage(
                        title = state.destination.name,
                        subtitle = state.destination.subtitle,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.route_searching),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is RouteUiState.Failed -> PreviewFailure(state, onRetry)
                    is RouteUiState.Ready -> PreviewReady(
                        state = state,
                        onSelectRoute = onSelectRoute,
                        onAvoidHighwaysChanged = onAvoidHighwaysChanged,
                        onStart = onStart,
                    )
                }
            }
        }
    }
}

/** Small rounded grabber at the top of the sheet. */
@Composable
private fun SheetGrabber(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 38.dp, height = 4.dp)
                .background(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(50),
                ),
        )
    }
}

@Composable
private fun PreviewMessage(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

@Composable
private fun PreviewFailure(state: RouteUiState.Failed, onRetry: () -> Unit) {
    val message = when (state.failure) {
        RouteFailure.NETWORK -> R.string.route_error_network
        RouteFailure.NO_ROUTE -> R.string.route_error_no_route
    }
    PreviewMessage(title = state.destination.name, subtitle = state.destination.subtitle) {
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
    FilledTonalButton(onClick = onRetry) {
        Text(text = stringResource(R.string.route_retry))
    }
}

@Composable
private fun ColumnScope.PreviewReady(
    state: RouteUiState.Ready,
    onSelectRoute: (String) -> Unit,
    onAvoidHighwaysChanged: (Boolean) -> Unit,
    onStart: () -> Unit,
) {
    val preview = state.preview
    val selected = preview.selectedRoute
    val fastest = preview.routes.first()
    val avoidHighways = state.preferences.avoidHighways
    val canAvoidHighways = hasRouteAvoidingHighways(preview.routes, state.preferences)
    val statusRes = when {
        avoidHighways && !canAvoidHighways -> R.string.route_no_avoid_highways
        selected.id == fastest.id -> R.string.route_best
        avoidHighways -> R.string.route_avoids_highways
        else -> R.string.route_alternative
    }
    val statusColor = if (avoidHighways && !canAvoidHighways) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = formatDuration(selected.durationSeconds),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatMiles(selected.distanceMiles),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(bottom = 3.dp),
        )
    }
    Text(
        text = preview.destination.name,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp),
    )
    routeViaSummary(selected)?.let { roads ->
        Text(
            text = stringResource(R.string.route_via, roads),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Text(
        text = stringResource(statusRes),
        style = MaterialTheme.typography.labelMedium,
        color = statusColor,
        maxLines = 1,
        modifier = Modifier.padding(top = 2.dp),
    )

    val options = preview.routes.take(MAX_ROUTE_OPTIONS)
    if (options.size > 1) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { route ->
                RouteOption(
                    route = route,
                    selected = route.id == selected.id,
                    best = route.id == fastest.id,
                    onClick = { onSelectRoute(route.id) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    FilterChip(
        selected = avoidHighways,
        onClick = { onAvoidHighwaysChanged(!avoidHighways) },
        label = { Text(text = stringResource(R.string.route_avoid_highways)) },
        leadingIcon = if (avoidHighways) {
            {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            null
        },
    )

    Spacer(Modifier.weight(1f))
    Button(
        onClick = onStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_navigation),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.route_go_now),
            style = MaterialTheme.typography.titleMedium,
        )
    }
    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(R.string.route_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun RouteOption(
    route: DrivingRoute,
    selected: Boolean,
    best: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
        contentColor = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) colorScheme.primary else colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = formatDuration(route.durationSeconds),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (best) {
                    stringResource(R.string.route_best_with_distance, formatMiles(route.distanceMiles))
                } else {
                    formatMiles(route.distanceMiles)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (best) colorScheme.primary else colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
