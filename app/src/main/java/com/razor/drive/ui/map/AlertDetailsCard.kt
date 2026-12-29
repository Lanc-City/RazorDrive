package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatMiles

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
 * Waze-style pop-up card for one live road report selected on the map.
 *
 * Shows the category badge and title, the road or area, the distance from the user in miles, how
 * long ago the report was made, the report note when there is one, and a close button. Taps on the
 * card itself are consumed, so they never reach the map below.
 *
 * @param details Report to show.
 * @param userLocation Current device location for the distance line, or null when no fix exists.
 * @param onDismiss Called when the user closes the card.
 * @param nowMillis Clock used for the relative report age.
 */
@Composable
fun AlertDetailsCard(
    details: AlertDetails,
    userLocation: GeoPoint?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis(),
) {
    val road = details.roadName?.takeIf { it.isNotBlank() }
    val note = details.description?.takeIf { it.isNotBlank() && it != road }
    val distanceText = userLocation?.let { location ->
        stringResource(R.string.alert_distance_away, formatMiles(details.distanceMilesFrom(location)))
    }
    val ageText = details.reportedAtMillis?.let { reportedAt -> formatReportAge(reportedAt, nowMillis) }
    val metaText = listOfNotNull(distanceText, ageText).joinToString(" · ")
    ReportCard(
        badgeColor = alertBadgeColor(details),
        badgeIconRes = alertPinIconRes(details.category),
        title = stringResource(alertCategoryTitleRes(details.category)),
        subtitle = road ?: note,
        metaText = metaText,
        note = if (road != null && note != null) note else null,
        dismissDescription = stringResource(R.string.alert_details_dismiss),
        onDismiss = onDismiss,
        modifier = modifier,
    )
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

/** Shared layout of the map pop-up cards: colored badge, title, subtitle, meta, note, close button. */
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
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(badgeColor)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(badgeIconRes),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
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

private fun alertBadgeColor(details: AlertDetails): Int =
    if (details.category == RoadAlertCategory.TRAFFIC_JAM) {
        jamColorArgb(details.jamLevel ?: DEFAULT_JAM_LEVEL)
    } else {
        alertPinColor(details.category)
    }

private const val DEFAULT_JAM_LEVEL = 3
