package com.razor.drive.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.ui.search.formatManeuverDistance

/**
 * Top turn-by-turn banner shown during active navigation.
 *
 * @param instruction Text of the next maneuver, for example "Turn right onto Market Street".
 * @param icon Maneuver icon to draw.
 * @param distanceMeters Distance to the maneuver.
 * @param isRerouting True while the driver is off the route and a new route is being requested.
 *   The banner then says so instead of showing the old maneuver and a frozen distance. The caller
 *   suppresses the previous route's step during this time, and the icon stays neutral here even
 *   if an old maneuver icon was passed in.
 */
@Composable
fun NavigationInstructionBanner(
    instruction: String,
    icon: ManeuverIcon,
    distanceMeters: Double,
    modifier: Modifier = Modifier,
    isRerouting: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    ManeuverIconView(
                        icon = if (isRerouting) ManeuverIcon.STRAIGHT else icon,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (isRerouting) stringResource(R.string.navigation_rerouting) else instruction,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isRerouting) {
                        stringResource(R.string.navigation_rerouting_detail)
                    } else {
                        formatManeuverDistance(distanceMeters)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** Draws [icon] in the current content color. Direction arrows are turned to the side of the turn. */
@Composable
fun ManeuverIconView(icon: ManeuverIcon, modifier: Modifier = Modifier) {
    when (icon) {
        ManeuverIcon.ROUNDABOUT -> Icon(
            painter = painterResource(R.drawable.ic_maneuver_roundabout),
            contentDescription = null,
            modifier = modifier,
        )
        ManeuverIcon.ARRIVE -> Icon(
            painter = painterResource(R.drawable.ic_maneuver_arrive),
            contentDescription = null,
            modifier = modifier,
        )
        else -> Icon(
            painter = painterResource(R.drawable.ic_maneuver_arrow),
            contentDescription = null,
            modifier = modifier.rotate(icon.rotationDegrees()),
        )
    }
}

/** Heading of the arrow icon in degrees clockwise from straight ahead. */
private fun ManeuverIcon.rotationDegrees(): Float = when (this) {
    ManeuverIcon.SLIGHT_LEFT -> -45f
    ManeuverIcon.LEFT -> -90f
    ManeuverIcon.SHARP_LEFT -> -135f
    ManeuverIcon.U_TURN -> 180f
    ManeuverIcon.SLIGHT_RIGHT -> 45f
    ManeuverIcon.RIGHT -> 90f
    ManeuverIcon.SHARP_RIGHT -> 135f
    else -> 0f
}

/**
 * Compact bottom bar shown during active navigation.
 *
 * @param etaText Arrival clock time, for example "3:42 PM".
 * @param remainingTimeText Time left, for example "12 min".
 * @param remainingDistanceText Distance left, for example "4.3 mi remaining".
 * @param onEnd Called when the user ends navigation.
 */
@Composable
fun NavigationTripBar(
    etaText: String,
    remainingTimeText: String,
    remainingDistanceText: String,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = etaText,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = remainingTimeText,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Text(
                    text = remainingDistanceText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            FilledTonalButton(
                onClick = onEnd,
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(text = stringResource(R.string.navigation_end))
            }
        }
    }
}
