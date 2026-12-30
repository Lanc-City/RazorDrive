package com.razor.drive.model

/** Live traffic flow on one stretch of a route corridor. */
enum class TrafficFlow {
    FREE_FLOW,
    MODERATE,
    SLOW,
    HEAVY,
    STOPPED,
    UNKNOWN;

    companion object {
        /**
         * Maps a Google Maps traffic level to a flow: 4 is free flow, 3 moderate, 2 slow, and
         * 1 heavy. Any other value, including 0 (no traffic data at the end of a route), is
         * [UNKNOWN].
         */
        fun fromGoogleLevel(level: Int): TrafficFlow = when (level) {
            4 -> FREE_FLOW
            3 -> MODERATE
            2 -> SLOW
            1 -> HEAVY
            else -> UNKNOWN
        }
    }
}

/** Traffic sample on a route corridor, with distances measured from the corridor start. */
data class CorridorTrafficSpan(
    val startMeters: Double,
    val endMeters: Double,
    val flow: TrafficFlow,
    val speedMph: Double? = null,
)

/**
 * Road closure, toll, or restriction reported on a route corridor or turn engine.
 *
 * @property text Warning text from the source.
 * @property location Point on the corridor where the notice applies.
 * @property isClosure True when the road may be closed or blocked; false for other notices.
 * @property roadName Road name when the source gives one. Can be empty.
 * @property isToll True when the route crosses a toll road, bridge, or tunnel.
 */
data class RoadRestriction(
    val text: String,
    val location: GeoPoint,
    val isClosure: Boolean,
    val roadName: String = "",
    val isToll: Boolean = false,
)

/**
 * Live driving corridor from a traffic-aware source, before turn-by-turn steps are added.
 *
 * @property id Stable id, unique within one route reply.
 * @property distanceMeters Corridor length in meters.
 * @property durationSeconds Travel time in seconds with live traffic.
 * @property geometry Corridor line as an ordered list of coordinates, with at least two points.
 * @property traffic Traffic samples along the corridor.
 * @property restrictions Road closures and restrictions reported on the corridor.
 * @property summary Short source summary such as the main road names. Can be empty.
 */
data class TrafficCorridor(
    val id: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val geometry: List<GeoPoint>,
    val traffic: List<CorridorTrafficSpan> = emptyList(),
    val restrictions: List<RoadRestriction> = emptyList(),
    val summary: String = "",
)
