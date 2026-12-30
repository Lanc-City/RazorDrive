package com.razor.drive.data.places

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.OpeningHoursDay
import com.razor.drive.model.PlaceOpeningHours
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceType
import com.razor.drive.model.SearchProvider
import com.razor.drive.model.distanceMiles
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray

/**
 * Keyless Google Maps web search. It needs no API key, account, sign-in, cookies, or stored
 * session: every request is independent and carries only the query and a viewport around the
 * search bias.
 *
 * Google answers the `/search?tbm=map` request with a JSON array after an XSSI prefix. Places that
 * arrive with a name and valid coordinates become results. A slow reply fails after
 * [GOOGLE_TIMEOUT_MILLIS], and an HTTP error or unreadable answer gives an error or an empty list,
 * so [PlaceSearchRepository] can fall back to Photon and Nominatim.
 */
class GoogleWebSearchService(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: HttpUrl = BASE_URL.toHttpUrl(),
) : PlaceSearchService {

    override val provider = SearchProvider.GOOGLE

    override suspend fun search(query: String, bias: GeoPoint, limit: Int): List<PlaceResult> =
        withContext(ioDispatcher) {
            val url = googleMapsSearchUrl(baseUrl, query, bias)
            val body = http.get(url, HEADERS, GOOGLE_TIMEOUT_MILLIS)
            // Rank for the typed text before the limit, so a local name match is not cut off by
            // distant Google results that arrived first.
            rankPlaces(GoogleWebSearchParser.parse(body, bias), query, bias).take(limit)
        }

    private companion object {
        const val BASE_URL = "https://www.google.com/search"
        const val GOOGLE_TIMEOUT_MILLIS = 4_000L
        val HEADERS = mapOf(
            "Accept" to "*/*",
            "Accept-Language" to "en-US,en;q=0.9",
            "Referer" to "https://www.google.com/",
        )
    }
}

/**
 * Builds the Google Maps web search URL for [query] around [bias]. The `pb` value is a small
 * Maps viewport payload: search span, center longitude, center latitude, and 20 results per page.
 */
fun googleMapsSearchUrl(baseUrl: HttpUrl, query: String, bias: GeoPoint): HttpUrl {
    val viewport = "!4m12!1m3!1d$SEARCH_SPAN_METERS" +
        "!2d${formatCoordinate(bias.longitude)}" +
        "!3d${formatCoordinate(bias.latitude)}" +
        "!2m3!1f0!2f0!3f0!3m2!1i1024!2i768!4f13.1!7i20!10b1"
    return baseUrl.newBuilder()
        .addQueryParameter("tbm", "map")
        .addQueryParameter("authuser", "0")
        .addQueryParameter("hl", "en")
        .addQueryParameter("gl", "us")
        .addQueryParameter("q", query)
        .addQueryParameter("pb", viewport)
        .build()
}

/** Reads the Google Maps web search JSON reply into places. */
object GoogleWebSearchParser {

    /**
     * Parses a Google Maps search reply for [bias]. Returns an empty list when the body is not the
     * expected JSON array or holds no places with a name and valid coordinates.
     */
    fun parse(body: String, bias: GeoPoint): List<PlaceResult> {
        val root = parseJson(body) ?: return emptyList()
        val entries = root.optJSONArray(0)?.optJSONArray(1) ?: return emptyList()
        val places = ArrayList<PlaceResult>()
        val seen = HashSet<String>()
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONArray(index) ?: continue
            val result = entryToPlace(entry, bias) ?: continue
            if (seen.add(result.id)) places += result
        }
        // Google can put a distant branch above a nearby one. Rank toward the user's bias so
        // local businesses appear first without extra query words.
        return places.sortedBy { it.distanceMiles ?: Double.MAX_VALUE }
    }

    private fun parseJson(body: String): JSONArray? {
        val trimmed = body.trimStart()
        val json = if (trimmed.startsWith(XSSI_PREFIX)) {
            trimmed.substringAfter('\n', "").trimStart()
        } else {
            trimmed
        }
        if (!json.startsWith("[")) return null
        return runCatching { JSONArray(json) }.getOrNull()
    }

    private fun entryToPlace(entry: JSONArray, bias: GeoPoint): PlaceResult? {
        // Every result entry keeps its place details in a nested array. The first entry of a
        // multi-result reply is the query echo and has no place details.
        val details = entry.optJSONArray(PLACE_INDEX) ?: return null
        val name = details.optString(NAME_INDEX).trim().takeIf { it.isNotEmpty() } ?: return null
        val coordinates = details.optJSONArray(COORDINATES_INDEX) ?: return null
        val latitude = coordinates.optDouble(COORDINATES_LAT_INDEX, Double.NaN)
        val longitude = coordinates.optDouble(COORDINATES_LNG_INDEX, Double.NaN)
        if (latitude.isNaN() || longitude.isNaN() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
            return null
        }
        val coordinate = GeoPoint(latitude, longitude)
        val categories = details.optJSONArray(CATEGORIES_INDEX)
        val categoryList = (0 until (categories?.length() ?: 0)).mapNotNull { index ->
            categories?.optString(index)?.trim()?.takeIf { it.isNotEmpty() }
        }
        val fullAddress = cleanAddress(details.optString(ADDRESS_INDEX).trim(), name)
            .ifEmpty { details.optString(ADDRESS_LINE_INDEX).trim() }
        val subtitle = fullAddress.ifEmpty { categoryList.firstOrNull() ?: formatCoordinates(latitude, longitude) }
        val featureId = details.optString(FEATURE_ID_INDEX).trim()
        val placeId = details.optString(PLACE_ID_INDEX).trim()
        val stableId = featureId.ifEmpty { placeId }.ifEmpty { formatCoordinates(latitude, longitude) }
        val reviewBlock = details.optJSONArray(RATING_INDEX)
        val rating = reviewBlock?.optDouble(RATING_VALUE_INDEX, Double.NaN)?.takeIf { it.isFinite() && it in 0.0..5.0 }
        val reviewCount = reviewBlock?.optInt(RATING_COUNT_INDEX, 0)?.takeIf { it > 0 }
        val phone = phoneFrom(details)
        val website = details.optJSONArray(WEBSITE_INDEX)?.optString(0)?.trim().orEmpty()
        return PlaceResult(
            id = "google:$stableId",
            name = name,
            subtitle = subtitle,
            coordinate = coordinate,
            type = googlePlaceType(categoryList),
            distanceMiles = distanceMiles(bias, coordinate),
            fullAddress = fullAddress,
            categoryLabel = categoryList.firstOrNull().orEmpty(),
            rating = rating,
            reviewCount = reviewCount,
            phone = phone,
            website = website,
            openingHours = parseHours(details.optJSONArray(HOURS_INDEX)),
        )
    }

    /** Reads the primary phone number from Google's nested contact block. */
    private fun phoneFrom(details: JSONArray): String {
        val contact = details.optJSONArray(PHONE_INDEX) ?: return ""
        val primary = contact.optJSONArray(0) ?: return ""
        val value = primary.opt(0)
        val text = when (value) {
            is String -> value
            is JSONArray -> value.optString(0)
            else -> ""
        }
        return text.trim()
    }

    /**
     * Reads Google's weekly hours block: seven day entries, each with day name and time strings,
     * plus a current-day status with `Open` or `Closed` and a detail such as `Closes 11 PM`.
     */
    private fun parseHours(block: JSONArray?): PlaceOpeningHours? {
        val week = block?.optJSONArray(0) ?: return null
        val byDay = HashMap<String, String>()
        for (index in 0 until week.length()) {
            val entry = week.optJSONArray(index) ?: continue
            val dayName = entry.optString(0).trim()
            if (dayName.isEmpty()) continue
            val ranges = entry.optJSONArray(3)
            val texts = ArrayList<String>()
            if (ranges != null) {
                for (rangeIndex in 0 until ranges.length()) {
                    val range = ranges.optJSONArray(rangeIndex) ?: continue
                    val text = range.optString(0).trim()
                        .replace('\u202f', ' ')
                    if (text.isNotEmpty()) texts += text
                }
            }
            byDay[dayName.lowercase(Locale.US)] = texts.joinToString(", ").ifEmpty { "Closed" }
        }
        if (byDay.isEmpty()) return null
        val days = DAY_ORDER.map { day ->
            OpeningHoursDay(day, byDay[day.lowercase(Locale.US)] ?: "Closed")
        }
        val current = block.optJSONArray(1)
        val flag = current?.optJSONArray(8)?.optString(0)?.trim().orEmpty()
        val detail = current?.optJSONArray(4)?.optString(0)?.trim().orEmpty()
        val openNow = when {
            flag.equals("Open", ignoreCase = true) -> true
            flag.equals("Closed", ignoreCase = true) -> false
            else -> null
        }
        return PlaceOpeningHours(
            days = days,
            openNow = openNow,
            statusText = detail.takeIf { it.isNotEmpty() },
        )
    }

    private val DAY_ORDER = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /** Drops a leading place name from the full address, so it reads `1451 W Covell Blvd, ...`. */
    private fun cleanAddress(fullAddress: String, name: String): String {
        if (fullAddress.isEmpty()) return ""
        val lowerAddress = fullAddress.lowercase(Locale.US)
        val lowerName = name.lowercase(Locale.US)
        if (!lowerAddress.startsWith(lowerName)) return fullAddress
        val tail = fullAddress.substring(name.length)
        val next = tail.firstOrNull()
        if (next != null && next != ',' && !next.isWhitespace()) return fullAddress
        return tail.trimStart(',', ' ').ifEmpty { fullAddress }
    }

    private fun googlePlaceType(categories: List<String>): PlaceType {
        val text = categories.joinToString(" ").lowercase(Locale.US)
        return when {
            FOOD_WORDS.any { it in text } -> PlaceType.FOOD
            SHOPPING_WORDS.any { it in text } -> PlaceType.SHOPPING
            LODGING_WORDS.any { it in text } -> PlaceType.LODGING
            TRAVEL_WORDS.any { it in text } -> PlaceType.TRAVEL
            PARK_WORDS.any { it in text } -> PlaceType.PARK
            else -> PlaceType.PLACE
        }
    }

    private const val XSSI_PREFIX = ")]}'"
    private const val PLACE_INDEX = 14
    private const val NAME_INDEX = 11
    private const val COORDINATES_INDEX = 9
    private const val COORDINATES_LAT_INDEX = 2
    private const val COORDINATES_LNG_INDEX = 3
    private const val FEATURE_ID_INDEX = 10
    private const val PLACE_ID_INDEX = 78
    private const val CATEGORIES_INDEX = 13
    private const val ADDRESS_INDEX = 18
    private const val ADDRESS_LINE_INDEX = 39
    private const val RATING_INDEX = 4
    private const val RATING_VALUE_INDEX = 7
    private const val RATING_COUNT_INDEX = 8
    private const val WEBSITE_INDEX = 7
    private const val PHONE_INDEX = 178
    private const val HOURS_INDEX = 203

    private val FOOD_WORDS = listOf(
        "restaurant", "cafe", "coffee", "bakery", "bar", "pub", "pizza", "food", "diner", "bistro",
        "brunch", "breakfast", "tea house", "ice cream", "burger", "sandwich", "donut", "bagel", "brewery",
    )
    private val SHOPPING_WORDS = listOf(
        "store", "shop", "market", "mall", "supermarket", "grocery", "pharmacy", "bookstore",
        "book store", "clothing", "hardware", "florist", "jewelry",
    )
    private val LODGING_WORDS = listOf(
        "hotel", "motel", "lodging", "hostel", "inn", "resort", "guest house",
        "bed and breakfast", "campground", "rv park",
    )
    private val TRAVEL_WORDS = listOf(
        "airport", "train station", "subway", "bus station", "transit", "parking", "gas station",
        "car rental", "taxi", "ferry", "truck stop", "rest stop",
    )
    private val PARK_WORDS = listOf(
        "park", "museum", "zoo", "aquarium", "garden", "beach", "hiking", "trail", "playground",
        "stadium", "tourist attraction", "amusement",
    )
}

private const val SEARCH_SPAN_METERS = "10000"

private fun formatCoordinate(value: Double): String =
    String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }

private fun formatCoordinates(latitude: Double, longitude: Double): String =
    String.format(Locale.US, "%.4f, %.4f", latitude, longitude)
