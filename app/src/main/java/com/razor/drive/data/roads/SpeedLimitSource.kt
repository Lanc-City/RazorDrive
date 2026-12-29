package com.razor.drive.data.roads

import com.razor.drive.data.alerts.OverpassDeFlockCameraSource
import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.SpeedLimitParser
import com.razor.drive.model.SpeedLimitRoad
import com.razor.drive.model.distanceMiles
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** Fetches roads with OSM `maxspeed` tags around a point. */
interface SpeedLimitSource {
    /** Posted roads within [radiusMeters] of [center], or null when every Overpass server fails. */
    suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<SpeedLimitRoad>?
}

/**
 * Account-free speed limit source. OpenStreetMap keeps posted limits in the `maxspeed` tag on road
 * ways. One keyless Overpass query fetches those ways near the driver; the public mirrors are
 * tried in order until one answers. No account, token, or device identifier is used.
 */
class OverpassSpeedLimitSource(
    private val http: JsonHttpClient,
    private val endpoints: List<String> = OverpassDeFlockCameraSource.DEFAULT_ENDPOINTS,
) : SpeedLimitSource {

    override suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<SpeedLimitRoad>? {
        val query = overpassSpeedLimitQuery(center, radiusMeters)
        val form = "data=" + URLEncoder.encode(query, Charsets.UTF_8.name())
        for (endpoint in endpoints) {
            val url = endpoint.toHttpUrlOrNull() ?: continue
            val body = try {
                http.post(
                    url,
                    form,
                    mapOf("Accept" to "application/json"),
                    JsonHttpClient.FORM_CONTENT_TYPE,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
            if (!body.trimStart().startsWith("{")) continue
            return OverpassSpeedLimitParser.parse(body)
        }
        return null
    }
}

/** Builds the Overpass query for roads with a posted speed limit around [center]. */
fun overpassSpeedLimitQuery(center: GeoPoint, radiusMeters: Int): String =
    "[out:json][timeout:10];" +
        "way(around:$radiusMeters,${center.latitude},${center.longitude})[\"highway\"][\"maxspeed\"];" +
        "out tags geom;"

/** Parses an Overpass `out tags geom` response into roads with a usable speed limit. */
object OverpassSpeedLimitParser {

    /**
     * Reads the `elements` array of an Overpass response. Keeps ways that have a parseable
     * `maxspeed` tag and at least two valid geometry points; ignores everything else.
     */
    fun parse(jsonText: String): List<SpeedLimitRoad> {
        if (!jsonText.trimStart().startsWith("{")) return emptyList()
        return runCatching {
            val root = JSONObject(jsonText)
            val elements = root.optJSONArray("elements") ?: return emptyList()
            val roads = ArrayList<SpeedLimitRoad>()
            for (index in 0 until elements.length()) {
                val element = elements.optJSONObject(index) ?: continue
                if (element.optString("type") != "way") continue
                val osmId = element.optLong("id", Long.MIN_VALUE)
                if (osmId == Long.MIN_VALUE) continue
                val tags = element.optJSONObject("tags") ?: continue
                val maxspeedMph = SpeedLimitParser.parseMph(tags.optString("maxspeed")) ?: continue
                val geometryJson = element.optJSONArray("geometry") ?: continue
                val geometry = ArrayList<GeoPoint>(geometryJson.length())
                for (pointIndex in 0 until geometryJson.length()) {
                    val point = geometryJson.optJSONObject(pointIndex) ?: continue
                    val lat = point.optDouble("lat", Double.NaN)
                    val lon = point.optDouble("lon", Double.NaN)
                    if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                    geometry += GeoPoint(lat, lon)
                }
                if (geometry.size < 2) continue
                roads += SpeedLimitRoad(id = osmId, maxspeedMph = maxspeedMph, geometry = geometry)
            }
            roads.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }
}

/** Supplies the posted speed limit under the driver. */
interface SpeedLimitRepository {
    /**
     * Speed limit in miles per hour for the road at [position], or null when the road has no known
     * limit. Reuses the last fetched roads while the driver stays close and the cache is fresh.
     */
    suspend fun limitMphNear(position: GeoPoint): Int?

    /** Drops the cached roads. A fetch already in flight will not refill the cache. */
    fun clear()
}

/**
 * [SpeedLimitRepository] that caches the last Overpass roads for [CACHE_TTL_MILLIS] while the
 * driver stays within [REUSE_RADIUS_METERS] of the last query center. A failed fetch keeps the last
 * cached roads, so the HUD does not flicker when a mirror is briefly unreachable.
 */
class OverpassSpeedLimitRepository(
    private val source: SpeedLimitSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : SpeedLimitRepository {

    private val mutex = Mutex()
    private val generation = AtomicInteger(0)

    @Volatile
    private var cachedRoads: List<SpeedLimitRoad> = emptyList()

    @Volatile
    private var lastCenter: GeoPoint? = null

    @Volatile
    private var lastFetchAtMillis: Long = 0L

    @Volatile
    private var lastAttemptAtMillis: Long = 0L

    override suspend fun limitMphNear(position: GeoPoint): Int? = mutex.withLock {
        val now = clock()
        val anchor = lastCenter
        val fresh = anchor != null &&
            now - lastFetchAtMillis < CACHE_TTL_MILLIS &&
            distanceMiles(anchor, position) * DrivingRoute.METERS_PER_MILE < REUSE_RADIUS_METERS
        val mayAttempt = now - lastAttemptAtMillis >= MIN_ATTEMPT_INTERVAL_MILLIS
        if (!fresh && mayAttempt) {
            val startedAt = generation.get()
            lastAttemptAtMillis = now
            val fetched = try {
                source.fetchNear(position, SEARCH_RADIUS_METERS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (generation.get() != startedAt) return@withLock null
            if (fetched != null) {
                cachedRoads = fetched
                lastCenter = position
                lastFetchAtMillis = clock()
            }
        }
        SpeedLimitParser.nearestLimitMph(position, cachedRoads)
    }

    override fun clear() {
        generation.incrementAndGet()
        cachedRoads = emptyList()
        lastCenter = null
        lastFetchAtMillis = 0L
        lastAttemptAtMillis = 0L
    }

    private companion object {
        const val SEARCH_RADIUS_METERS = 120
        const val CACHE_TTL_MILLIS = 60_000L
        const val REUSE_RADIUS_METERS = 80.0
        const val MIN_ATTEMPT_INTERVAL_MILLIS = 10_000L
    }
}
