package com.razor.drive.data.alerts

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Tolerant parser for the Waze live-map feed JSON (`alerts` and `jams`). Never throws on bad input. */
object WazeFeedParser {

    /** Parses the feed in [jsonText]. Returns an empty feed for bad input. */
    fun parse(jsonText: String): AlertFeed {
        val trimmed = jsonText.trim()
        if (!trimmed.startsWith("{")) return AlertFeed.EMPTY
        return try {
            val root = JSONObject(trimmed)
            val parsedJams = parseJams(root)
            AlertFeed(
                alerts = (parseAlerts(root) + parsedJams.closures).distinctBy { it.id },
                jams = parsedJams.jams,
            )
        } catch (_: Exception) {
            AlertFeed.EMPTY
        }
    }

    private fun parseAlerts(root: JSONObject): List<RoadAlert> {
        val array = root.optJSONArray("alerts") ?: return emptyList()
        val alerts = ArrayList<RoadAlert>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val type = item.optText("type")
            val subtype = item.optText("subtype")
            val category = WazeAlertRules.categoryFor(type, subtype, item.optClosureFlag()) ?: continue
            // A closure report can carry only the closed stretch. Use its first point as the pin.
            val linePoints = if (category == RoadAlertCategory.CLOSURE) parseJamPoints(item) else null
            val location = parseLocation(item) ?: linePoints?.firstOrNull() ?: continue
            val alertSubtype = WazeAlertRules.subtypeFor(type, subtype)
            val closurePoints = linePoints.orEmpty()
            val uuid = item.optText("uuid").ifEmpty { item.optText("id") }
            val id = uuid.ifEmpty {
                "waze-${type.lowercase(Locale.US)}-${location.latitude}-${location.longitude}"
            }
            val street = item.optText("street")
            val city = item.optText("city")
            val crossStreet = item.optText("crossStreet").ifEmpty { item.optText("near") }
            val roadName = street.ifEmpty { city }
            val context = crossStreet.takeIf { it.isNotEmpty() && it != roadName }
                ?: city.takeIf { street.isNotEmpty() && it.isNotEmpty() && it != street }
            val reporter = item.optText("reportedBy").ifEmpty { item.optText("reportBy") }
            alerts += RoadAlert(
                id = id,
                category = category,
                location = location,
                roadName = roadName.ifEmpty { null },
                context = context,
                description = item.optText("reportDescription").ifEmpty { item.optText("description") }.ifEmpty { null },
                reporter = reporter.ifEmpty { null },
                reportedAtMillis = item.optLongOrNull("pubMillis"),
                thumbsUpCount = (item.optDoubleOrNull("nThumbsUp")?.toInt() ?: 0).coerceAtLeast(0),
                subtype = alertSubtype,
                points = closurePoints,
            )
        }
        return alerts.distinctBy { it.id }
    }

    private data class ParsedJams(
        val jams: List<TrafficJam>,
        val closures: List<RoadAlert>,
    )

    private fun parseJams(root: JSONObject): ParsedJams {
        val array = root.optJSONArray("jams") ?: return ParsedJams(emptyList(), emptyList())
        val jams = ArrayList<TrafficJam>(array.length())
        val closures = ArrayList<RoadAlert>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val points = parseJamPoints(item)
            val type = item.optText("type")
            val subtype = item.optText("subtype")
            if (isClosureJam(item, type, subtype)) {
                // Waze sends some road closures in the jam list, often with the closure in
                // causeAlert and the closed stretch in line. Keep it as a closure alert with its
                // polyline so it gets the closure pins, bar, icon, and switch instead of a jam line.
                val cause = item.optJSONObject("causeAlert")
                val location = points?.firstOrNull() ?: parseLocation(item) ?: continue
                val uuid = item.optText("uuid")
                    .ifEmpty { item.optText("id") }
                    .ifEmpty { cause?.optText("uuid").orEmpty() }
                    .ifEmpty { cause?.optText("id").orEmpty() }
                val id = uuid.ifEmpty {
                    "waze-closure-$index-${location.latitude}-${location.longitude}"
                }
                val roadName = item.optText("street")
                    .ifEmpty { cause?.optText("street").orEmpty() }
                    .ifEmpty { item.optText("city") }
                    .ifEmpty { cause?.optText("city").orEmpty() }
                    .ifEmpty { null }
                val description = item.optText("reportDescription")
                    .ifEmpty { item.optText("description") }
                    .ifEmpty { cause?.optText("reportDescription").orEmpty() }
                    .ifEmpty { cause?.optText("description").orEmpty() }
                    .ifEmpty { null }
                val reporter = item.optText("reportedBy")
                    .ifEmpty { item.optText("reportBy") }
                    .ifEmpty { cause?.optText("reportedBy").orEmpty() }
                    .ifEmpty { cause?.optText("reportBy").orEmpty() }
                    .ifEmpty { null }
                val reportedAtMillis = item.optLongOrNull("pubMillis")
                    ?: cause?.optLongOrNull("pubMillis")
                val thumbsUp = item.optDoubleOrNull("nThumbsUp")
                    ?: cause?.optDoubleOrNull("nThumbsUp")
                closures += RoadAlert(
                    id = id,
                    category = RoadAlertCategory.CLOSURE,
                    location = location,
                    roadName = roadName,
                    description = description,
                    reporter = reporter,
                    reportedAtMillis = reportedAtMillis,
                    thumbsUpCount = (thumbsUp?.toInt() ?: 0).coerceAtLeast(0),
                    points = points.orEmpty(),
                )
                continue
            }
            val jamPoints = points ?: continue
            val first = jamPoints.first()
            val uuid = item.optText("uuid").ifEmpty { item.optText("id") }
            val street = item.optText("street").ifEmpty { null }
            val reportedAtMillis = item.optLongOrNull("pubMillis")
            val level = (
                item.optDoubleOrNull("level") ?: item.optDoubleOrNull("severity") ?: 0.0
            ).toInt().coerceIn(0, 5)
            val id = uuid.ifEmpty { "waze-jam-$index-${first.latitude}-${first.longitude}" }
            jams += TrafficJam(
                id = id,
                level = level,
                points = jamPoints,
                street = street,
                reportedAtMillis = reportedAtMillis,
            )
        }
        return ParsedJams(
            jams = jams.distinctBy { it.id },
            closures = closures.distinctBy { it.id },
        )
    }

    /**
     * True when a jam record is a road closure. Waze may put the closure type or flag on the jam
     * itself, in a nested `causeAlert`, in `causeType`, or mark the jam with `blockingAlertUuid`.
     */
    private fun isClosureJam(item: JSONObject, type: String, subtype: String): Boolean {
        if (WazeAlertRules.isRoadClosure(type, subtype, item.optClosureFlag())) return true
        val cause = item.optJSONObject("causeAlert")
        if (cause != null) {
            val causeSubtype = cause.optText("subtype").ifEmpty { cause.optText("subType") }
            return WazeAlertRules.isRoadClosure(cause.optText("type"), causeSubtype, cause.optClosureFlag())
        }
        val causeType = item.optText("causeType")
        val causeSubtype = item.optText("causeSubtype").ifEmpty { item.optText("causeSubType") }
        if (causeType.isNotEmpty() || causeSubtype.isNotEmpty()) {
            return WazeAlertRules.isRoadClosure(causeType, causeSubtype)
        }
        return item.optText("blockingAlertUuid").isNotEmpty()
    }

    /** True when an alert or jam object carries an explicit closure flag. */
    private fun JSONObject.optClosureFlag(): Boolean = CLOSURE_FLAG_KEYS.any { key ->
        if (!has(key) || isNull(key)) return@any false
        when (val value = opt(key)) {
            is Boolean -> value
            is Number -> value.toDouble() != 0.0
            is JSONObject -> true
            is String -> value.trim().uppercase(Locale.US) in TRUE_FLAG_VALUES
            else -> false
        }
    }

    /**
     * Reads jam line points from `line`, `polyline`, `path`, or `points`, or from `segments` where
     * each segment is a point array or an object with one of those path keys. Point objects use
     * x/y or lon/lat, and point arrays use [longitude, latitude]. Returns null with fewer than two
     * points.
     */
    private fun parseJamPoints(item: JSONObject): List<GeoPoint>? {
        for (key in JAM_PATH_KEYS) {
            val array = item.optJSONArray(key) ?: continue
            val points = ArrayList<GeoPoint>()
            collectJamPoints(array, points)
            if (points.size >= 2) return points
        }
        val segments = item.optJSONArray("segments") ?: return null
        val points = ArrayList<GeoPoint>()
        for (index in 0 until segments.length()) {
            val segment = segments.optJSONObject(index)
            if (segment != null) {
                for (key in JAM_PATH_KEYS) {
                    segment.optJSONArray(key)?.let { collectJamPoints(it, points) }
                }
            } else {
                segments.optJSONArray(index)?.let { collectJamPoints(it, points) }
            }
        }
        return points.takeIf { it.size >= 2 }
    }

    /** Adds points from [array] in order, skipping bad points and consecutive duplicates. */
    private fun collectJamPoints(array: JSONArray, out: MutableList<GeoPoint>) {
        for (index in 0 until array.length()) {
            val point = when (val element = array.opt(index)) {
                is JSONObject -> parseLocation(element)
                is JSONArray -> validPoint(
                    latitude = element.optDoubleOrNull(1),
                    longitude = element.optDoubleOrNull(0),
                )
                else -> null
            } ?: continue
            if (out.lastOrNull() != point) out += point
        }
    }

    private fun parseLocation(item: JSONObject): GeoPoint? {
        val nested = item.optJSONObject("location")
        if (nested != null) {
            val longitude = nested.optDoubleOrNull("x") ?: nested.optDoubleOrNull("lon") ?: nested.optDoubleOrNull("longitude")
            val latitude = nested.optDoubleOrNull("y") ?: nested.optDoubleOrNull("lat") ?: nested.optDoubleOrNull("latitude")
            validPoint(latitude, longitude)?.let { return it }
        }
        val latitude = item.optDoubleOrNull("lat") ?: item.optDoubleOrNull("latitude") ?: item.optDoubleOrNull("y")
        val longitude = item.optDoubleOrNull("lon") ?: item.optDoubleOrNull("lng") ?: item.optDoubleOrNull("longitude") ?: item.optDoubleOrNull("x")
        return validPoint(latitude, longitude)
    }

    private fun validPoint(latitude: Double?, longitude: Double?): GeoPoint? =
        if (latitude != null && longitude != null && latitude in -90.0..90.0 && longitude in -180.0..180.0) {
            GeoPoint(latitude = latitude, longitude = longitude)
        } else {
            null
        }

    private fun JSONObject.optText(key: String): String = if (isNull(key)) "" else optString(key).trim()

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key, Double.NaN).takeIf { it.isFinite() }

    private fun JSONArray.optDoubleOrNull(index: Int): Double? =
        if (index < 0 || index >= length() || isNull(index)) null
        else optDouble(index, Double.NaN).takeIf { it.isFinite() }

    private fun JSONObject.optLongOrNull(key: String): Long? =
        optDoubleOrNull(key)?.toLong()?.takeIf { it > 0L }

    private val JAM_PATH_KEYS = listOf("line", "polyline", "path", "points")
    private val CLOSURE_FLAG_KEYS = listOf(
        "roadClosure",
        "road_closed",
        "roadClosed",
        "isRoadClosure",
        "isRoadClosed",
        "isClosure",
        "closure",
        "closed",
        "isClosed",
        "blocked",
        "isBlocked",
    )
    private val TRUE_FLAG_VALUES = setOf("TRUE", "T", "1", "YES", "Y", "CLOSURE", "CLOSED", "ROAD_CLOSED", "BLOCKED")
}
