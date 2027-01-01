package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatMiles
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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

/** Title shown in an alert card for [details], using the specific subtype label when known. */
@StringRes
fun alertDetailsTitleRes(details: AlertDetails): Int = when (details.subtype) {
    RoadAlertSubtype.CAR_STOPPED -> R.string.alert_title_car_stopped
    RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA -> R.string.alert_title_mobile_police_camera
    RoadAlertSubtype.NONE -> alertCategoryTitleRes(details.category)
}

/**
 * Shared Waze-style details card for every live road report tapped on the map: road closure,
 * police, hazard or stopped car, traffic jam, roadworks, crash, and speed camera.
 *
 * Title, badge icon and color, distance, road name with optional cross-street or landmark
 * context, report description, and the report age with optional reporter attribution all come
 * from one [AlertCardState] built from the report model. The street and location line stays on one
 * line with ellipsis overflow, and a slim footer row under a full-width divider aligns the report
 * age and reporter with the action pills. The Not there pill shows only on road closure cards;
 * every other type keeps just the thumbs-up pill. The card has no close button and no auto-dismiss
 * timer: it stays open until the user taps outside it, picks another report, or marks it Not there.
 * Taps on the card surface are consumed so they never reach the map below.
 *
 * @param details Report to show.
 * @param userLocation Current device location for the distance, or null when no fix exists.
 * @param modifier Modifier for the card.
 * @param thumbsUpActive True when the driver already confirmed this alert.
 * @param onThumbsUpClick Called when the driver taps the thumbs-up pill.
 * @param onNotThereClick Called when the driver taps the Not there pill.
 * @param nowMillis Clock used for the relative report age.
 */
@Composable
fun AlertDetailsCard(
    details: AlertDetails,
    userLocation: GeoPoint?,
    modifier: Modifier = Modifier,
    thumbsUpActive: Boolean = false,
    onThumbsUpClick: () -> Unit = {},
    onNotThereClick: () -> Unit = {},
    nowMillis: Long = System.currentTimeMillis(),
) {
    val state = details.toCardState(userLocation, nowMillis, thumbsUpActive)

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
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 14.dp, end = 16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(state.titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 20.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.distanceText != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.alert_distance_away, state.distanceText),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 28.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.locationLine != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = state.locationLine,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.detailText != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = state.detailText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                ReportBadge(
                    color = state.badgeColor,
                    iconRes = state.iconRes,
                    size = 64.dp,
                    iconSize = 32.dp,
                )
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 6.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.attributionText != null) {
                    Text(
                        text = state.attributionText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (state.showNotThere) {
                    Spacer(Modifier.width(8.dp))
                    NotTherePill(onClick = onNotThereClick)
                }
                Spacer(Modifier.width(8.dp))
                ThumbsUpPill(
                    count = state.thumbsUpCount,
                    active = state.thumbsUpActive,
                    onClick = onThumbsUpClick,
                )
            }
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
    val state = details.toCardState(userLocation, nowMillis, thumbsUpActive)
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
                    color = state.badgeColor,
                    iconRes = state.iconRes,
                    size = 38.dp,
                    iconSize = 20.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(state.titleRes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (state.distanceText != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.alert_distance_away, state.distanceText),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (state.locationLine != null) {
                        Text(
                            text = state.locationLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (state.attributionText != null) {
                        Text(
                            text = state.attributionText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                ThumbsUpPill(
                    count = state.thumbsUpCount,
                    active = state.thumbsUpActive,
                    onClick = onThumbsUpClick,
                    compact = true,
                )
            }
            AlertProgressBar(
                progress = { progress.floatValue },
                color = Color(state.badgeColor),
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

/**
 * Pop-up card for one DeFlock license plate reader selected on the map.
 *
 * Shows the camera badge and title, the operator when OpenStreetMap lists one, and the distance
 * from the user in miles. The card has no close button and no auto-dismiss timer: it stays open
 * until the user taps the map outside it or picks another alert or camera. Taps on the card itself
 * are consumed, so they never reach the map below.
 *
 * @param camera Camera to show.
 * @param userLocation Current device location for the distance line, or null when no fix exists.
 * @param modifier Modifier for the card.
 */
@Composable
fun CameraDetailsCard(
    camera: DeFlockCamera,
    userLocation: GeoPoint?,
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
        modifier = modifier,
    )
}

/** Shared layout of the camera card: colored badge, title, operator, and distance. */
@Composable
private fun ReportCard(
    badgeColor: Int,
    @DrawableRes badgeIconRes: Int,
    title: String,
    subtitle: String?,
    metaText: String,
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ReportBadge(color = badgeColor, iconRes = badgeIconRes)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (metaText.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

/** "Not there" pill that reports the alert as gone, styled with the active color scheme. */
@Composable
private fun NotTherePill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.alert_details_not_there)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = description,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .clearAndSetSemantics { contentDescription = description }
                .padding(horizontal = 12.dp, vertical = 7.dp),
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
                    horizontal = if (compact) 10.dp else 12.dp,
                    vertical = 7.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_thumb_up),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp),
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

private val CardShape = RoundedCornerShape(24.dp)
private val CompactCardShape = RoundedCornerShape(20.dp)
private const val NANOS_PER_MILLI = 1_000_000.0
