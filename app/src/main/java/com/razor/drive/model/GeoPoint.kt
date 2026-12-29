package com.razor.drive.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 coordinate. */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
) {
    init {
        require(latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "longitude out of range: $longitude" }
    }
}

/** Starting browsing location used only when location permission is missing or no fix is available yet. */
val DefaultLocation = GeoPoint(latitude = 37.7749, longitude = -122.4194)

private const val EARTH_RADIUS_MILES = 3958.7613
private const val EARTH_RADIUS_METERS = 6_371_000.0

/** Great-circle distance between two points in statute miles. */
fun distanceMiles(from: GeoPoint, to: GeoPoint): Double {
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val deltaLat = lat2 - lat1
    val deltaLon = Math.toRadians(to.longitude - from.longitude)
    val a = sin(deltaLat / 2) * sin(deltaLat / 2) +
        cos(lat1) * cos(lat2) * sin(deltaLon / 2) * sin(deltaLon / 2)
    return 2 * EARTH_RADIUS_MILES * asin(min(1.0, sqrt(a)))
}

/**
 * Point reached when leaving [origin] along [bearingDegrees] (clockwise from north) for [distanceMeters].
 * Uses flat-earth math, which is accurate at the short distances used for map markers and cones.
 */
fun destinationPoint(origin: GeoPoint, bearingDegrees: Double, distanceMeters: Double): GeoPoint {
    val bearing = Math.toRadians(bearingDegrees)
    val latRadians = Math.toRadians(origin.latitude)
    val deltaLat = Math.toDegrees(distanceMeters * cos(bearing) / EARTH_RADIUS_METERS)
    val deltaLon = Math.toDegrees(
        distanceMeters * sin(bearing) / (EARTH_RADIUS_METERS * cos(latRadians).coerceAtLeast(0.01)),
    )
    val latitude = (origin.latitude + deltaLat).coerceIn(-90.0, 90.0)
    val longitude = wrapLongitude(origin.longitude + deltaLon)
    return GeoPoint(latitude = latitude, longitude = longitude)
}

private fun wrapLongitude(longitude: Double): Double {
    val wrapped = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    return if (wrapped == -180.0 && longitude > 0.0) 180.0 else wrapped
}
