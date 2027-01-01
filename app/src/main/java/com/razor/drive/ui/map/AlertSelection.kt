package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatMiles

/**
 * A tap on a live report drawn on the map, read from the tapped map feature.
 *
 * @property id Report id from the feature.
 * @property category Report category from the feature, or null when the feature had no category.
 */
data class AlertTap(
    val id: String,
    val category: RoadAlertCategory?,
)

/** Details of the live report selected on the map, ready for the pop-up card. */
data class AlertDetails(
    val id: String,
    val category: RoadAlertCategory,
    /** More specific detail such as a stopped car or mobile police camera, or [RoadAlertSubtype.NONE]. */
    val subtype: RoadAlertSubtype = RoadAlertSubtype.NONE,
    /** Pin location, or the first point of a jam or closure line. */
    val location: GeoPoint,
    val roadName: String? = null,
    /** Optional cross-street, neighborhood, or landmark context from the source. */
    val context: String? = null,
    val description: String? = null,
    /** Name of the driver who reported the alert, or null when the source gives none. */
    val reporter: String? = null,
    val reportedAtMillis: Long? = null,
    /** Thumbs-up votes on the report, or 0 when the source gives none. */
    val thumbsUpCount: Int = 0,
    /** Jam level from 0 (light) to 5 (stopped), or null for pin reports. */
    val jamLevel: Int? = null,
    /** Points along a jam or closure line; empty for point reports. */
    val jamPoints: List<GeoPoint> = emptyList(),
)

/** Content shown on the shared alert pop-up card, built from one [AlertDetails]. */
data class AlertCardState(
    val alertId: String,
    val category: RoadAlertCategory,
    val subtype: RoadAlertSubtype,
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int,
    val badgeColor: Int,
    val distanceText: String?,
    val locationLine: String?,
    val detailText: String?,
    val attributionText: String?,
    val thumbsUpCount: Int,
    val thumbsUpActive: Boolean,
    /** True only for road closures; every other alert type shows just the thumbs-up pill. */
    val showNotThere: Boolean,
)

/** True when the alert card offers the Waze "Not there" button. Only road closures show it. */
fun RoadAlertCategory.showsNotThereButton(): Boolean = this == RoadAlertCategory.CLOSURE

/** True when this alert offers the "Not there" button on its card. */
fun AlertDetails.showsNotThereButton(): Boolean = category.showsNotThereButton()

/**
 * Maps [details] to the shared card state: title, icon, distance, street and context line,
 * optional description, report age with attribution, thumbs-up state, and whether the Not there
 * button is shown.
 */
fun AlertDetails.toCardState(
    userLocation: GeoPoint?,
    nowMillis: Long,
    thumbsUpActive: Boolean = false,
): AlertCardState = AlertCardState(
    alertId = id,
    category = category,
    subtype = subtype,
    titleRes = alertDetailsTitleRes(this),
    iconRes = alertPinIconRes(category, subtype),
    badgeColor = alertBadgeColor(this),
    distanceText = userLocation?.let { location -> formatMiles(distanceMilesFrom(location)) },
    locationLine = contextLine(),
    detailText = descriptionLine(),
    attributionText = formatReportAttribution(reportedAtMillis, reporter, nowMillis),
    thumbsUpCount = thumbsUpCount,
    thumbsUpActive = thumbsUpActive,
    showNotThere = showsNotThereButton(),
)

/**
 * Reads the id and category properties of a tapped map feature. Returns null when the id is
 * missing or the category is unknown.
 */
fun alertTapFromProperties(id: String?, category: String?): AlertTap? {
    val cleanId = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val parsedCategory = if (category == null) {
        null
    } else {
        RoadAlertCategory.entries.firstOrNull { it.name == category } ?: return null
    }
    return AlertTap(id = cleanId, category = parsedCategory)
}

/**
 * Finds the report that [tap] points at in [feed], which holds only the reports drawn on the map.
 * Returns null when the report is no longer there.
 */
fun AlertTap.resolveIn(feed: AlertFeed): AlertDetails? = when (category) {
    RoadAlertCategory.TRAFFIC_JAM -> feed.jams.firstOrNull { it.id == id }?.toDetails()
    null -> feed.alerts.firstOrNull { it.id == id }?.toDetails()
        ?: feed.jams.firstOrNull { it.id == id }?.toDetails()
    else -> feed.alerts.firstOrNull { it.id == id && it.category == category }?.toDetails()
}

/**
 * Distance in miles from [from] to the nearest point of this report: the pin itself, or the
 * closest point along a jam line.
 */
fun AlertDetails.distanceMilesFrom(from: GeoPoint): Double =
    jamPoints.ifEmpty { listOf(location) }.minOf { point -> distanceMiles(from, point) }

/**
 * Formats how long ago a report was made relative to [nowMillis], for example `Just now`,
 * `10 min ago`, `2 h ago`, or `18 days ago`. Times in the future show as `Just now`.
 */
fun formatReportAge(reportedAtMillis: Long, nowMillis: Long): String {
    val minutes = (nowMillis - reportedAtMillis).coerceAtLeast(0L) / MILLIS_PER_MINUTE
    return when {
        minutes < 1L -> "Just now"
        minutes < MINUTES_PER_HOUR -> "$minutes min ago"
        minutes < MINUTES_PER_DAY -> "${minutes / MINUTES_PER_HOUR} h ago"
        else -> {
            val days = minutes / MINUTES_PER_DAY
            if (days == 1L) "1 day ago" else "$days days ago"
        }
    }
}

/**
 * Formats the report timestamp with optional reporter attribution, for example
 * `27 min ago by usa_yvpoibml`, `27 min ago`, or `Reported by usa_yvpoibml`. Returns null when
 * both the time and the reporter are missing.
 */
fun formatReportAttribution(reportedAtMillis: Long?, reporter: String?, nowMillis: Long): String? {
    val ageText = reportedAtMillis?.let { reportedAt -> formatReportAge(reportedAt, nowMillis) }
    val reporterName = reporter?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        ageText != null && reporterName != null -> "$ageText by $reporterName"
        ageText != null -> ageText
        reporterName != null -> "Reported by $reporterName"
        else -> null
    }
}

/**
 * Road name and optional cross-street or landmark context on one line, for example
 * `SR-74 · Carlisle Ave Near West Manchester`. The description is used as context when the
 * source gives no cross-street or neighborhood. Returns null when there is no location text.
 */
fun AlertDetails.contextLine(): String? {
    val road = roadName?.trim()?.takeIf { it.isNotEmpty() }
    val cross = context?.trim()?.takeIf { it.isNotEmpty() && it != road }
    val fallback = description?.trim()?.takeIf { it.isNotEmpty() && it != road && it != cross }
    return listOfNotNull(road, cross ?: fallback)
        .joinToString(" · ")
        .takeIf { it.isNotEmpty() }
}

/**
 * Report description for its own line on the full card, or null when there is none or when
 * [contextLine] already shows it.
 */
fun AlertDetails.descriptionLine(): String? {
    val text = description?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return text.takeUnless { contextLine()?.contains(text) == true }
}

private fun RoadAlert.toDetails(): AlertDetails = AlertDetails(
    id = id,
    category = category,
    subtype = subtype,
    location = location,
    roadName = roadName,
    context = context,
    description = description,
    reporter = reporter,
    reportedAtMillis = reportedAtMillis,
    thumbsUpCount = thumbsUpCount,
    jamPoints = points,
)

private fun TrafficJam.toDetails(): AlertDetails? {
    val firstPoint = points.firstOrNull() ?: return null
    return AlertDetails(
        id = id,
        category = RoadAlertCategory.TRAFFIC_JAM,
        location = firstPoint,
        roadName = street,
        reportedAtMillis = reportedAtMillis,
        jamLevel = level,
        jamPoints = points,
    )
}

/** Badge color for [details], using the jam scale for traffic jams and the pin color otherwise. */
fun alertBadgeColor(details: AlertDetails): Int =
    if (details.category == RoadAlertCategory.TRAFFIC_JAM) {
        jamColorArgb(details.jamLevel ?: DEFAULT_JAM_LEVEL)
    } else {
        alertPinColor(details.category)
    }

private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 24L * MINUTES_PER_HOUR
private const val DEFAULT_JAM_LEVEL = 3
