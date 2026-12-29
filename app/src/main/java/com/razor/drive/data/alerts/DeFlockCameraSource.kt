package com.razor.drive.data.alerts

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** Fetches DeFlock license plate reader cameras from OpenStreetMap through Overpass. */
interface DeFlockCameraSource {
    /** Cameras within [radiusMeters] of [center], or null when every Overpass server fails. */
    suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<DeFlockCamera>?
}

/**
 * Account-free DeFlock camera source. DeFlock maps license plate readers in OpenStreetMap with
 * `surveillance:type=ALPR`. One keyless Overpass query fetches the nodes; the public mirrors are
 * tried in order until one answers with JSON. No account, token, or device identifier is used.
 */
class OverpassDeFlockCameraSource(
    private val http: JsonHttpClient,
    private val endpoints: List<String> = DEFAULT_ENDPOINTS,
) : DeFlockCameraSource {

    override suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<DeFlockCamera>? {
        val query = overpassAroundQuery(center, radiusMeters)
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
                // Try the next mirror.
                continue
            }
            if (!body.trimStart().startsWith("{")) continue
            return OverpassDeFlockParser.parse(body)
        }
        return null
    }

    companion object {
        /** Public Overpass mirrors, tried in order. */
        val DEFAULT_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
        )
    }
}

/** Builds the Overpass query for license plate reader nodes around [center]. */
fun overpassAroundQuery(center: GeoPoint, radiusMeters: Int): String =
    "[out:json][timeout:25];" +
        "(node[\"surveillance:type\"=\"ALPR\"](around:$radiusMeters,${center.latitude},${center.longitude});" +
        "node[\"surveillance\"=\"ALPR\"](around:$radiusMeters,${center.latitude},${center.longitude});" +
        ");out body;"

/** Parses an Overpass JSON response into DeFlock cameras. */
object OverpassDeFlockParser {

    /**
     * Reads the `elements` array of an Overpass response. Keeps valid nodes tagged as ALPR and
     * returns an empty list for anything else.
     */
    fun parse(jsonText: String): List<DeFlockCamera> {
        if (!jsonText.trimStart().startsWith("{")) return emptyList()
        return runCatching {
            val root = JSONObject(jsonText)
            val elements = root.optJSONArray("elements") ?: return emptyList()
            val cameras = ArrayList<DeFlockCamera>()
            for (index in 0 until elements.length()) {
                val element = elements.optJSONObject(index) ?: continue
                val tags = element.optJSONObject("tags") ?: continue
                if (!isLicensePlateReader(tags)) continue
                val lat = element.optDouble("lat", Double.NaN)
                val lon = element.optDouble("lon", Double.NaN)
                if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                val osmId = element.optLong("id", Long.MIN_VALUE)
                if (osmId == Long.MIN_VALUE) continue
                val operatorName = tags.optString("operator").trim().ifEmpty {
                    tags.optString("manufacturer").trim()
                }.takeIf { it.isNotEmpty() }
                cameras += DeFlockCamera(
                    id = "deflock_$osmId",
                    location = GeoPoint(lat, lon),
                    operatorName = operatorName,
                )
            }
            cameras.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    private fun isLicensePlateReader(tags: JSONObject): Boolean {
        val type = tags.optString("surveillance:type").trim()
        val main = tags.optString("surveillance").trim()
        return type.equals("ALPR", ignoreCase = true) || main.equals("ALPR", ignoreCase = true)
    }
}
