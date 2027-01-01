package com.razor.drive.data.places

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.distanceMiles
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

/** Resolves the name of the road at a device position. */
fun interface RoadNameSource {
    /** Street name at [position], or null when unknown. Throws on network or format errors. */
    suspend fun roadNameAt(position: GeoPoint): String?
}

/** Supplies the current road name for the phone map when no active route step names it. */
interface RoadNameRepository {
    /** Road name at [position], or null when unknown. Keeps the last name on transient failures. */
    suspend fun roadNameNear(position: GeoPoint): String?

    /** Drops the cached road name. */
    fun clear()

    /** Repository that never resolves a name, used when no network lookup is available. */
    object None : RoadNameRepository {
        override suspend fun roadNameNear(position: GeoPoint): String? = null
        override fun clear() = Unit
    }
}

/**
 * Nominatim reverse geocoding (`/reverse`, jsonv2, addressdetails=1). Reads the `address.road`
 * field, then pedestrian/path names, then the display name. Key-free and account-free.
 */
class NominatimRoadNameSource(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = "https://nominatim.openstreetmap.org/reverse",
) : RoadNameSource {
    override suspend fun roadNameAt(position: GeoPoint): String? = withContext(ioDispatcher) {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("lat", String.format(Locale.US, "%.5f", position.latitude))
            .addQueryParameter("lon", String.format(Locale.US, "%.5f", position.longitude))
            .addQueryParameter("zoom", "18")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("accept-language", "en")
            .build()
        NominatimRoadNameParser.parse(http.get(url))
    }
}

/** Reads a road name from a Nominatim `/reverse` jsonv2 response. */
object NominatimRoadNameParser {
    fun parse(jsonText: String): String? {
        if (!jsonText.trimStart().startsWith("{")) return null
        return runCatching {
            val root = JSONObject(jsonText)
            val address = root.optJSONObject("address")
            firstNonBlank(
                address?.optString("road"),
                address?.optString("pedestrian"),
                address?.optString("path"),
                root.optString("name"),
            )
        }.getOrNull()
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()
}

/**
 * Caches the last resolved road name while the driver stays nearby, and rate-limits requests so
 * GPS fixes and map pans cannot flood the reverse-geocoding service. A failed lookup keeps the
 * last known name, so the pill does not flicker at intersections or in weak coverage.
 */
class NominatimRoadNameRepository(
    private val source: RoadNameSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : RoadNameRepository {
    private val mutex = Mutex()

    @Volatile
    private var cachedName: String? = null

    @Volatile
    private var lastCenter: GeoPoint? = null

    @Volatile
    private var lastFetchAtMillis: Long = 0L

    @Volatile
    private var lastAttemptAtMillis: Long = 0L

    override suspend fun roadNameNear(position: GeoPoint): String? = mutex.withLock {
        val now = clock()
        val anchor = lastCenter
        val fresh = anchor != null &&
            now - lastFetchAtMillis < CACHE_TTL_MILLIS &&
            distanceMiles(anchor, position) * DrivingRoute.METERS_PER_MILE < REUSE_RADIUS_METERS
        if (!fresh && now - lastAttemptAtMillis >= MIN_ATTEMPT_INTERVAL_MILLIS) {
            lastAttemptAtMillis = now
            val fetched = try {
                source.roadNameAt(position)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!fetched.isNullOrBlank()) {
                cachedName = fetched.trim()
                lastCenter = position
                lastFetchAtMillis = clock()
            }
        }
        cachedName
    }

    override fun clear() {
        cachedName = null
        lastCenter = null
        lastFetchAtMillis = 0L
        lastAttemptAtMillis = 0L
    }

    private companion object {
        const val CACHE_TTL_MILLIS = 20_000L
        const val REUSE_RADIUS_METERS = 35.0
        const val MIN_ATTEMPT_INTERVAL_MILLIS = 4_000L
    }
}
