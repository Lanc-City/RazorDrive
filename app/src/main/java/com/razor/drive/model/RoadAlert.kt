package com.razor.drive.model

import kotlin.math.cos

/** Category of a live road report. Each category has its own switch in Settings. */
enum class RoadAlertCategory {
    /** Police cars and speed traps. */
    POLICE,

    /** Fixed speed cameras, red-light cameras, and mobile camera traps. */
    SPEED_CAMERA,

    /** Crashes and accidents. */
    CRASH,

    /** Hazards such as pot holes, objects on the road, bad weather, and ice. */
    HAZARD,

    /** Construction and road work. */
    ROADWORKS,

    /** Closed roads and lanes. */
    CLOSURE,

    /** Slow and stopped traffic. Drawn as colored jam lines, not as markers. */
    TRAFFIC_JAM,
}

/** Specific detail of a road report, when the source gives a recognizable subtype. */
enum class RoadAlertSubtype {
    /** No more specific detail than the report category. */
    NONE,

    /** A stopped car on the shoulder or in a travel lane. */
    CAR_STOPPED,

    /** A police report with a mobile speed camera, such as Waze `POLICE_WITH_MOBILE_CAMERA`. */
    POLICE_WITH_MOBILE_CAMERA,
}

/** One live road report shown on the map. */
data class RoadAlert(
    val id: String,
    val category: RoadAlertCategory,
    val location: GeoPoint,
    val roadName: String? = null,
    /** Optional cross-street, neighborhood, or landmark context from the source. */
    val context: String? = null,
    val description: String? = null,
    /** Name of the driver who reported the alert, or null when the source gives none. */
    val reporter: String? = null,
    /** Time the report was made, or null when the source gave no usable time. */
    val reportedAtMillis: Long? = null,
    /** Thumbs-up votes on the report, or 0 when the source gives none. */
    val thumbsUpCount: Int = 0,
    /** More specific detail such as a stopped car or mobile police camera, used for the marker and card. */
    val subtype: RoadAlertSubtype = RoadAlertSubtype.NONE,
    /** Closed stretch of a road closure in travel order, or empty for a point report. */
    val points: List<GeoPoint> = emptyList(),
)

/** One traffic jam line with a level from 0 (light) to 5 (stopped). */
data class TrafficJam(
    val id: String,
    val level: Int,
    val points: List<GeoPoint>,
    val street: String? = null,
    val reportedAtMillis: Long? = null,
)

/** Live reports returned by one fetch or kept in memory. */
data class AlertFeed(
    val alerts: List<RoadAlert> = emptyList(),
    val jams: List<TrafficJam> = emptyList(),
) {
    val isEmpty: Boolean
        get() = alerts.isEmpty() && jams.isEmpty()

    companion object {
        val EMPTY = AlertFeed()
    }
}

/**
 * A latitude/longitude window used for alert requests around the user or the map view.
 *
 * @property north Northern latitude in degrees.
 * @property south Southern latitude in degrees.
 * @property west Western longitude in degrees.
 * @property east Eastern longitude in degrees.
 */
data class AlertBounds(
    val north: Double,
    val south: Double,
    val west: Double,
    val east: Double,
) {
    val isValid: Boolean
        get() = north > south && east > west &&
            north in -90.0..90.0 && south in -90.0..90.0 &&
            west in -180.0..180.0 && east in -180.0..180.0

    val center: GeoPoint
        get() = GeoPoint(latitude = (north + south) / 2.0, longitude = (west + east) / 2.0)

    /** True when [point] lies inside this window. */
    fun contains(point: GeoPoint): Boolean =
        point.latitude in south..north && point.longitude in west..east

    /** Shrinks this window toward its center by [factor] on each side, for example 0.75 keeps 75% of each half. */
    fun shrunk(factor: Double): AlertBounds {
        val centerLat = (north + south) / 2.0
        val centerLon = (west + east) / 2.0
        val halfLat = (north - south) / 2.0 * factor
        val halfLon = (east - west) / 2.0 * factor
        return AlertBounds(
            north = (centerLat + halfLat).coerceAtMost(90.0),
            south = (centerLat - halfLat).coerceAtLeast(-90.0),
            west = (centerLon - halfLon).coerceAtLeast(-180.0),
            east = (centerLon + halfLon).coerceAtMost(180.0),
        )
    }

    companion object {
        private const val METERS_PER_DEGREE = 111_320.0

        /** Window with sides [radiusMeters] from [center] in each direction. */
        fun around(center: GeoPoint, radiusMeters: Double): AlertBounds {
            val latDelta = radiusMeters / METERS_PER_DEGREE
            val cosLat = cos(Math.toRadians(center.latitude)).coerceAtLeast(0.1)
            val lonDelta = radiusMeters / (METERS_PER_DEGREE * cosLat)
            return AlertBounds(
                north = (center.latitude + latDelta).coerceAtMost(90.0),
                south = (center.latitude - latDelta).coerceAtLeast(-90.0),
                west = (center.longitude - lonDelta).coerceAtLeast(-180.0),
                east = (center.longitude + lonDelta).coerceAtMost(180.0),
            )
        }
    }
}
