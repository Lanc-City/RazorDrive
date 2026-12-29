package com.razor.drive.data.alerts

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.AlertBounds
import com.razor.drive.model.AlertFeed
import java.util.Locale
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Source of Waze live-map feed reports: closures and traffic jam lines. */
interface AlertFeedSource {
    /**
     * Fetches the live-map feed inside [bounds]. [includeAlerts] asks for closure and other reports,
     * [includeTraffic] asks for traffic jam lines. Returns null when the feed cannot be reached.
     */
    suspend fun fetchFeed(bounds: AlertBounds, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed?
}

/**
 * Keyless client for Waze's live-map georss feed.
 *
 * The feed uses an anonymous bounding-box request. Waze may refuse direct requests with HTTP 403;
 * in that case this client returns null and the caller keeps the reports it already has.
 */
class WazeFeedApi(
    private val http: JsonHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) : AlertFeedSource {

    override suspend fun fetchFeed(bounds: AlertBounds, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed? {
        if (!bounds.isValid) return null
        val types = buildList {
            if (includeAlerts) add("alerts")
            if (includeTraffic) add("traffic")
        }
        if (types.isEmpty()) return null
        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("top", format(bounds.north))
            .addQueryParameter("bottom", format(bounds.south))
            .addQueryParameter("left", format(bounds.west))
            .addQueryParameter("right", format(bounds.east))
            .addQueryParameter("env", WazeShardRouter.shardFor(bounds.center))
            .addQueryParameter("types", types.joinToString(","))
            .build()
        return try {
            val body = http.get(url)
            if (!body.trimStart().startsWith("{")) return null
            val feed = WazeFeedParser.parse(body)
            if (includeAlerts) {
                feed.copy(jams = if (includeTraffic) feed.jams else emptyList())
            } else {
                AlertFeed(alerts = emptyList(), jams = if (includeTraffic) feed.jams else emptyList())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun format(value: Double): String = String.format(Locale.US, "%.5f", value)

    companion object {
        const val DEFAULT_BASE_URL = "https://www.waze.com/live-map/api/georss"
    }
}
