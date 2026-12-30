package com.razor.drive.model

import java.util.Locale

/**
 * Road preferences the driver sets on the route preview sheet.
 *
 * @property avoidHighways True to ask for and prefer a route that stays off motorway-style
 *   highways.
 * @property avoidTolls True to ask for a route that avoids toll roads.
 * @property avoidFerries True to ask for a route that avoids ferries.
 */
data class RoutePreferences(
    val avoidHighways: Boolean = false,
    val avoidTolls: Boolean = false,
    val avoidFerries: Boolean = false,
) {
    /** True when at least one road type is set to be avoided. */
    val avoidsAnything: Boolean
        get() = avoidHighways || avoidTolls || avoidFerries

    /** Number of avoided road types, used for the "Avoid" pill badge. */
    val avoidCount: Int
        get() = listOf(avoidHighways, avoidTolls, avoidFerries).count { it }
}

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

/** True when the route carries a toll notice from its traffic corridor or turn engine. */
fun DrivingRoute.usesTollRoads(): Boolean = restrictions.any { it.isToll }

/**
 * Picks the route to highlight for [preferences] among the routes returned fastest first.
 *
 * With "Avoid highways" on, the fastest route that stays off highways wins. When every route uses
 * a highway, the fastest route is kept. With "Avoid tolls" on, a route with a toll notice is
 * passed over when another route on screen has no toll notice. Google and Valhalla compute
 * avoided routes on request. The public OSRM demo rejects exclude flags, so OSRM falls back to
 * its base route; the merged options still keep the avoided routes from the other sources.
 * Ferries are passed to the route providers, which honor them when they can.
 */
fun preferredRoute(routes: List<DrivingRoute>, preferences: RoutePreferences): DrivingRoute? {
    if (routes.isEmpty()) return null
    if (!preferences.avoidsAnything) return routes.first()
    var candidates = routes
    if (preferences.avoidHighways) {
        val withoutHighways = candidates.filter { !it.usesHighways() }
        if (withoutHighways.isNotEmpty()) candidates = withoutHighways
    }
    if (preferences.avoidTolls) {
        val withoutTolls = candidates.filter { !it.usesTollRoads() }
        if (withoutTolls.isNotEmpty()) candidates = withoutTolls
    }
    return candidates.first()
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
