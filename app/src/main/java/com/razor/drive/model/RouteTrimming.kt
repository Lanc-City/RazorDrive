package com.razor.drive.model

/**
 * Returns the part of [route]'s line that is still ahead, for active guidance.
 *
 * The cut is measured in meters along the route geometry from its start. That is the same
 * monotonic, snapped distance that [RouteProgressTracker.traveledMeters] reports for the turn
 * banner and that drives the puck, so the drawn route line and the puck always agree on how much
 * of the route is done. The returned line starts at the interpolated point on the current segment
 * and keeps every vertex ahead, so passed road is no longer highlighted. An empty list means the
 * whole line is passed (or the route has no line).
 */
fun trimmedRouteGeometry(route: DrivingRoute, fromGeometryMeters: Double): List<GeoPoint> {
    val geometry = route.geometry
    if (geometry.size < 2) return emptyList()
    if (!fromGeometryMeters.isFinite() || fromGeometryMeters <= 0.0) return geometry
    val cumulative = cumulativeGeometryMeters(geometry)
    val total = cumulative.last()
    if (total <= 0.0 || fromGeometryMeters >= total - TRIM_MIN_REMAINING_METERS) return emptyList()
    return sliceRoutePoints(geometry, cumulative, fromGeometryMeters, total)
}

private const val TRIM_MIN_REMAINING_METERS = 0.05
