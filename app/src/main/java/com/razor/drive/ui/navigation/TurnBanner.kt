package com.razor.drive.ui.navigation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.ui.search.formatMiles

/** Visual state of the active-navigation instruction banner. */
enum class NavigationBannerState {
    /** A normal upcoming maneuver. */
    STANDARD,

    /** The final arrival or destination step. */
    ARRIVAL,

    /** The driver is off route and a new route is being requested. */
    REROUTING,
}

/** Distance in meters between the current maneuver and the next one at which the preview shows. */
const val FOLLOW_UP_AHEAD_METERS = 500.0

private const val FEET_PER_METER = 3.2808399
private const val BANNER_NOW_METERS = 20.0
private const val FEET_UNDER_ONE_MILE_LIMIT = 1000.0

private val ARRIVAL_TINT = Color(0xFF2E7D32)
private val ARRIVAL_ACCENT_LIGHT = Color(0xFF17663A)
private val ARRIVAL_ACCENT_DARK = Color(0xFF8BE0A8)
private val REROUTING_TINT = Color(0xFFD97706)
private val REROUTING_ACCENT_LIGHT = Color(0xFF8A4B00)
private val REROUTING_ACCENT_DARK = Color(0xFFFFC266)

/**
 * Picks the banner styling state from the maneuver icon and the rerouting flag. Rerouting wins
 * over everything, then arrival, then a standard turn.
 */
fun navigationBannerState(icon: ManeuverIcon, isRerouting: Boolean): NavigationBannerState = when {
    isRerouting -> NavigationBannerState.REROUTING
    icon == ManeuverIcon.ARRIVE -> NavigationBannerState.ARRIVAL
    else -> NavigationBannerState.STANDARD
}

/**
 * Formats the distance to the next maneuver for the banner, with the distance first and no "In"
 * prefix: `Now`, `300 ft`, or `0.3 mi`. Feet are used below 1000 ft, miles above.
 */
fun formatBannerDistance(meters: Double): String {
    if (meters <= BANNER_NOW_METERS) return "Now"
    val feet = meters * FEET_PER_METER
    if (feet < FEET_UNDER_ONE_MILE_LIMIT) {
        val roundedFeet = ((feet + 5.0) / 10.0).toInt() * 10
        return "$roundedFeet ft"
    }
    return formatMiles(meters / DrivingRoute.METERS_PER_MILE)
}

/**
 * Returns the compact preview text for [next] when it follows [current] almost at once, or null
 * when there is no immediate follow-up step. An arrival is previewed as `Destination on right`,
 * for example. The road section after [current] must be at most [FOLLOW_UP_AHEAD_METERS] long.
 */
fun followUpPreview(current: RouteStep?, next: RouteStep?): String? {
    if (current == null || next == null) return null
    if (current.icon == ManeuverIcon.ARRIVE) return null
    if (current.distanceMeters !in 0.0..FOLLOW_UP_AHEAD_METERS) return null
    return bannerInstruction(next.instruction).ifBlank { null }
}

/**
 * Top turn-by-turn banner shown during active navigation.
 *
 * The maneuver arrow is drawn bare, with no circular badge or tile behind it. The distance to the
 * maneuver comes first, above the compact instruction with abbreviated directionals and street
 * suffixes. The banner restyles for a standard turn, the final arrival, or a reroute. A compact
 * preview row shows an immediate follow-up step or arrival.
 *
 * @param instruction Text of the next maneuver, for example "Turn right onto Market Street".
 * @param icon Maneuver icon to draw.
 * @param distanceMeters Distance to the maneuver.
 * @param isRerouting True while the driver is off the route and a new route is being requested.
 *   The banner then says so instead of showing the old maneuver and a frozen distance. The caller
 *   suppresses the previous route's step during this time, and the icon stays neutral here even
 *   if an old maneuver icon was passed in.
 * @param nextStepPreview Compact text of an immediately following step or arrival, or null.
 */
@Composable
fun NavigationInstructionBanner(
    instruction: String,
    icon: ManeuverIcon,
    distanceMeters: Double,
    modifier: Modifier = Modifier,
    isRerouting: Boolean = false,
    nextStepPreview: String? = null,
) {
    val bannerState = navigationBannerState(icon, isRerouting)
    val scheme = MaterialTheme.colorScheme
    val baseContainer = scheme.surfaceContainerHigh
    val containerColor = when (bannerState) {
        NavigationBannerState.STANDARD -> baseContainer
        NavigationBannerState.ARRIVAL -> lerp(baseContainer, ARRIVAL_TINT, 0.18f)
        NavigationBannerState.REROUTING -> lerp(baseContainer, REROUTING_TINT, 0.24f)
    }
    val darkContainer = containerColor.luminance() < 0.45f
    val accentColor = when (bannerState) {
        NavigationBannerState.STANDARD -> scheme.primary
        NavigationBannerState.ARRIVAL -> if (darkContainer) ARRIVAL_ACCENT_DARK else ARRIVAL_ACCENT_LIGHT
        NavigationBannerState.REROUTING -> if (darkContainer) REROUTING_ACCENT_DARK else REROUTING_ACCENT_LIGHT
    }
    val previewContainer = lerp(containerColor, scheme.onSurface, 0.08f)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        contentColor = scheme.onSurface,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Bare maneuver arrow: no circular background or tile around the glyph.
            ManeuverIconView(
                icon = if (isRerouting) ManeuverIcon.STRAIGHT else icon,
                tint = accentColor,
                modifier = Modifier.size(56.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (bannerState == NavigationBannerState.REROUTING) {
                    Text(
                        text = stringResource(R.string.navigation_rerouting),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        maxLines = 1,
                    )
                    Text(
                        text = stringResource(R.string.navigation_rerouting_detail),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                } else {
                    Text(
                        text = formatBannerDistance(distanceMeters),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = accentColor,
                        maxLines = 1,
                    )
                    Text(
                        text = bannerInstruction(instruction),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (nextStepPreview != null) {
                        Spacer(Modifier.height(7.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = previewContainer,
                            contentColor = scheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.navigation_then),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = accentColor,
                                    maxLines = 1,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = nextStepPreview,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Draws [icon] in [tint]. Arrow maneuvers are drawn as clear stems and arrowheads: straight,
 * right/left turns, slight and sharp turns, and a U-turn. Roundabout and arrival keep their
 * vector drawables.
 */
@Composable
fun ManeuverIconView(
    icon: ManeuverIcon,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    when (icon) {
        ManeuverIcon.ROUNDABOUT -> Icon(
            painter = painterResource(R.drawable.ic_maneuver_roundabout),
            contentDescription = null,
            tint = tint,
            modifier = modifier,
        )
        ManeuverIcon.ARRIVE -> Icon(
            painter = painterResource(R.drawable.ic_maneuver_arrive),
            contentDescription = null,
            tint = tint,
            modifier = modifier,
        )
        else -> Canvas(modifier = modifier) {
            drawManeuverArrow(icon, tint)
        }
    }
}

/** Draws one arrow maneuver in a 24-unit grid, scaled to the canvas and stroked with round caps. */
private fun DrawScope.drawManeuverArrow(icon: ManeuverIcon, color: Color) {
    val unit = size.minDimension / 24f
    val stem = Path()
    val head = Path()
    when (icon) {
        ManeuverIcon.STRAIGHT -> {
            stem.moveUnit(unit, 12f, 21f)
            stem.lineUnit(unit, 12f, 5.2f)
            head.moveUnit(unit, 6.6f, 10.6f)
            head.lineUnit(unit, 12f, 5.2f)
            head.lineUnit(unit, 17.4f, 10.6f)
        }
        ManeuverIcon.RIGHT -> {
            stem.moveUnit(unit, 8.2f, 21f)
            stem.lineUnit(unit, 8.2f, 12.5f)
            stem.curveUnit(unit, 8.2f, 8.9f, 10.4f, 6.2f, 14f, 6.2f)
            stem.lineUnit(unit, 17.8f, 6.2f)
            head.moveUnit(unit, 14.2f, 2.4f)
            head.lineUnit(unit, 18.2f, 6.2f)
            head.lineUnit(unit, 14.2f, 10f)
        }
        ManeuverIcon.LEFT -> {
            stem.moveUnit(unit, 15.8f, 21f)
            stem.lineUnit(unit, 15.8f, 12.5f)
            stem.curveUnit(unit, 15.8f, 8.9f, 13.6f, 6.2f, 10f, 6.2f)
            stem.lineUnit(unit, 6.2f, 6.2f)
            head.moveUnit(unit, 9.8f, 2.4f)
            head.lineUnit(unit, 5.8f, 6.2f)
            head.lineUnit(unit, 9.8f, 10f)
        }
        ManeuverIcon.SLIGHT_RIGHT -> {
            stem.moveUnit(unit, 8.4f, 21f)
            stem.lineUnit(unit, 8.4f, 13.4f)
            stem.curveUnit(unit, 8.4f, 11.2f, 9.6f, 8.8f, 12.4f, 7f)
            stem.lineUnit(unit, 18.6f, 3.4f)
            head.moveUnit(unit, 12.7f, 3.2f)
            head.lineUnit(unit, 18.6f, 3.4f)
            head.lineUnit(unit, 15.8f, 8.6f)
        }
        ManeuverIcon.SLIGHT_LEFT -> {
            stem.moveUnit(unit, 15.6f, 21f)
            stem.lineUnit(unit, 15.6f, 13.4f)
            stem.curveUnit(unit, 15.6f, 11.2f, 14.4f, 8.8f, 11.6f, 7f)
            stem.lineUnit(unit, 5.4f, 3.4f)
            head.moveUnit(unit, 11.3f, 3.2f)
            head.lineUnit(unit, 5.4f, 3.4f)
            head.lineUnit(unit, 8.2f, 8.6f)
        }
        ManeuverIcon.SHARP_RIGHT -> {
            stem.moveUnit(unit, 8.2f, 21f)
            stem.lineUnit(unit, 8.2f, 11f)
            stem.curveUnit(unit, 8.2f, 8.8f, 9.4f, 7.4f, 11.4f, 7.4f)
            stem.lineUnit(unit, 12.6f, 7.4f)
            stem.lineUnit(unit, 18.8f, 10.4f)
            head.moveUnit(unit, 13f, 11f)
            head.lineUnit(unit, 18.8f, 10.4f)
            head.lineUnit(unit, 15.6f, 5.4f)
        }
        ManeuverIcon.SHARP_LEFT -> {
            stem.moveUnit(unit, 15.8f, 21f)
            stem.lineUnit(unit, 15.8f, 11f)
            stem.curveUnit(unit, 15.8f, 8.8f, 14.6f, 7.4f, 12.6f, 7.4f)
            stem.lineUnit(unit, 11.4f, 7.4f)
            stem.lineUnit(unit, 5.2f, 10.4f)
            head.moveUnit(unit, 11f, 11f)
            head.lineUnit(unit, 5.2f, 10.4f)
            head.lineUnit(unit, 8.4f, 5.4f)
        }
        ManeuverIcon.U_TURN -> {
            stem.moveUnit(unit, 7.2f, 21f)
            stem.lineUnit(unit, 7.2f, 8.6f)
            stem.curveUnit(unit, 7.2f, 5f, 9.6f, 2.6f, 12.6f, 2.6f)
            stem.curveUnit(unit, 15.4f, 2.6f, 17.2f, 5f, 17.2f, 8f)
            stem.lineUnit(unit, 17.2f, 15.2f)
            head.moveUnit(unit, 13.6f, 11.6f)
            head.lineUnit(unit, 17.2f, 15.2f)
            head.lineUnit(unit, 20.8f, 11.6f)
        }
        ManeuverIcon.ROUNDABOUT, ManeuverIcon.ARRIVE -> return
    }
    val style = Stroke(
        width = 2.8f * unit,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )
    drawPath(stem, color = color, style = style)
    drawPath(head, color = color, style = style)
}

private fun Path.moveUnit(unit: Float, x: Float, y: Float) {
    moveTo(x * unit, y * unit)
}

private fun Path.lineUnit(unit: Float, x: Float, y: Float) {
    lineTo(x * unit, y * unit)
}

private fun Path.curveUnit(
    unit: Float,
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    x: Float,
    y: Float,
) {
    cubicTo(x1 * unit, y1 * unit, x2 * unit, y2 * unit, x * unit, y * unit)
}
