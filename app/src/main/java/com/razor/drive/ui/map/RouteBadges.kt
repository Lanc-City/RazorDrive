package com.razor.drive.ui.map

import com.razor.drive.model.DefaultLocation
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatDuration
import com.razor.drive.ui.search.formatMiles

/**
 * One duration and distance bubble drawn on a route in the preview.
 *
 * @property routeId Id of the route the bubble belongs to.
 * @property coordinate Point on the route where the bubble sits.
 * @property durationText Travel time, for example `30 min`.
 * @property distanceText Route length, for example `26 mi`.
 * @property best True for the fastest route of the preview.
 * @property selected True for the route that is highlighted on the map.
 */
data class RouteBadge(
    val routeId: String,
    val coordinate: GeoPoint,
    val durationText: String,
    val distanceText: String,
    val best: Boolean,
    val selected: Boolean,
)

/**
 * Builds one callout per route of [preview], fastest first. The selected route's callout sits at the
 * middle of its line; the callouts of the other routes sit off-center, so callouts of routes that
 * share a road do not cover each other. Tapping a callout selects its route.
 */
fun routeBadges(preview: RoutePreview): List<RouteBadge> {
    val selectedId = preview.routes.firstOrNull { it.id == preview.selectedRouteId }?.id
        ?: preview.routes.first().id
    var alternativeIndex = 0
    return preview.routes.mapIndexed { index, route ->
        val selected = route.id == selectedId
        val fraction = if (selected) {
            SELECTED_BADGE_FRACTION
        } else {
            ALTERNATIVE_BADGE_FRACTIONS[alternativeIndex++ % ALTERNATIVE_BADGE_FRACTIONS.size]
        }
        RouteBadge(
            routeId = route.id,
            coordinate = pointAlongRoute(route.geometry, fraction),
            durationText = formatDuration(route.durationSeconds),
            distanceText = formatMiles(route.distanceMiles),
            best = index == 0,
            selected = selected,
        )
    }
}

/**
 * Returns the point that lies [fraction] of the way along [points] by distance, where 0 is the
 * first point and 1 the last.
 */
fun pointAlongRoute(points: List<GeoPoint>, fraction: Double): GeoPoint {
    if (points.isEmpty()) return DefaultLocation
    if (points.size == 1) return points.first()
    val legs = points.zipWithNext { from, to -> distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE }
    val total = legs.sum()
    if (total <= 0.0) return points.first()
    var remaining = total * fraction.coerceIn(0.0, 1.0)
    for (index in legs.indices) {
        val leg = legs[index]
        if (remaining <= leg || index == legs.lastIndex) {
            val t = if (leg <= 0.0) 0.0 else (remaining / leg).coerceIn(0.0, 1.0)
            val from = points[index]
            val to = points[index + 1]
            return GeoPoint(
                latitude = from.latitude + (to.latitude - from.latitude) * t,
                longitude = from.longitude + (to.longitude - from.longitude) * t,
            )
        }
        remaining -= leg
    }
    return points.last()
}

private const val SELECTED_BADGE_FRACTION = 0.5
private val ALTERNATIVE_BADGE_FRACTIONS = doubleArrayOf(0.36, 0.64)
