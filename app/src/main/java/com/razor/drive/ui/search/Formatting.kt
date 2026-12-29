package com.razor.drive.ui.search

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.ManeuverIcon
import java.util.Locale
import kotlin.math.ceil

private const val FEET_PER_METER = 3.2808399
private const val MANEUVER_NOW_METERS = 20.0
private const val FEET_UNDER_ONE_MILE_LIMIT = 1000.0

/** Formats a distance in miles for result rows and route cards, for example `2.4 mi` or `<0.1 mi`. */
fun formatMiles(miles: Double): String = if (miles < 0.05) {
    "<0.1 mi"
} else {
    "${String.format(Locale.US, "%.1f", miles)} mi"
}

/** Formats a distance given in meters as miles, for example `4.3 mi`. */
fun formatMetersAsMiles(meters: Double): String = formatMiles(meters / DrivingRoute.METERS_PER_MILE)

/** Formats a travel duration, for example `12 min`, `1 h 5 min`, or `2 h`. */
fun formatDuration(seconds: Double): String {
    val totalMinutes = ceil(seconds / 60.0).toInt().coerceAtLeast(1)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours == 0 -> "$totalMinutes min"
        minutes == 0 -> "$hours h"
        else -> "$hours h $minutes min"
    }
}

/**
 * Formats the distance to the next maneuver for the instruction banner, for example `Now`,
 * `In 300 ft`, or `In 0.4 mi`. Feet are used below 1000 ft, miles above.
 */
fun formatManeuverDistance(meters: Double): String {
    if (meters <= MANEUVER_NOW_METERS) return "Now"
    val feet = meters * FEET_PER_METER
    if (feet < FEET_UNDER_ONE_MILE_LIMIT) {
        val roundedFeet = ((feet + 5.0) / 10.0).toInt() * 10
        return "In $roundedFeet ft"
    }
    return "In ${formatMiles(meters / DrivingRoute.METERS_PER_MILE)}"
}

/** Highest number of named roads listed in the "Via …" line of the route preview sheet. */
private const val VIA_ROAD_LIMIT = 4

/**
 * Summarizes the main named roads of [route] in travel order, for example
 * `US-30 · Arsenal Rd · US-30 E`. The longest road sections are kept, up to [maxRoads], and
 * repeated neighbors are listed once. Returns null when no step names a road.
 */
fun routeViaSummary(route: DrivingRoute, maxRoads: Int = VIA_ROAD_LIMIT): String? {
    if (maxRoads <= 0) return null
    val named = route.steps.withIndex().filter { (_, step) ->
        step.roadName.isNotBlank() && step.icon != ManeuverIcon.ARRIVE
    }
    if (named.isEmpty()) return null
    val main = named
        .sortedByDescending { (_, step) -> step.distanceMeters }
        .take(maxRoads)
        .sortedBy { (index, _) -> index }
        .map { (_, step) -> step.roadName.trim() }
        .fold(mutableListOf<String>()) { roads, name ->
            if (roads.lastOrNull() != name) roads.add(name)
            roads
        }
    return main.joinToString(" · ").ifEmpty { null }
}
