package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatMiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Time a tapped alert details card stays open before it dismisses itself. */
const val ALERT_CARD_AUTO_DISMISS_MILLIS: Long = 10_000L

/** Time a passive compact alert card stays open before it dismisses itself. */
const val PASSIVE_ALERT_CARD_AUTO_DISMISS_MILLIS: Long = 8_000L

/** Title shown in the alert details card for [category]. */
@StringRes
fun alertCategoryTitleRes(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.POLICE -> R.string.alert_title_police
    RoadAlertCategory.SPEED_CAMERA -> R.string.alert_title_speed_camera
    RoadAlertCategory.CRASH -> R.string.alert_title_crash
    RoadAlertCategory.HAZARD -> R.string.alert_title_hazard
    RoadAlertCategory.ROADWORKS -> R.string.alert_title_roadworks
    RoadAlertCategory.CLOSURE -> R.string.alert_title_closure
    RoadAlertCategory.TRAFFIC_JAM -> R.string.alert_title_traffic_jam
}

/**
 * Full Waze-style details card for a live road report tapped on the map.
 *
 * The card sits near the top of the screen so the map spotlight and bottom controls stay clear.
 * On the left it shows the alert type, distance, road name with optional cross-street or landmark
 * context, and the report age with optional reporter attribution. On the right a circular category
 * badge sits above an interactive thumbs-up pill that shows the confirmation count, and a close
 * button at the top-right corner dismisses the card early. A thin progress bar along the bottom
 * edge counts down until the card dismisses itself. The card uses the active light, dark, or
 * Dynamic Color scheme, keeps a 1 dp outline, and consumes taps so they never reach the map below.
 *
 * @param details Report to show.
 * @param userLocation Current device location for the distance, or null when no fix exists.
 * @param onDismiss Called when the user closes the card or its timer runs out.
 * @param modifier Modifier for the card.
 * @param thumbsUpActive True when the driver already confirmed this alert.
 * @param onThumbsUpClick Called when the driver taps the thumbs-up pill.
 * @param nowMillis Clock used for the relative report age.
 * @param autoDismissMillis Time until the card dismisses itself and the progress bar runs out.
 */
@Composable
fun AlertDetailsCard(
    details: AlertDetails,
    userLocation: GeoPoint?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    thumbsUpActive: Boolean = false,
    onThumbsUpClick: () -> Unit = {},
    nowMillis: Long = System.currentTimeMillis(),
    autoDismissMillis: Long = ALERT_CARD_AUTO_DISMISS_MILLIS,
) {
    val distanceText = userLocation?.let { location -> formatMiles(details.distanceMilesFrom(location)) }
    val locationLine = details.contextLine()
    val attributionText = formatReportAttribution(details.reportedAtMillis, details.reporter, nowMillis)
    val badgeColor = alertBadgeColor(details)
    val progress = remember { mutableFloatStateOf(1f) }
    CardAutoDismiss(details.id, autoDismissMillis, progress, onDismiss)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { } },
        shape = CardShape,
        color = reportCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 4.dp)
                    .size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.alert_details_dismiss),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, top = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(alertCategoryTitleRes(details.category)),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (distanceText != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.alert_distance_away, distanceText),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (locationLine != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = locationLine,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (attributionText != null) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = attributionText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(
                    modifier = Modifier.padding(top = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ReportBadge(
                        color = badgeColor,
                        iconRes = alertPinIconRes(details.category),
                        size = 76.dp,
                        iconSize = 38.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    ThumbsUpPill(
                        count = details.thumbsUpCount,
                        active = thumbsUpActive,
                        onClick = onThumbsUpClick,
                    )
                }
            }
            AlertProgressBar(
                progress = { progress.floatValue },
                color = Color(badgeColor),
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

/**
 * Compact alert card that pops while driving without a tap.
 *
 * Shows the circular category badge, alert type, distance, road name with optional context on
 * one ellipsized line, timestamp with optional reporter attribution, and the interactive
 * thumbs-up pill. It stays slim so it fits above the search bar or below the turn banner without
 * hiding the map or the main controls.
 *
 * @param details Report to show.
 * @param userLocation Current device location for the distance, or null when no fix exists.
 * @param onDismiss Called when the card's timer runs out.
 * @param modifier Modifier for the card.
 * @param thumbsUpActive True when the driver already confirmed this alert.
 * @param onThumbsUpClick Called when the driver taps the thumbs-up pill.
 * @param nowMillis Clock used for the relative report age.
 * @param autoDismissMillis Time until the card dismisses itself and the progress bar runs out.
 */
@Composable
fun CompactAlertDetailsCard(
    details: AlertDetails,
    userLocation: GeoPoint?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    thumbsUpActive: Boolean = false,
    onThumbsUpClick: () -> Unit = {},
    nowMillis: Long = System.currentTimeMillis(),
    autoDismissMillis: Long = PASSIVE_ALERT_CARD_AUTO_DISMISS_MILLIS,
) {
    val distanceText = userLocation?.let { location -> formatMiles(details.distanceMilesFrom(location)) }
    val locationLine = details.contextLine()
    val attributionText = formatReportAttribution(details.reportedAtMillis, details.reporter, nowMillis)
    val badgeColor = alertBadgeColor(details)
    val progress = remember { mutableFloatStateOf(1f) }
    CardAutoDismiss(details.id, autoDismissMillis, progress, onDismiss)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { } },
        shape = CompactCardShape,
        color = reportCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 10.dp, end = 10.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReportBadge(
                    color = badgeColor,
                    iconRes = alertPinIconRes(details.category),
                    size = 38.dp,
                    iconSize = 20.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(alertCategoryTitleRes(details.category)),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (distanceText != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.alert_distance_away, distanceText),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (locationLine != null) {
                        Text(
                            text = locationLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (attributionText != null) {
                        Text(
                            text = attributionText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                ThumbsUpPill(
                    count = details.thumbsUpCount,
                    active = thumbsUpActive,
                    onClick = onThumbsUpClick,
                    compact = true,
                )
            }
            AlertProgressBar(
                progress = { progress.floatValue },
                color = Color(badgeColor),
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

/**
 * Pop-up card for one DeFlock license plate reader selected on the map.
 *
 * Shows the camera badge and title, the operator when OpenStreetMap lists one, the distance from
 * the user in miles, what the camera is, and a close button. Taps on the card itself are consumed,
 * so they never reach the map below.
 *
 * @param camera Camera to show.
 * @param userLocation Current device location for the distance line, or null when no fix exists.
 * @param onDismiss Called when the user closes the card.
 */
@Composable
fun CameraDetailsCard(
    camera: DeFlockCamera,
    userLocation: GeoPoint?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val distanceText = userLocation?.let { location ->
        stringResource(R.string.alert_distance_away, formatMiles(distanceMiles(location, camera.location)))
    }.orEmpty()
    ReportCard(
        badgeColor = deFlockPinColor,
        badgeIconRes = deFlockPinIconRes(),
        title = stringResource(R.string.camera_deflock_title),
        subtitle = camera.operatorName?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.camera_deflock_subtitle),
        metaText = distanceText,
        note = stringResource(R.string.camera_deflock_note),
        dismissDescription = stringResource(R.string.camera_details_dismiss),
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

/** Shared layout of the camera card: colored badge, title, subtitle, meta, note, close button. */
@Composable
private fun ReportCard(
    badgeColor: Int,
    @DrawableRes badgeIconRes: Int,
    title: String,
    subtitle: String?,
    metaText: String,
    note: String?,
    dismissDescription: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { } },
        shape = CardShape,
        color = reportCardColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 4.dp, bottom = 14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ReportBadge(color = badgeColor, iconRes = badgeIconRes)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (metaText.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (note != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(text = stringResource(R.string.alert_details_confirm))
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = dismissDescription,
                )
            }
        }
    }
}

/** Circular alert-type badge that stays color-coded in every theme. */
@Composable
private fun ReportBadge(
    color: Int,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 24.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(color)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Interactive thumbs-up count pill that follows the active Dynamic Color or fallback scheme. */
@Composable
private fun ThumbsUpPill(
    count: Int,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val shownCount = count.coerceAtLeast(0)
    val description = stringResource(
        if (active) R.string.alert_details_thumbs_up_active else R.string.alert_details_thumbs_up,
        shownCount,
    )
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (active) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSecondaryContainer
        },
    ) {
        Row(
            modifier = Modifier
                .clearAndSetSemantics {
                    contentDescription = description
                    selected = active
                }
                .padding(
                    horizontal = if (compact) 10.dp else 14.dp,
                    vertical = if (compact) 7.dp else 9.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_thumb_up),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 16.dp else 20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = shownCount.toString(),
                style = if (compact) {
                    MaterialTheme.typography.labelMedium
                } else {
                    MaterialTheme.typography.labelLarge
                },
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/** Counts down one card's dismissal timer and drives its progress bar. */
@Composable
private fun CardAutoDismiss(
    id: String,
    autoDismissMillis: Long,
    progress: MutableFloatState,
    onDismiss: () -> Unit,
) {
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    // A plain delay drives dismissal, so the card stays open even when system animations are off.
    LaunchedEffect(id, autoDismissMillis) {
        val duration = autoDismissMillis.coerceAtLeast(1L)
        progress.floatValue = 1f
        val ticker = launch {
            var startNanos = 0L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    if (startNanos == 0L) startNanos = frameNanos
                    val elapsedMillis = (frameNanos - startNanos) / NANOS_PER_MILLI
                    progress.floatValue = (1.0 - elapsedMillis / duration).coerceIn(0.0, 1.0).toFloat()
                }
            }
        }
        delay(duration)
        ticker.cancel()
        progress.floatValue = 0f
        currentOnDismiss()
    }
}

/** Thin progress bar flush with the bottom edge, clipped by the card shape. */
@Composable
private fun AlertProgressBar(
    progress: () -> Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp),
    ) {
        val fraction = progress().coerceIn(0f, 1f)
        drawRect(color = trackColor)
        if (fraction > 0f) {
            drawRect(color = color, size = Size(size.width * fraction, size.height))
        }
    }
}

/**
 * Opaque card surface: the lightest container in light themes and a raised dark container in
 * dark themes, so the card keeps contrast over both day and night map styles.
 */
@Composable
private fun reportCardColor(): Color {
    val scheme = MaterialTheme.colorScheme
    return if (scheme.surface.luminance() < 0.5f) {
        scheme.surfaceContainerHigh
    } else {
        scheme.surfaceContainerLowest
    }
}

private fun alertBadgeColor(details: AlertDetails): Int =
    if (details.category == RoadAlertCategory.TRAFFIC_JAM) {
        jamColorArgb(details.jamLevel ?: DEFAULT_JAM_LEVEL)
    } else {
        alertPinColor(details.category)
    }

private val CardShape = RoundedCornerShape(24.dp)
private val CompactCardShape = RoundedCornerShape(20.dp)
private const val DEFAULT_JAM_LEVEL = 3
private const val NANOS_PER_MILLI = 1_000_000.0
