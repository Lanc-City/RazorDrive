package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RoadRestriction
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RouteStep
import com.razor.drive.model.normalizeBearing
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Driving route service backed by the public Valhalla server (valhalla1.openstreetmap.de).
 * No API key needed. Routes use the auto costing only.
 *
 * It is the fallback turn-by-turn source when OSRM fails or has no route. Requests contain only
 * the two locations, the driving costing, and options such as avoiding highways or the origin
 * heading. They carry no account or profile identifiers.
 */
class ValhallaRoutingService(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : RoutingService {

    override suspend fun drivingRoutes(
        origin: GeoPoint,
        destination: GeoPoint,
        originHeadingDegrees: Float?,
        preferences: RoutePreferences,
    ): List<DrivingRoute> = withContext(ioDispatcher) {
        val body = valhallaRequestBody(origin, destination, originHeadingDegrees, preferences)
        ValhallaResponseParser.parse(http.post("$baseUrl/route".toHttpUrl(), body))
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://valhalla1.openstreetmap.de"
    }
}

/** Degrees on each side of the origin heading that Valhalla may use to snap the departure road. */
private const val HEADING_TOLERANCE_DEGREES = 60

/** Builds the JSON request body for the Valhalla `/route` endpoint. */
fun valhallaRequestBody(
    origin: GeoPoint,
    destination: GeoPoint,
    originHeadingDegrees: Float? = null,
    preferences: RoutePreferences = RoutePreferences(),
): String {
    val originJson = JSONObject()
        .put("lat", origin.latitude)
        .put("lon", origin.longitude)
    val heading = originHeadingDegrees?.takeIf { it.isFinite() }
    if (heading != null) {
        originJson.put("heading", normalizeBearing(heading.toDouble()).roundToInt() % 360)
        originJson.put("heading_tolerance", HEADING_TOLERANCE_DEGREES)
    }
    val destinationJson = JSONObject()
        .put("lat", destination.latitude)
        .put("lon", destination.longitude)
    val root = JSONObject()
        .put("locations", JSONArray().put(originJson).put(destinationJson))
        .put("costing", "auto")
        .put("directions_options", JSONObject().put("units", "miles"))
        .put("alternates", 2)
    if (preferences.avoidsAnything) {
        val autoOptions = JSONObject()
        if (preferences.avoidHighways) autoOptions.put("use_highways", 0.0)
        if (preferences.avoidTolls) autoOptions.put("use_tolls", 0.0)
        if (preferences.avoidFerries) autoOptions.put("use_ferries", 0.0)
        root.put("costing_options", JSONObject().put("auto", autoOptions))
    }
    return root.toString()
}

/** Parses a Valhalla `/route` response with shape polylines and turn-by-turn maneuvers. */
object ValhallaResponseParser {

    private const val METERS_PER_MILE = 1609.344
    private const val SHAPE_PRECISION = 6
    private const val TOLL_ROUTE_NOTICE = "This route has tolls"

    /**
     * Returns the main route first, then any alternates. Returns an empty list when the reply has
     * no usable trip. Throws [JSONException] when the reply is not valid Valhalla JSON.
     */
    fun parse(body: String): List<DrivingRoute> {
        val root = JSONObject(body)
        val result = ArrayList<DrivingRoute>()
        parseTrip(root.optJSONObject("trip"), "valhalla-0")?.let { result += it }
        val alternates = root.optJSONArray("alternates")
        if (alternates != null) {
            for (index in 0 until alternates.length()) {
                val alternate = alternates.optJSONObject(index) ?: continue
                val route = parseTrip(alternate.optJSONObject("trip"), "valhalla-${index + 1}") ?: continue
                result += route
            }
        }
        return result
    }

    private fun parseTrip(trip: JSONObject?, id: String): DrivingRoute? {
        if (trip == null) return null
        val summary = trip.optJSONObject("summary")
        val legs = trip.optJSONArray("legs") ?: return null
        val geometry = ArrayList<GeoPoint>()
        val steps = ArrayList<RouteStep>()
        var totalDistanceMeters = 0.0
        var totalDurationSeconds = 0.0
        var anyLegHasToll = false
        val usedStepIds = HashSet<String>()
        for (legIndex in 0 until legs.length()) {
            val leg = legs.optJSONObject(legIndex) ?: continue
            val shape = leg.optString("shape")
            if (shape.isEmpty()) continue
            val legGeometry = decodePolyline(shape, SHAPE_PRECISION)
            if (legGeometry.size < 2) continue
            if (geometry.isNotEmpty() && geometry.last() == legGeometry.first()) {
                geometry.addAll(legGeometry.drop(1))
            } else {
                geometry.addAll(legGeometry)
            }
            val legSummary = leg.optJSONObject("summary")
            totalDistanceMeters += (legSummary?.optDouble("length", 0.0) ?: 0.0) * METERS_PER_MILE
            totalDurationSeconds += legSummary?.optDouble("time", 0.0) ?: 0.0
            if (legSummary?.optFlag("has_toll") == true) anyLegHasToll = true
            val maneuvers = leg.optJSONArray("maneuvers")
            if (maneuvers != null) {
                for (maneuverIndex in 0 until maneuvers.length()) {
                    val maneuver = maneuvers.optJSONObject(maneuverIndex) ?: continue
                    val step = parseManeuver(maneuver, legGeometry, usedStepIds) ?: continue
                    steps += step
                }
            }
        }
        if (geometry.size < 2) return null
        val summaryDistance = (summary?.optDouble("length", 0.0) ?: 0.0) * METERS_PER_MILE
        val summaryDuration = summary?.optDouble("time", 0.0) ?: 0.0
        val distanceMeters = summaryDistance.takeIf { it.isFinite() && it > 0.0 } ?: totalDistanceMeters
        val durationSeconds = summaryDuration.takeIf { it.isFinite() && it > 0.0 } ?: totalDurationSeconds
        if (distanceMeters <= 0.0) return null
        val hasToll = summary?.optFlag("has_toll") == true || anyLegHasToll
        val restrictions = if (hasToll) {
            listOf(
                RoadRestriction(
                    text = TOLL_ROUTE_NOTICE,
                    location = geometry.first(),
                    isClosure = false,
                    isToll = true,
                ),
            )
        } else {
            emptyList()
        }
        return DrivingRoute(
            id = id,
            distanceMeters = distanceMeters,
            durationSeconds = durationSeconds.coerceAtLeast(0.0),
            geometry = geometry,
            steps = steps,
            restrictions = restrictions,
        )
    }

    /** Reads a true/false flag that may arrive as a boolean, a number, or text. */
    private fun JSONObject.optFlag(key: String): Boolean {
        val value = opt(key) ?: return false
        return when (value) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value.equals("true", ignoreCase = true) || value == "1"
            else -> false
        }
    }

    private fun parseManeuver(
        maneuver: JSONObject,
        geometry: List<GeoPoint>,
        usedStepIds: MutableSet<String>,
    ): RouteStep? {
        val beginIndex = maneuver.optInt("begin_shape_index", -1)
        if (beginIndex !in geometry.indices) return null
        val type = maneuver.optInt("type", -1)
        val streetNames = maneuver.optJSONArray("street_names")
        var roadName = ""
        if (streetNames != null) {
            for (index in 0 until streetNames.length()) {
                val value = streetNames.opt(index)
                if (value is String && value.isNotBlank()) {
                    roadName = value.trim()
                    break
                }
            }
        }
        val instruction = maneuver.optString("instruction").trim().removeSuffix(".")
        val lengthMiles = maneuver.optDouble("length", 0.0)
        val timeSeconds = maneuver.optDouble("time", 0.0)
        var id = "step-${usedStepIds.size}"
        while (!usedStepIds.add(id)) id = "step-${usedStepIds.size}-${beginIndex}"
        return RouteStep(
            id = id,
            instruction = instruction.ifEmpty { if (type in ARRIVAL_TYPES) "Arrive at destination" else "Continue" },
            icon = valhallaManeuverIcon(type),
            location = geometry[beginIndex],
            distanceMeters = if (lengthMiles.isFinite()) (lengthMiles * METERS_PER_MILE).coerceAtLeast(0.0) else 0.0,
            durationSeconds = if (timeSeconds.isFinite()) timeSeconds.coerceAtLeast(0.0) else 0.0,
            roadName = roadName,
        )
    }

    private val ARRIVAL_TYPES = setOf(4, 5, 6)

    /** Maps a Valhalla maneuver type code to the banner icon. */
    fun valhallaManeuverIcon(type: Int): ManeuverIcon = when (type) {
        4, 5, 6 -> ManeuverIcon.ARRIVE
        26, 27 -> ManeuverIcon.ROUNDABOUT
        12, 13 -> ManeuverIcon.U_TURN
        9 -> ManeuverIcon.SLIGHT_RIGHT
        16 -> ManeuverIcon.SLIGHT_LEFT
        10, 18, 20, 23, 37 -> ManeuverIcon.RIGHT
        11 -> ManeuverIcon.SHARP_RIGHT
        14 -> ManeuverIcon.SHARP_LEFT
        15, 19, 21, 24, 38 -> ManeuverIcon.LEFT
        else -> ManeuverIcon.STRAIGHT
    }

    /** Decodes a Valhalla encoded polyline with [precision] decimal digits. */
    fun decodePolyline(encoded: String, precision: Int = SHAPE_PRECISION): List<GeoPoint> {
        if (encoded.isEmpty()) return emptyList()
        val factor = Math.pow(10.0, precision.toDouble())
        val points = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0L
        var lng = 0L
        while (index < encoded.length) {
            var shift = 0
            var result = 0
            var byte: Int
            do {
                if (index >= encoded.length) return points
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1f) shl shift)
                shift += 5
            } while (byte >= 0x20 && shift < 35)
            lat += if (result and 1 != 0) (result shr 1).inv().toLong() else (result shr 1).toLong()
            shift = 0
            result = 0
            do {
                if (index >= encoded.length) return points
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1f) shl shift)
                shift += 5
            } while (byte >= 0x20 && shift < 35)
            lng += if (result and 1 != 0) (result shr 1).inv().toLong() else (result shr 1).toLong()
            val latitude = lat / factor
            val longitude = lng / factor
            if (latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                points += GeoPoint(latitude = latitude, longitude = longitude)
            }
        }
        return points
    }
}
