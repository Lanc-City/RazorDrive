package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.CorridorTrafficSpan
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadRestriction
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.TrafficCorridor
import com.razor.drive.model.TrafficFlow
import com.razor.drive.model.distanceMiles
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray

/** Anonymous source of live driving corridors: geometry, traffic, and road restrictions. */
interface TrafficRouteSource {
    /**
     * Returns live driving corridors from [origin] to [destination], fastest first.
     * [preferences] asks for route options such as avoiding highways.
     * Returns an empty list when the source has no route. Throws on network or format errors.
     */
    suspend fun corridors(
        origin: GeoPoint,
        destination: GeoPoint,
        preferences: RoutePreferences = RoutePreferences(),
    ): List<TrafficCorridor>
}

/**
 * Key-free Google Maps live route corridor source.
 *
 * The request carries only the origin and destination coordinates, the driving travel mode, and
 * route options such as avoiding highways. It sends no account, profile, sign-in, or cookie data:
 * the intermediate Google Maps page is read only to get the route request payload, and the
 * payload URL is rebuilt without account or signature parameters before the fetch.
 *
 * Google returns the corridor polyline, live travel time, traffic samples along the corridor, and
 * road closure or restriction warnings. Turn-by-turn steps are not taken from here.
 */
class GoogleTrafficRouteSource(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: HttpUrl = BASE_URL.toHttpUrl(),
) : TrafficRouteSource {

    override suspend fun corridors(
        origin: GeoPoint,
        destination: GeoPoint,
        preferences: RoutePreferences,
    ): List<TrafficCorridor> = withContext(ioDispatcher) {
        val pageUrl = googleDirectionsPageUrl(baseUrl, origin, destination, preferences)
        val page = http.get(pageUrl, HEADERS, REQUEST_TIMEOUT_MILLIS)
        val previewUrl = googlePreviewDirectionsUrl(baseUrl, page)
            ?: throw IOException("Google directions page has no route request")
        val body = http.get(previewUrl, HEADERS, REQUEST_TIMEOUT_MILLIS)
        GoogleDirectionsParser.parse(body)
    }

    private companion object {
        const val BASE_URL = "https://www.google.com"

        /** Per-request timeout; the page and its preloaded route are separate requests. */
        const val REQUEST_TIMEOUT_MILLIS = 6_000L
        // Google Maps serves the preloaded route request only to its web page, not to a lite
        // page for an app User-Agent. The browser User-Agent is the only header added; no
        // cookies, account, or profile data go with it.
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Safari/537.36"
        val HEADERS = mapOf(
            "Accept" to "*/*",
            "Accept-Language" to "en-US,en;q=0.9",
            "User-Agent" to BROWSER_USER_AGENT,
        )
    }
}

/** Builds the anonymous Google Maps directions page URL for driving from [origin] to [destination]. */
fun googleDirectionsPageUrl(
    baseUrl: HttpUrl,
    origin: GeoPoint,
    destination: GeoPoint,
    preferences: RoutePreferences = RoutePreferences(),
): HttpUrl {
    val builder = baseUrl.newBuilder()
        .addPathSegments("maps/dir/")
        .addQueryParameter("api", "1")
        .addQueryParameter("origin", formatCoordinate(origin))
        .addQueryParameter("destination", formatCoordinate(destination))
        .addQueryParameter("travelmode", "driving")
        .addQueryParameter("hl", "en")
        .addQueryParameter("gl", "us")
    val avoid = buildList {
        if (preferences.avoidHighways) add("highways")
        if (preferences.avoidTolls) add("tolls")
        if (preferences.avoidFerries) add("ferries")
    }
    if (avoid.isNotEmpty()) builder.addQueryParameter("avoid", avoid.joinToString(","))
    return builder.build()
}

/**
 * Extracts the route request URL that the Google Maps directions page preloads, and rebuilds it
 * with only the payload, language, and region. Account and signature parameters are dropped.
 * Returns null when the page has no route request.
 */
fun googlePreviewDirectionsUrl(baseUrl: HttpUrl, page: String): HttpUrl? {
    val start = page.indexOf(PREVIEW_PATH)
    if (start < 0) return null
    val quote = page.indexOf('"', start)
    val singleQuote = page.indexOf('\'', start)
    val end = listOf(quote, singleQuote).filter { it > start }.minOrNull() ?: return null
    val raw = page.substring(start, end)
        .replace("\\u003d", "=")
        .replace("\\u0026", "&")
        .replace("&amp;", "&")
    val absolute = if (raw.startsWith("http://") || raw.startsWith("https://")) {
        raw
    } else {
        "https://www.google.com$raw"
    }
    val pb = absolute.toHttpUrlOrNull()?.queryParameter("pb") ?: return null
    return baseUrl.newBuilder()
        .addPathSegments("maps/preview/directions")
        .addQueryParameter("hl", "en")
        .addQueryParameter("gl", "us")
        .addQueryParameter("pb", pb)
        .build()
}

private fun formatCoordinate(point: GeoPoint): String =
    String.format(Locale.US, "%.6f,%.6f", point.latitude, point.longitude)

private const val PREVIEW_PATH = "/maps/preview/directions?"

/**
 * Reads a Google Maps live directions reply into [TrafficCorridor] values.
 *
 * Google returns the corridor geometry as two delta-encoded coordinate lists, live travel time
 * apart from the base travel time, traffic samples along the route, and road closure, toll, or
 * restriction warnings on the route steps.
 */
object GoogleDirectionsParser {

    private const val COORDINATE_SCALE = 10_000_000.0
    private const val METERS_PER_MILE = 1609.344
    private const val XSSI_PREFIX = ")]}'"

    private val CLOSURE_WORDS = listOf(
        "closed", "closure", "blocked", "impassable", "no through",
    )
    private val RESTRICTION_WORDS = listOf(
        "restricted", "restriction", "private road", "private roads",
        "no access", "permit", "limited access", "local traffic only",
    )
    private val TOLL_WORDS = listOf("toll", "tolls")

    /**
     * Returns the valid corridors of a reply. Returns an empty list when the body is not the
     * expected JSON array or holds no route with a usable geometry and travel time.
     */
    fun parse(body: String): List<TrafficCorridor> {
        val json = stripXssi(body).trim()
        if (!json.startsWith("[")) return emptyList()
        val root = JSONArray(json)
        val results = root.optJSONArray(0) ?: return emptyList()
        val routes = results.optJSONArray(1) ?: return emptyList()
        val geometries = results.optJSONArray(7)
        val corridors = ArrayList<TrafficCorridor>(routes.length())
        for (index in 0 until routes.length()) {
            val route = routes.optJSONArray(index) ?: continue
            val geometry = parseGeometry(geometries?.optJSONArray(index)) ?: continue
            val summary = route.optJSONArray(0) ?: continue
            val distanceMeters = summary.optJSONArray(2)?.optDouble(0, 0.0) ?: 0.0
            val baseDuration = summary.optJSONArray(3)?.optDouble(0, 0.0) ?: 0.0
            val trafficDuration = summary.optJSONArray(10)
                ?.optJSONArray(0)
                ?.optDouble(0, Double.NaN)
            val durationSeconds = trafficDuration?.takeIf { it.isFinite() && it > 0.0 } ?: baseDuration
            if (!distanceMeters.isFinite() || distanceMeters <= 0.0) continue
            if (!durationSeconds.isFinite() || durationSeconds <= 0.0) continue
            corridors += TrafficCorridor(
                id = "google-$index",
                distanceMeters = distanceMeters,
                durationSeconds = durationSeconds,
                geometry = geometry,
                traffic = parseTraffic(route),
                restrictions = parseRestrictions(route, geometry),
                summary = summary.optText(1),
            )
        }
        return corridors
    }

    private fun stripXssi(body: String): String {
        val trimmed = body.trimStart()
        if (!trimmed.startsWith(XSSI_PREFIX)) return trimmed
        val newline = trimmed.indexOf('\n')
        return if (newline >= 0) trimmed.substring(newline + 1) else trimmed.removePrefix(XSSI_PREFIX)
    }

    private fun parseGeometry(geometry: JSONArray?): List<GeoPoint>? {
        val latDeltas = geometry?.optJSONArray(0) ?: return null
        val lngDeltas = geometry.optJSONArray(1) ?: return null
        if (latDeltas.length() < 2 || latDeltas.length() != lngDeltas.length()) return null
        var lat = latDeltas.optDouble(0, Double.NaN)
        var lng = lngDeltas.optDouble(0, Double.NaN)
        if (!lat.isFinite() || !lng.isFinite()) return null
        val points = ArrayList<GeoPoint>(latDeltas.length())
        addPoint(points, lat, lng)
        for (index in 1 until latDeltas.length()) {
            val deltaLat = latDeltas.optDouble(index, Double.NaN)
            val deltaLng = lngDeltas.optDouble(index, Double.NaN)
            if (!deltaLat.isFinite() || !deltaLng.isFinite()) continue
            lat += deltaLat
            lng += deltaLng
            addPoint(points, lat, lng)
        }
        return if (points.size >= 2) points else null
    }

    private fun addPoint(points: MutableList<GeoPoint>, lat: Double, lng: Double) {
        val latitude = lat / COORDINATE_SCALE
        val longitude = lng / COORDINATE_SCALE
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
        val point = GeoPoint(latitude = latitude, longitude = longitude)
        if (points.isNotEmpty() && points.last() == point) return
        points += point
    }

    private fun parseTraffic(route: JSONArray): List<CorridorTrafficSpan> {
        val segments = route.optJSONArray(3)?.optJSONArray(0) ?: return emptyList()
        val spans = ArrayList<CorridorTrafficSpan>()
        var previousEnd = 0.0
        for (index in 0 until segments.length()) {
            val entry = segments.optJSONArray(index) ?: continue
            val end = entry.optDouble(0, Double.NaN)
            if (!end.isFinite() || end <= previousEnd) continue
            val level = entry.optInt(3, -1)
            val speed = entry.optDouble(4, Double.NaN).takeIf { it.isFinite() && it > 0.0 }
            spans += CorridorTrafficSpan(
                startMeters = previousEnd,
                endMeters = end,
                flow = TrafficFlow.fromGoogleLevel(level),
                speedMph = speed,
            )
            previousEnd = end
        }
        return spans
    }

    private fun parseRestrictions(route: JSONArray, geometry: List<GeoPoint>): List<RoadRestriction> {
        val restrictions = ArrayList<RoadRestriction>()
        val seen = HashSet<String>()
        // Route-level warnings, such as "This route has tolls.", sit in the summary array at
        // index 9. Read them first so a toll warning replaces any step-level "Toll road".
        val summaryWarnings = route.optJSONArray(0)?.optJSONArray(9)
        if (summaryWarnings != null) {
            addWarnings(restrictions, seen, summaryWarnings, geometry, 0.0)
        }
        // Legacy reply layout used by older captures keeps route warnings at index 22, slot 8.
        val legacyRouteWarnings = route.optJSONArray(22)?.optJSONArray(8)
        if (legacyRouteWarnings != null) {
            addWarnings(restrictions, seen, legacyRouteWarnings, geometry, 0.0)
        }
        // Steps sit at route[1][0][1][1][1] in the live Google Maps payload, and each step's
        // warnings hang off its own data array at index 9.
        val steps = route.optJSONArray(1)
            ?.optJSONArray(0)
            ?.optJSONArray(1)
            ?.optJSONArray(1)
            ?.optJSONArray(1)
        if (steps != null) {
            var cumulative = 0.0
            for (index in 0 until steps.length()) {
                val stepEntry = steps.optJSONArray(index) ?: continue
                val step = stepEntry.optJSONArray(0) ?: continue
                val warnings = step.optJSONArray(9)
                if (warnings != null) {
                    addWarnings(restrictions, seen, warnings, geometry, cumulative)
                }
                val stepDistance = step.optJSONArray(2)?.optDouble(0, 0.0) ?: 0.0
                if (stepDistance.isFinite() && stepDistance > 0.0) cumulative += stepDistance
            }
        }
        return restrictions
    }

    /** Adds every meaningful notice of a warning array; unrelated notes are filtered out. */
    private fun addWarnings(
        restrictions: MutableList<RoadRestriction>,
        seen: MutableSet<String>,
        warnings: JSONArray,
        geometry: List<GeoPoint>,
        distanceMeters: Double,
    ) {
        for (index in 0 until warnings.length()) {
            val warning = warnings.optJSONArray(index) ?: continue
            val text = warningText(warning) ?: continue
            addRestriction(restrictions, seen, text, geometry, distanceMeters)
        }
    }

    /** Reads the warning text. Live warnings keep their text at index 1. */
    private fun warningText(warning: JSONArray): String? {
        val preferred = warning.opt(1)
        if (preferred is String && preferred.isNotBlank()) return preferred.trim()
        for (index in 0 until warning.length()) {
            val value = warning.opt(index)
            if (value is String && value.isNotBlank()) return value.trim()
        }
        return null
    }

    private fun addRestriction(
        restrictions: MutableList<RoadRestriction>,
        seen: MutableSet<String>,
        text: String,
        geometry: List<GeoPoint>,
        distanceMeters: Double,
    ) {
        val lower = text.lowercase(Locale.US)
        val isClosure = CLOSURE_WORDS.any { it in lower }
        val isToll = !isClosure && TOLL_WORDS.any { it in lower }
        val isRestriction = RESTRICTION_WORDS.any { it in lower }
        if (!isClosure && !isToll && !isRestriction) return
        // One clean toll notice per route; route-level "This route has tolls." is read first.
        if (isToll && restrictions.any { it.isToll }) return
        val location = pointAtDistance(geometry, distanceMeters)
        val key = "$text@${location.latitude}/${location.longitude}"
        if (!seen.add(key)) return
        restrictions += RoadRestriction(
            text = text,
            location = location,
            isClosure = isClosure,
            isToll = isToll,
        )
    }

    /** Point along [geometry] at [distanceMeters] from its start, interpolated on a segment. */
    private fun pointAtDistance(geometry: List<GeoPoint>, distanceMeters: Double): GeoPoint {
        if (geometry.isEmpty()) return GeoPoint(latitude = 0.0, longitude = 0.0)
        if (distanceMeters <= 0.0) return geometry.first()
        var remaining = distanceMeters
        for (index in 0 until geometry.size - 1) {
            val start = geometry[index]
            val end = geometry[index + 1]
            val segmentMeters = distanceMiles(start, end) * METERS_PER_MILE
            if (remaining <= segmentMeters && segmentMeters > 0.0) {
                val fraction = (remaining / segmentMeters).coerceIn(0.0, 1.0)
                return GeoPoint(
                    latitude = start.latitude + (end.latitude - start.latitude) * fraction,
                    longitude = start.longitude + (end.longitude - start.longitude) * fraction,
                )
            }
            remaining -= segmentMeters
        }
        return geometry.last()
    }

    private fun JSONArray.optText(index: Int): String {
        val value = opt(index)
        return if (value is String) value.trim() else ""
    }
}
