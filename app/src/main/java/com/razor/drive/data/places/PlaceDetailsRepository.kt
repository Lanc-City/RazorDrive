package com.razor.drive.data.places

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.OpeningHoursDay
import com.razor.drive.model.PlaceOpeningHours
import com.razor.drive.model.PlaceResult
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Loads extra place details, such as phone, website, and opening hours, when a provider has them. */
interface PlaceDetailsRepository {
    /** True when [place] can gain more details from a details request. */
    fun needsDetails(place: PlaceResult): Boolean

    /** Returns [place] with any extra details filled in. Never throws for missing details. */
    suspend fun enrich(place: PlaceResult): PlaceResult

    companion object {
        /** Repository used when no details source is configured. */
        val None: PlaceDetailsRepository = object : PlaceDetailsRepository {
            override fun needsDetails(place: PlaceResult): Boolean = false

            override suspend fun enrich(place: PlaceResult): PlaceResult = place
        }
    }
}

/**
 * Loads OpenStreetMap place tags through the public Nominatim lookup endpoint.
 *
 * Photon results carry an OSM reference but no hours or phone. When such a place is opened, this
 * repository asks Nominatim for its extra tags (`opening_hours`, `phone`, `website`) and merges
 * them into the place. A failed or empty reply leaves the basic place unchanged, so the details
 * sheet still works and hides the missing sections.
 */
class OsmPlaceDetailsRepository(
    private val http: JsonHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) : PlaceDetailsRepository {

    override fun needsDetails(place: PlaceResult): Boolean =
        place.osmRef.isNotBlank() && (
            place.phone.isBlank() ||
                place.website.isBlank() ||
                place.fullAddress.isBlank() ||
                place.openingHours == null
            )

    override suspend fun enrich(place: PlaceResult): PlaceResult = withContext(ioDispatcher) {
        if (!needsDetails(place)) return@withContext place
        try {
            val url = baseUrl.toHttpUrl().newBuilder()
                .addQueryParameter("osm_ids", place.osmRef)
                .addQueryParameter("format", "jsonv2")
                .addQueryParameter("addressdetails", "1")
                .addQueryParameter("extratags", "1")
                .addQueryParameter("accept-language", "en")
                .build()
            val body = http.get(url)
            val items = JSONArray(body)
            val item = items.optJSONObject(0) ?: return@withContext place
            applyLookup(place, item)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            place
        }
    }

    private fun applyLookup(place: PlaceResult, item: JSONObject): PlaceResult {
        val tags = item.optJSONObject("extratags") ?: JSONObject()
        val phone = firstFilled(tags, "phone", "contact:phone")
        val website = firstFilled(tags, "website", "contact:website")
        val rawHours = firstFilled(tags, "opening_hours")
        val hours = if (place.openingHours == null && rawHours.isNotEmpty()) {
            parseOsmOpeningHours(rawHours, now())
        } else {
            null
        }
        val address = place.fullAddress.ifBlank { fullAddressFromLookup(item, place.name) }
        return place.copy(
            fullAddress = address,
            phone = place.phone.ifBlank { phone },
            website = place.website.ifBlank { website },
            openingHours = place.openingHours ?: hours,
        )
    }

    private fun fullAddressFromLookup(item: JSONObject, name: String): String {
        val address = item.optJSONObject("address")
        val parts = if (address != null) {
            listOf(
                listOf(address.optString("house_number"), address.optString("road"))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" "),
                address.optString("city").ifBlank { address.optString("town") }.ifBlank { address.optString("village") },
                address.optString("state"),
                address.optString("postcode"),
            )
        } else {
            item.optString("display_name").split(',').map { it.trim() }
        }
        return parts.map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.US) }
            .joinToString(", ")
    }

    private fun firstFilled(tags: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = tags.optString(key).trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://nominatim.openstreetmap.org/lookup"
    }
}

/**
 * Parses a simple OpenStreetMap `opening_hours` value into seven day rows.
 *
 * Supported forms include `24/7`, day lists and ranges such as `Mo-Fr` or `Mo,We,Fr`, and time
 * ranges such as `09:00-17:00` or `07:00-12:00,13:00-18:00`. Rules for public holidays and
 * unsupported syntax are skipped. Returns null when nothing usable can be read, so the opening
 * hours section stays hidden.
 */
fun parseOsmOpeningHours(raw: String, now: LocalDateTime = LocalDateTime.now()): PlaceOpeningHours? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val intervals: List<MutableList<IntRange>> = List(7) { mutableListOf() }
    if (text == "24/7") {
        for (day in 0..6) intervals[day] += 0..MINUTES_PER_DAY
        return buildOpeningHours(intervals, now)
    }
    var parsedAnyRule = false
    for (rule in text.split(';')) {
        val trimmed = rule.trim()
        if (trimmed.isEmpty()) continue
        val match = Regex("""^([A-Za-z,\-\s]+?)\s+(\d|24/7|off|closed)(.*)$""").find(trimmed) ?: continue
        val dayPart = match.groupValues[1].trim()
        val days = parseOsmDays(dayPart)
        if (days.isEmpty()) continue
        val timePart = (match.groupValues[2] + match.groupValues[3]).trim()
        val ranges = parseOsmTimeRanges(timePart)
        if (ranges == null) continue
        parsedAnyRule = true
        for (day in days) intervals[day] += ranges
    }
    if (!parsedAnyRule) return null
    return buildOpeningHours(intervals, now)
}

private const val MINUTES_PER_DAY = 24 * 60
private val DAY_NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
private val DAY_ALIASES = mapOf(
    "mo" to 0, "tu" to 1, "we" to 2, "th" to 3, "fr" to 4, "sa" to 5, "su" to 6,
)
private val DAY_INDEX = mapOf(
    DayOfWeek.MONDAY to 0,
    DayOfWeek.TUESDAY to 1,
    DayOfWeek.WEDNESDAY to 2,
    DayOfWeek.THURSDAY to 3,
    DayOfWeek.FRIDAY to 4,
    DayOfWeek.SATURDAY to 5,
    DayOfWeek.SUNDAY to 6,
)

private fun parseOsmDays(dayPart: String): List<Int> {
    val days = sortedSetOf<Int>()
    for (part in dayPart.split(',')) {
        val token = part.trim()
        if (token.isEmpty()) continue
        val range = token.split('-').map { it.trim() }.filter { it.isNotEmpty() }
        when {
            range.size == 2 -> {
                val start = DAY_ALIASES[range[0].take(2).lowercase(Locale.US)] ?: return emptyList()
                val end = DAY_ALIASES[range[1].take(2).lowercase(Locale.US)] ?: return emptyList()
                var day = start
                var guard = 0
                while (guard < 7) {
                    days += day
                    if (day == end) break
                    day = (day + 1) % 7
                    guard++
                }
            }
            range.size == 1 -> {
                val day = DAY_ALIASES[range[0].take(2).lowercase(Locale.US)] ?: return emptyList()
                days += day
            }
        }
    }
    return days.toList()
}

private fun parseOsmTimeRanges(timePart: String): List<IntRange>? {
    val lower = timePart.lowercase(Locale.US)
    if (lower == "off" || lower == "closed") return emptyList()
    if (lower == "24/7") return listOf(0..MINUTES_PER_DAY)
    val ranges = ArrayList<IntRange>()
    for (part in timePart.split(',')) {
        val bounds = part.trim().split('-')
        if (bounds.size != 2) return null
        val open = parseOsmTime(bounds[0].trim()) ?: return null
        val close = parseOsmTime(bounds[1].trim()) ?: return null
        if (open == close) continue
        if (open < close) {
            ranges += open until close
        } else {
            // Overnight range, for example 18:00-02:00.
            ranges += open until MINUTES_PER_DAY
            ranges += 0 until close
        }
    }
    return ranges
}

private fun parseOsmTime(value: String): Int? {
    val parts = value.split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..24 || minute !in 0..59) return null
    val total = hour * 60 + minute
    return if (total in 0..MINUTES_PER_DAY) total else null
}

private fun buildOpeningHours(intervals: List<List<IntRange>>, now: LocalDateTime): PlaceOpeningHours {
    val days = DAY_NAMES.mapIndexed { index, day ->
        val ranges = intervals[index]
        OpeningHoursDay(day, formatRanges(ranges))
    }
    val minuteOfDay = now.toLocalTime().let { it.hour * 60 + it.minute }
    val today = DAY_INDEX[now.dayOfWeek] ?: 0
    val openNow = isOpenAt(intervals, today, minuteOfDay)
    return PlaceOpeningHours(days = days, openNow = openNow)
}

private fun isOpenAt(intervals: List<List<IntRange>>, day: Int, minuteOfDay: Int): Boolean {
    if (intervals[day].any { minuteOfDay in it.first..(if (it.last == MINUTES_PER_DAY) MINUTES_PER_DAY else it.last) }) {
        return true
    }
    // Check the previous day's overnight tail (for example 18:00-02:00).
    val previous = (day + 6) % 7
    val previousMinutes = minuteOfDay + MINUTES_PER_DAY
    return intervals[previous].any { interval ->
        interval.last == MINUTES_PER_DAY && previousMinutes - MINUTES_PER_DAY in interval.first..interval.last
    }
}

private fun formatRanges(ranges: List<IntRange>): String {
    if (ranges.isEmpty()) return "Closed"
    if (ranges.any { it.first == 0 && it.last == MINUTES_PER_DAY }) return "Open 24 hours"
    return ranges.joinToString(", ") { range ->
        // Ranges are stored as open until close, so the last open minute is close - 1.
        "${formatOsmTime(range.first)} – ${formatOsmTime(range.last + 1)}"
    }
}

private fun formatOsmTime(totalMinutes: Int): String {
    val minutes = totalMinutes.coerceIn(0, MINUTES_PER_DAY)
    val hour24 = (minutes / 60) % 24
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    val minute = minutes % 60
    val suffix = if ((minutes / 60) >= 12 && (minutes / 60) < 24) "PM" else "AM"
    return if (minute == 0) "$hour12 $suffix" else "$hour12:${minute.toString().padStart(2, '0')} $suffix"
}

/** Local time-of-day helper used by tests and open-now checks. */
internal fun minutesOfDay(time: LocalTime): Int = time.hour * 60 + time.minute
