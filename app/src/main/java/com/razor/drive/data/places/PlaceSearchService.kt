package com.razor.drive.data.places

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.SearchProvider
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A key-free place search provider. */
interface PlaceSearchService {
    val provider: SearchProvider

    /**
     * Returns up to [limit] places for [query], biased to [bias].
     * Throws on network or response format errors.
     */
    suspend fun search(query: String, bias: GeoPoint, limit: Int = DEFAULT_LIMIT): List<PlaceResult>

    companion object {
        const val DEFAULT_LIMIT = 8
    }
}

/**
 * Photon autocomplete search (photon.komoot.io). No API key needed.
 * Results are biased toward the given map center.
 */
class PhotonPlaceSearchService(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = "https://photon.komoot.io/api/",
) : PlaceSearchService {

    override val provider = SearchProvider.PHOTON

    override suspend fun search(query: String, bias: GeoPoint, limit: Int): List<PlaceResult> =
        withContext(ioDispatcher) {
            val url = baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("lat", formatCoordinate(bias.latitude))
                .addQueryParameter("lon", formatCoordinate(bias.longitude))
                .addQueryParameter("lang", "en")
                .build()
            PhotonResponseParser.parse(http.get(url), bias)
        }

    private fun formatCoordinate(value: Double): String = String.format(Locale.US, "%.5f", value)
}

/**
 * Nominatim search (nominatim.openstreetmap.org). No API key needed.
 * Used as the fallback provider. A view box around the map center biases results to the map view.
 */
class NominatimPlaceSearchService(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = "https://nominatim.openstreetmap.org/search",
) : PlaceSearchService {

    override val provider = SearchProvider.NOMINATIM

    override suspend fun search(query: String, bias: GeoPoint, limit: Int): List<PlaceResult> =
        withContext(ioDispatcher) {
            val url = baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("format", "jsonv2")
                .addQueryParameter("addressdetails", "1")
                .addQueryParameter("extratags", "1")
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("accept-language", "en")
                .addQueryParameter("lat", formatCoordinate(bias.latitude))
                .addQueryParameter("lon", formatCoordinate(bias.longitude))
                .addQueryParameter("viewbox", viewboxAround(bias))
                .addQueryParameter("bounded", "0")
                .build()
            NominatimResponseParser.parse(http.get(url), bias)
        }

    private fun viewboxAround(bias: GeoPoint): String {
        val left = (bias.longitude - VIEWBOX_DEGREES).coerceAtLeast(-180.0)
        val right = (bias.longitude + VIEWBOX_DEGREES).coerceAtMost(180.0)
        val top = (bias.latitude + VIEWBOX_DEGREES).coerceAtMost(90.0)
        val bottom = (bias.latitude - VIEWBOX_DEGREES).coerceAtLeast(-90.0)
        return listOf(left, top, right, bottom).joinToString(",") { formatCoordinate(it) }
    }

    private fun formatCoordinate(value: Double): String = String.format(Locale.US, "%.5f", value)

    private companion object {
        const val VIEWBOX_DEGREES = 2.0
    }
}
