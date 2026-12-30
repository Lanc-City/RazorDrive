package com.razor.drive.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.PlaceOpeningHours
import com.razor.drive.model.PlaceResult
import java.net.URLEncoder
import java.util.Locale

/** Height of the place details sheet when only the summary is visible. */
val PLACE_DETAILS_COLLAPSED_HEIGHT = 372.dp

/** Highest height of the expanded place details sheet. */
private val PLACE_DETAILS_MAX_EXPANDED_HEIGHT = 640.dp

private val OPEN_BADGE_COLOR = Color(0xFF1F5F3A)
private val OPEN_BADGE_TEXT = Color(0xFFB7F7D0)
private val CLOSED_BADGE_COLOR = Color(0xFF5A2525)
private val CLOSED_BADGE_TEXT = Color(0xFFFFC7C4)

/**
 * Draggable, collapsible Waze-style place details sheet (step 1 of the destination flow).
 *
 * Shows the place name, an Open now / Closed badge when hours are known, category, rating,
 * distance, full address, action buttons (Save, Call, Share, More), an expandable Monday–Sunday
 * opening hours section, and a full-width "View routes" button pinned at the bottom. A drag on the
 * grabber or a tap on it collapses or expands the sheet. Sections with missing data are hidden.
 */
@Composable
fun PlaceDetailsSheet(
    place: PlaceResult,
    isSaved: Boolean,
    isLoadingDetails: Boolean,
    onSaveClick: () -> Unit,
    onCallClick: () -> Unit,
    onShareClick: () -> Unit,
    onMoreClick: () -> Unit,
    onViewRoutesClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(place.id) { mutableStateOf(false) }
    var hoursExpanded by rememberSaveable(place.id) { mutableStateOf(false) }
    var dragAccum by remember(place.id) { mutableStateOf(0f) }

    BoxWithConstraints(modifier = modifier) {
        val expandedHeight = minOf(maxHeight - 32.dp, PLACE_DETAILS_MAX_EXPANDED_HEIGHT)
            .coerceAtLeast(minOf(PLACE_DETAILS_COLLAPSED_HEIGHT, maxHeight))
        val targetHeight = if (expanded) {
            expandedHeight
        } else {
            minOf(PLACE_DETAILS_COLLAPSED_HEIGHT, expandedHeight)
        }
        val sheetHeight by animateDpAsState(targetHeight, label = "placeDetailsHeight")
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetHeight),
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
                    val dragState = rememberDraggableState { delta -> dragAccum += delta }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .draggable(
                                state = dragState,
                                orientation = Orientation.Vertical,
                                onDragStarted = { dragAccum = 0f },
                                onDragStopped = {
                                    if (dragAccum < -DRAG_TOGGLE_THRESHOLD_PX) expanded = true
                                    else if (dragAccum > DRAG_TOGGLE_THRESHOLD_PX) expanded = false
                                    dragAccum = 0f
                                },
                            )
                            .clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(
                                    if (expanded) R.string.place_collapse else R.string.place_expand,
                                ),
                            ) { expanded = !expanded },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 10.dp, bottom = 8.dp)
                                .size(width = 38.dp, height = 4.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(50),
                                ),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        PlaceHeader(place = place, isLoadingDetails = isLoadingDetails)
                        Spacer(Modifier.height(8.dp))
                        val address = place.fullAddress.ifBlank { place.subtitle }
                        if (address.isNotBlank()) {
                            Text(
                                text = address,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (expanded) 4 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        place.openingHours?.let { hours ->
                            Spacer(Modifier.height(8.dp))
                            OpeningHoursSection(
                                hours = hours,
                                expanded = expanded && hoursExpanded,
                                onHeaderClick = {
                                    if (!expanded) {
                                        expanded = true
                                        hoursExpanded = true
                                    } else {
                                        hoursExpanded = !hoursExpanded
                                    }
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlaceAction(
                            icon = Icons.Filled.Star,
                            label = stringResource(if (isSaved) R.string.place_saved else R.string.place_save),
                            highlighted = isSaved,
                            onClick = onSaveClick,
                            modifier = Modifier.weight(1f),
                        )
                        if (place.phone.isNotBlank()) {
                            PlaceAction(
                                icon = Icons.Filled.Phone,
                                label = stringResource(R.string.place_call),
                                onClick = onCallClick,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        PlaceAction(
                            icon = Icons.Filled.Share,
                            label = stringResource(R.string.place_share),
                            onClick = onShareClick,
                            modifier = Modifier.weight(1f),
                        )
                        PlaceAction(
                            icon = Icons.Filled.MoreVert,
                            label = stringResource(R.string.place_more),
                            onClick = onMoreClick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onViewRoutesClick,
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
                            text = stringResource(R.string.place_view_routes),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun PlaceHeader(place: PlaceResult, isLoadingDetails: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(46.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(place.type.iconRes),
                    contentDescription = stringResource(place.type.labelRes),
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = place.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Top) {
                place.openingHours?.openNow?.let { open ->
                    OpenStatusBadge(open = open)
                    Spacer(Modifier.width(8.dp))
                }
                val category = place.categoryLabel.ifBlank { stringResource(place.type.labelRes) }
                val meta = buildList {
                    if (category.isNotBlank()) add(category)
                    place.rating?.let { rating ->
                        val reviews = place.reviewCount?.let { count -> " ($count)" }.orEmpty()
                        add(String.format(Locale.US, "★ %.1f%s", rating, reviews))
                    }
                    place.distanceMiles?.let { miles -> add(formatMiles(miles)) }
                }.joinToString(" · ")
                // Wrap onto a second line instead of cutting the rating or distance with an ellipsis.
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.weight(1f),
                )
            }
            if (isLoadingDetails) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.place_loading_details),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenStatusBadge(open: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (open) OPEN_BADGE_COLOR else CLOSED_BADGE_COLOR,
        contentColor = if (open) OPEN_BADGE_TEXT else CLOSED_BADGE_TEXT,
    ) {
        Text(
            text = stringResource(if (open) R.string.place_open_now else R.string.place_closed),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun OpeningHoursSection(
    hours: PlaceOpeningHours,
    expanded: Boolean,
    onHeaderClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onHeaderClick)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.place_opening_hours),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            hours.statusText?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(
                    if (expanded) R.string.place_hide_hours else R.string.place_show_hours,
                ),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                hours.days.forEach { day ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                    ) {
                        Text(
                            text = day.day,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = day.hours,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (day.hours.equals("Closed", ignoreCase = true)) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    Column(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** Text shared with another app through the Share action. */
fun placeShareText(place: PlaceResult): String {
    val address = place.fullAddress.ifBlank { place.subtitle }
    return buildString {
        append(place.name)
        if (address.isNotBlank()) append("\n").append(address)
        append("\n").append(placeWebMapUrl(place))
    }
}

/** Web map link for [place], used in shared text and as the More action fallback. */
fun placeWebMapUrl(place: PlaceResult): String =
    "https://www.google.com/maps/search/?api=1&query=${place.coordinate.latitude},${place.coordinate.longitude}"

/** Geo URI that opens [place] in another installed maps app. */
fun placeGeoUri(place: PlaceResult): String {
    val encodedName = URLEncoder.encode(place.name, "UTF-8").replace("+", "%20")
    val lat = place.coordinate.latitude
    val lng = place.coordinate.longitude
    return "geo:$lat,$lng?q=$lat,$lng($encodedName)"
}

private const val DRAG_TOGGLE_THRESHOLD_PX = 40f
