package com.razor.drive.model

/** A driving route returned by the routing service. */
data class DrivingRoute(
    val id: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    /** Route line as an ordered list of coordinates. Always has at least two points. */
    val geometry: List<GeoPoint>,
    /** Turn-by-turn maneuvers in travel order. Empty when the routing service gave no steps. */
    val steps: List<RouteStep> = emptyList(),
    /** Live traffic flow samples along the route corridor. Empty without traffic data. */
    val traffic: List<CorridorTrafficSpan> = emptyList(),
    /** Road closures, restrictions, or access warnings reported on the route corridor. */
    val restrictions: List<RoadRestriction> = emptyList(),
    /** True when the route line and travel time come from a live traffic corridor source. */
    val trafficAware: Boolean = false,
) {
    val distanceMiles: Double
        get() = distanceMeters / METERS_PER_MILE

    companion object {
        const val METERS_PER_MILE = 1609.344
    }
}

/**
 * A set of driving routes from [origin] to [destination].
 *
 * @property routes Never empty. The first route is the fastest one.
 * @property selectedRouteId Id of the route to highlight. Always matches one route in [routes].
 * @property requestId Increases with every new route request. The map fits the routes once per id.
 */
data class RoutePreview(
    val origin: GeoPoint,
    val destination: PlaceResult,
    val routes: List<DrivingRoute>,
    val selectedRouteId: String,
    val requestId: Long,
) {
    init {
        require(routes.isNotEmpty()) { "routes must not be empty" }
    }

    val selectedRoute: DrivingRoute
        get() = routes.firstOrNull { it.id == selectedRouteId } ?: routes.first()
}
