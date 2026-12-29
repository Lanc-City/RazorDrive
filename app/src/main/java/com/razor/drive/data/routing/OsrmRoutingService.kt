package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RouteStep
import com.razor.drive.model.instructionFor
import com.razor.drive.model.maneuverIconFor
import com.razor.drive.model.normalizeBearing
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Finds driving routes between two points. */
interface RoutingService {
    /**
     * Requests driving-only routes from [origin] to [destination], with alternatives enabled.
     * Returns the fastest route first. Returns an empty list when no route exists.
     * Throws on network or response format errors.
     *
     * @param originHeadingDegrees Travel direction at [origin], in degrees clockwise from north, or
     *   null when the device has no bearing. Services may use it to choose the departure road in
     *   the driver's direction, for example when rerouting from a cross street.
     */
    suspend fun drivingRoutes(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float? = null,
    ): List<DrivingRoute>
}

/**
 * Driving route service backed by the public OSRM demo server (router.project-osrm.org).
 * No API key needed. Routes use the car profile only.
 */
class OsrmRoutingService(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = "https://router.project-osrm.org",
) : RoutingService {

    override suspend fun drivingRoutes(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
    ): List<DrivingRoute> = withContext(ioDispatcher) {
        val coordinates = listOf(origin, destination).joinToString(";") { point ->
            "${format(point.longitude)},${format(point.latitude)}"
        }
        val baseRequest = "$baseUrl/route/v1/driving/$coordinates".toHttpUrl().newBuilder()
            .addQueryParameter("alternatives", "true")
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "geojson")
            .addQueryParameter("steps", "true")
        val heading = originHeadingDegrees?.takeIf { it.isFinite() }
        if (heading == null) {
            OsrmResponseParser.parse(http.get(baseRequest.build()))
        } else {
            val bearing = normalizeBearing(heading.toDouble()).roundToInt() % 360
            val headingRequest = baseRequest.build().newBuilder()
                .addQueryParameter("bearings", "$bearing,$BEARING_RANGE_DEGREES;")
                .build()
            try {
                OsrmResponseParser.parse(http.get(headingRequest))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Some servers reject the bearings option. Rerouting must still work without it.
                OsrmResponseParser.parse(http.get(baseRequest.build()))
            }
        }
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.6f", value)

    private companion object {
        /** Degrees on each side of the origin heading that OSRM may use to snap the departure road. */
        const val BEARING_RANGE_DEGREES = 60
    }
}

/** Parses an OSRM `/route/v1` response requested with GeoJSON geometry and turn-by-turn steps. */
object OsrmResponseParser {

    /**
     * Returns the routes of a response, fastest first.
     * Returns an empty list when OSRM reports `NoRoute`.
     * Throws [JSONException] for other OSRM error codes.
     */
    fun parse(body: String): List<DrivingRoute> {
        val root = JSONObject(body)
        val code = root.optString("code")
        if (code == CODE_NO_ROUTE) return emptyList()
        if (code != CODE_OK) throw JSONException("OSRM error: $code")
        val routes = root.optJSONArray("routes") ?: return emptyList()
        val result = ArrayList<DrivingRoute>(routes.length())
        for (index in 0 until routes.length()) {
            val route = routes.optJSONObject(index) ?: continue
            val geometry = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val points = ArrayList<GeoPoint>(geometry.length())
            for (pointIndex in 0 until geometry.length()) {
                val pair = geometry.optJSONArray(pointIndex) ?: continue
                val longitude = pair.optDouble(0, Double.NaN)
                val latitude = pair.optDouble(1, Double.NaN)
                if (latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                    points += GeoPoint(latitude = latitude, longitude = longitude)
                }
            }
            if (points.size < 2) continue
            result += DrivingRoute(
                id = "route-$index",
                distanceMeters = route.optDouble("distance", 0.0),
                durationSeconds = route.optDouble("duration", 0.0),
                geometry = points,
                steps = parseSteps(route.optJSONArray("legs")),
            )
        }
        return result
    }

    private fun parseSteps(legs: JSONArray?): List<RouteStep> {
        if (legs == null) return emptyList()
        val steps = ArrayList<RouteStep>()
        for (legIndex in 0 until legs.length()) {
            val leg = legs.optJSONObject(legIndex) ?: continue
            val legSteps = leg.optJSONArray("steps") ?: continue
            for (stepIndex in 0 until legSteps.length()) {
                val step = legSteps.optJSONObject(stepIndex) ?: continue
                steps += parseStep(step, "step-${steps.size}") ?: continue
            }
        }
        return steps
    }

    private fun parseStep(step: JSONObject, id: String): RouteStep? {
        val maneuver = step.optJSONObject("maneuver") ?: return null
        val location = maneuver.optJSONArray("location") ?: return null
        val longitude = location.optDouble(0, Double.NaN)
        val latitude = location.optDouble(1, Double.NaN)
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val type = maneuver.optText("type")
        val modifier = maneuver.optText("modifier")
        val ref = step.optText("ref")
        val roadName = step.optText("name").ifEmpty { ref }
        val exitNumber = if (maneuver.isNull("exit")) 0 else maneuver.optInt("exit", 0)
        return RouteStep(
            id = id,
            instruction = instructionFor(type, modifier, roadName, exitNumber),
            icon = maneuverIconFor(type, modifier),
            location = GeoPoint(latitude = latitude, longitude = longitude),
            distanceMeters = step.optDouble("distance", 0.0).coerceAtLeast(0.0),
            durationSeconds = step.optDouble("duration", 0.0).coerceAtLeast(0.0),
            roadName = roadName,
            ref = ref,
        )
    }

    /** Reads a text field. JSON null and missing keys both become an empty string. */
    private fun JSONObject.optText(key: String): String = if (isNull(key)) "" else optString(key).trim()

    private const val CODE_OK = "Ok"
    private const val CODE_NO_ROUTE = "NoRoute"
}
