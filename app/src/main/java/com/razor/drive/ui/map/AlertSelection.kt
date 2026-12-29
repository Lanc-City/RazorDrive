package com.razor.drive.ui.map

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.distanceMiles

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
    /** Pin location, or the first point of a jam line. */
    val location: GeoPoint,
    val roadName: String? = null,
    val description: String? = null,
    val reportedAtMillis: Long? = null,
    /** Jam level from 0 (light) to 5 (stopped), or null for pin reports. */
    val jamLevel: Int? = null,
    /** Points along a jam line; empty for pin reports. */
    val jamPoints: List<GeoPoint> = emptyList(),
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
 * `10 min ago`, or `2 h ago`. Times in the future show as `Just now`.
 */
fun formatReportAge(reportedAtMillis: Long, nowMillis: Long): String {
    val minutes = (nowMillis - reportedAtMillis).coerceAtLeast(0L) / MILLIS_PER_MINUTE
    return when {
        minutes < 1L -> "Just now"
        minutes < MINUTES_PER_HOUR -> "$minutes min ago"
        else -> "${minutes / MINUTES_PER_HOUR} h ago"
    }
}

private fun RoadAlert.toDetails(): AlertDetails = AlertDetails(
    id = id,
    category = category,
    location = location,
    roadName = roadName,
    description = description,
    reportedAtMillis = reportedAtMillis,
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

private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
