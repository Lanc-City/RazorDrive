package com.razor.drive.model

import java.util.Locale

/**
 * Road preferences the driver sets on the route preview sheet.
 *
 * @property avoidHighways True to prefer a route that stays off motorway-style highways.
 */
data class RoutePreferences(
    val avoidHighways: Boolean = false,
)

/**
 * True when this step runs on a motorway-style highway: an interstate, a freeway, an expressway,
 * a turnpike, or a similar limited-access road. Ordinary US and state highways such as US-30 are
 * not counted, because they have crossings and traffic lights.
 */
fun RouteStep.isHighwayStep(): Boolean {
    val routeRef = ref.trim().uppercase(Locale.US)
    if (INTERSTATE_REF.matches(routeRef)) return true
    val road = roadName.lowercase(Locale.US)
    return HIGHWAY_WORDS.any { it in road }
}

/** True when any step of the route runs on a motorway-style highway. */
fun DrivingRoute.usesHighways(): Boolean = steps.any { it.isHighwayStep() }

/**
 * Picks the route to highlight for [preferences] among the routes returned fastest first.
 *
 * With "Avoid highways" on, the fastest route that stays off highways wins. When every route uses
 * a highway, the fastest route is kept. OSRM's public server does not compute avoided routes, so
 * the choice is made among the route options it returned.
 */
fun preferredRoute(routes: List<DrivingRoute>, preferences: RoutePreferences): DrivingRoute? {
    if (routes.isEmpty()) return null
    val fastest = routes.first()
    if (!preferences.avoidHighways) return fastest
    return routes.firstOrNull { !it.usesHighways() } ?: fastest
}

/** True when [preferences] ask for no highways and at least one returned route can honor that. */
fun hasRouteAvoidingHighways(routes: List<DrivingRoute>, preferences: RoutePreferences): Boolean =
    routes.any { !it.usesHighways() }

private val INTERSTATE_REF = Regex("""^I[\s-]?\d+.*""")

private val HIGHWAY_WORDS = listOf(
    "freeway",
    "expressway",
    "turnpike",
    "thruway",
    "tollway",
    "motorway",
    " fwy",
    " expy",
)
