package com.razor.drive.ui.search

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.RoadRestriction
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.hasRouteAvoidingHighways

/** Height of the route preview sheet content above the navigation bar when routes are ready. */
val ROUTE_PREVIEW_SHEET_HEIGHT = 356.dp

/** Shorter height of the route preview sheet while routes load or after a failure. */
val ROUTE_PREVIEW_SHEET_COMPACT_HEIGHT = 176.dp

/** Warm text and icon color for restrictions that are not full road closures. */
private val RESTRICTION_NOTICE_COLOR = Color(0xFFFFC857)

/** Orange text and icon color for toll road notices. */
private val TOLL_NOTICE_COLOR = Color(0xFFFFB74D)

/**
 * Dark, Waze-style bottom sheet of the multi-route preview (step 2 of the destination flow).
 *
 * While routes load it shows the destination and a spinner, and on failure the error with a retry
 * button. When routes are ready it shows the selected route's travel time and distance, the
 * destination, the main roads it uses ("Via …"), and a status line: "Best route", "Alternative
 * route", "Avoids highways", or "No route avoids highways". Road closure, toll, and restriction
 * notices from the selected route appear below the status in red for closures, orange for tolls,
 * and amber for other restrictions; the notice list scrolls when it is long. Route callout pills on the
 * map select the active route. Below the notices sits an "Avoid" pill that opens a menu for tolls, highways,
 * and ferries; changing an option requests routes again. The primary "Go now" button starts
 * turn-by-turn guidance. The bottom line names the routing data source.
 *
 * The sheet is dark whatever the app theme is, like the "Where to?" sheet. It consumes taps, so a
 * touch on the sheet never reaches the map below.
 *
 * @param state Current route preview state.
 * @param onSelectRoute Called with the id of the route the user picks.
 * @param onPreferencesChanged Called with the changed Avoid options.
 * @param onRetry Called when the user retries a failed request.
 * @param onStart Called when the user taps "Go now" to start navigation on the selected route.
 */
@Composable
fun RoutePreviewSheet(
    state: RouteUiState,
    onSelectRoute: (String) -> Unit,
    onPreferencesChanged: (RoutePreferences) -> Unit,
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
                        onPreferencesChanged = onPreferencesChanged,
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
    onPreferencesChanged: (RoutePreferences) -> Unit,
    onStart: () -> Unit,
) {
    val preview = state.preview
    val selected = preview.selectedRoute
    val fastest = preview.routes.first()
    val preferences = state.preferences
    val avoidHighways = preferences.avoidHighways
    val canAvoidHighways = hasRouteAvoidingHighways(preview.routes, preferences)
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

    val notices = selected.restrictions.filter { it.text.isNotBlank() }
    if (notices.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        RouteNotices(
            restrictions = notices,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 60.dp),
        )
    }

    Spacer(Modifier.height(if (notices.isEmpty()) 10.dp else 6.dp))
    AvoidOptionsPill(preferences = preferences, onPreferencesChanged = onPreferencesChanged)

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
        maxLines = 2,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    )
}

/** Closure, toll, and restriction notices for the selected route, colored by notice kind. */
@Composable
private fun RouteNotices(
    restrictions: List<RoadRestriction>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        restrictions.forEach { restriction ->
            val color = when {
                restriction.isClosure -> MaterialTheme.colorScheme.error
                restriction.isToll -> TOLL_NOTICE_COLOR
                else -> RESTRICTION_NOTICE_COLOR
            }
            val label = when {
                restriction.isClosure -> R.string.route_notice_closure
                restriction.isToll -> R.string.route_notice_toll
                else -> R.string.route_notice_restriction
            }
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(label, restriction.text),
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "Avoid" pill that opens a small menu with Tolls, Highways, and Ferries switches. */
@Composable
private fun AvoidOptionsPill(
    preferences: RoutePreferences,
    onPreferencesChanged: (RoutePreferences) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = preferences.avoidsAnything,
            onClick = { menuOpen = true },
            label = {
                Text(
                    text = if (preferences.avoidCount > 0) {
                        stringResource(R.string.route_avoid_count, preferences.avoidCount)
                    } else {
                        stringResource(R.string.route_avoid)
                    },
                )
            },
            leadingIcon = if (preferences.avoidsAnything) {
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
            trailingIcon = {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            AvoidMenuItem(
                label = stringResource(R.string.route_avoid_tolls),
                checked = preferences.avoidTolls,
                onToggle = {
                    menuOpen = false
                    onPreferencesChanged(preferences.copy(avoidTolls = !preferences.avoidTolls))
                },
            )
            AvoidMenuItem(
                label = stringResource(R.string.route_avoid_highways),
                checked = preferences.avoidHighways,
                onToggle = {
                    menuOpen = false
                    onPreferencesChanged(preferences.copy(avoidHighways = !preferences.avoidHighways))
                },
            )
            AvoidMenuItem(
                label = stringResource(R.string.route_avoid_ferries),
                checked = preferences.avoidFerries,
                onToggle = {
                    menuOpen = false
                    onPreferencesChanged(preferences.copy(avoidFerries = !preferences.avoidFerries))
                },
            )
        }
    }
}

@Composable
private fun AvoidMenuItem(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(text = label) },
        trailingIcon = if (checked) {
            {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.route_avoid_selected),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            null
        },
        onClick = onToggle,
    )
}
