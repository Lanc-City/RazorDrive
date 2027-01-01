package com.razor.drive.data.routing

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.TrafficCorridor
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Combines anonymous live traffic corridors with turn-by-turn maneuvers from OSRM and Valhalla.
 *
 * The corridor source (Google) supplies route geometry, live travel time, traffic samples, and
 * road restrictions. OSRM and Valhalla are both asked for routes with alternatives, using the
 * same road preferences as the corridor source. Each corridor is paired with the closest unused
 * turn route that follows the same roads, so the corridor keeps its live travel time and
 * restrictions while the steps, banner, voice callouts, and off-route checks use the turn
 * engine's maneuvers projected onto the corridor line.
 *
 * The result merges aligned corridors, corridors without a matching turn route (kept as
 * traffic-aware routes with live time and no steps), and unused turn routes as further
 * alternatives. Near-identical lines are merged, with live corridor data preferred over a raw
 * turn-engine route on the same roads, and the fastest distinct routes are returned first.
 *
 * When the corridor source is disabled, slow, rate-limited, fails, or returns no data, the
 * direct OSRM and Valhalla routes are merged the same way, so route calculation still works
 * with plain routing.
 *
 * Each turn source is bounded by [turnTimeoutMillis]. A slow or unreachable turn server then
 * leaves the corridor route without steps, or the other turn source, instead of holding the
 * whole request past its deadline. This matters most for automatic reroutes, where giving up on
 * the whole request would leave the driver waiting for the next attempt.
 *
 * [drivingRouteUpdates] streams the result for callers that can show a route early: as soon as
 * the corridor source answers, its routes are emitted without steps, and the merged list with
 * the aligned turn steps follows when OSRM and Valhalla finish or time out. [drivingRoutes]
 * returns only the final merged list.
 */
class CorridorRoutingService(
    private val corridorSource: TrafficRouteSource,
    private val osrm: RoutingService,
    private val valhalla: RoutingService,
    private val corridorTimeoutMillis: Long = CORRIDOR_TIMEOUT_MILLIS,
    private val turnTimeoutMillis: Long = TURN_TIMEOUT_MILLIS,
    private val corridorAllowed: suspend () -> Boolean = { true },
) : RoutingService {

    override suspend fun drivingRoutes(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
        preferences: RoutePreferences,
    ): List<DrivingRoute> =
        drivingRouteUpdates(origin, destination, originHeadingDegrees, preferences).last()

    override fun drivingRouteUpdates(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
        preferences: RoutePreferences,
    ): Flow<List<DrivingRoute>> = channelFlow {
        val corridorsDeferred = async {
            try {
                if (!corridorAllowed()) return@async null
                withTimeoutOrNull(corridorTimeoutMillis) {
                    corridorSource.corridors(origin, destination, preferences)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Rate limit, network error, or unreadable reply: use direct routing.
                null
            }
        }
        val osrmDeferred = async {
            try {
                Result.success(
                    withTimeoutOrNull(turnTimeoutMillis) {
                        osrm.drivingRoutes(origin, destination, originHeadingDegrees, preferences)
                    } ?: throw IOException("OSRM timed out after $turnTimeoutMillis ms"),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
        val valhallaDeferred = async {
            try {
                Result.success(
                    withTimeoutOrNull(turnTimeoutMillis) {
                        valhalla.drivingRoutes(origin, destination, originHeadingDegrees, preferences)
                    } ?: throw IOException("Valhalla timed out after $turnTimeoutMillis ms"),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

        val corridors = corridorsDeferred.await().orEmpty()
        var sent: List<DrivingRoute>? = null
        if (corridors.isNotEmpty()) {
            // The corridor line is usable without steps: send it now so the caller can show the
            // route before the turn sources answer.
            val corridorOnly = mergeCandidates(corridors, emptyList(), emptyList())
            if (corridorOnly.isNotEmpty()) {
                send(corridorOnly)
                sent = corridorOnly
            }
        }

        val osrmOutcome = osrmDeferred.await()
        val valhallaOutcome = valhallaDeferred.await()
        val osrmRoutes = osrmOutcome.getOrNull().orEmpty()
        val valhallaRoutes = valhallaOutcome.getOrNull().orEmpty()

        val merged = mergeCandidates(corridors, osrmRoutes, valhallaRoutes)
        if (merged.isNotEmpty()) {
            // Send the final list only when the turn sources added steps or options.
            if (merged != sent) send(merged)
            return@channelFlow
        }

        val osrmError = osrmOutcome.exceptionOrNull()
        val valhallaError = valhallaOutcome.exceptionOrNull()
        if (osrmError != null && valhallaError != null) throw valhallaError
        if (sent == null) send(emptyList())
    }

    /**
     * Builds the option list from every source. Corridors are aligned to matching turn routes
     * first; a corridor with no match stays as a live route without steps, and turn routes that
     * were not used stay as direct alternatives. Near-identical lines are merged.
     */
    private fun mergeCandidates(
        corridors: List<TrafficCorridor>,
        osrmRoutes: List<DrivingRoute>,
        valhallaRoutes: List<DrivingRoute>,
    ): List<DrivingRoute> {
        val turnRoutes = osrmRoutes + valhallaRoutes
        val alignment = alignCorridors(corridors, turnRoutes)
        val candidates = ArrayList<DrivingRoute>()
        candidates += alignment.routes
        for (index in corridors.indices) {
            if (index !in alignment.usedCorridorIndices) candidates += corridorRoute(corridors[index])
        }
        for (index in turnRoutes.indices) {
            if (index !in alignment.usedTurnRouteIndices) candidates += turnRoutes[index]
        }
        return distinctRoutes(candidates)
    }

    /**
     * Pairs each corridor with its closest unused turn route when the two lines follow the same
     * roads, and returns the aligned routes with the corridor and turn-route indices used.
     */
    private fun alignCorridors(
        corridors: List<TrafficCorridor>,
        turnRoutes: List<DrivingRoute>,
    ): CorridorAlignment {
        if (corridors.isEmpty() || turnRoutes.isEmpty()) {
            return CorridorAlignment(emptyList(), emptySet(), emptySet())
        }
        val matches = ArrayList<CorridorMatch>()
        for (corridorIndex in corridors.indices) {
            val maxDeviation = corridorMatchMaxDeviationMeters(corridors[corridorIndex].distanceMeters)
            for (routeIndex in turnRoutes.indices) {
                val deviation = averageDeviationMeters(corridors[corridorIndex].geometry, turnRoutes[routeIndex].geometry)
                if (deviation <= maxDeviation) {
                    matches += CorridorMatch(corridorIndex, routeIndex, deviation)
                }
            }
        }
        matches.sortBy { it.deviation }
        val corridorUsed = BooleanArray(corridors.size)
        val routeUsed = BooleanArray(turnRoutes.size)
        val aligned = ArrayList<DrivingRoute>()
        for (match in matches) {
            if (corridorUsed[match.corridorIndex] || routeUsed[match.routeIndex]) continue
            corridorUsed[match.corridorIndex] = true
            routeUsed[match.routeIndex] = true
            aligned += alignCorridorWithRoute(corridors[match.corridorIndex], turnRoutes[match.routeIndex])
        }
        return CorridorAlignment(
            routes = aligned,
            usedCorridorIndices = corridors.indices.filter { corridorUsed[it] }.toSet(),
            usedTurnRouteIndices = turnRoutes.indices.filter { routeUsed[it] }.toSet(),
        )
    }

    /**
     * Drops near-identical options, fastest first. When a raw turn-engine route shares its roads
     * with a live corridor route, the corridor route wins so its live time, traffic, and
     * restrictions stay on the map.
     */
    private fun distinctRoutes(candidates: List<DrivingRoute>): List<DrivingRoute> {
        if (candidates.isEmpty()) return emptyList()
        val kept = ArrayList<DrivingRoute>()
        for (route in candidates.sortedWith(ROUTE_ORDER)) {
            val duplicateIndex = kept.indexOfFirst { existing -> nearIdentical(existing, route) }
            if (duplicateIndex < 0) {
                kept += route
            } else if (!kept[duplicateIndex].trafficAware && route.trafficAware) {
                kept[duplicateIndex] = route
            }
        }
        return kept.sortedWith(ROUTE_ORDER)
    }

    private fun nearIdentical(first: DrivingRoute, second: DrivingRoute): Boolean =
        areNearIdenticalGeometries(
            first = first.geometry,
            second = second.geometry,
            distanceMeters = minOf(first.distanceMeters, second.distanceMeters),
        )

    private data class CorridorMatch(
        val corridorIndex: Int,
        val routeIndex: Int,
        val deviation: Double,
    )

    private data class CorridorAlignment(
        val routes: List<DrivingRoute>,
        val usedCorridorIndices: Set<Int>,
        val usedTurnRouteIndices: Set<Int>,
    )

    private companion object {
        /**
         * Maximum wait for the traffic corridor before falling back to OSRM/Valhalla alone.
         * The Google source makes two sequential requests (directions page, then its preloaded
         * route payload), each with a 6 s timeout, so the whole call allows both to finish.
         */
        const val CORRIDOR_TIMEOUT_MILLIS = 12_500L

        /**
         * Maximum wait for one OSRM or Valhalla turn-by-turn request. Both run beside the corridor
         * request, so the whole call finishes within the corridor wait. That leaves a wide margin
         * under the 20 s automatic-reroute deadline, so a slow turn server cannot make the reroute
         * give up and drop a usable corridor route.
         */
        const val TURN_TIMEOUT_MILLIS = 8_000L

        /** Fastest first; on a tie, a live corridor route comes before a raw turn-engine route. */
        val ROUTE_ORDER = compareBy<DrivingRoute>(
            { it.durationSeconds },
            { if (it.trafficAware) 0 else 1 },
        )
    }
}
