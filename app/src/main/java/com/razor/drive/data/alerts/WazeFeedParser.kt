package com.razor.drive.data.alerts

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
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
            AlertFeed(
                alerts = parseAlerts(root),
                jams = parseJams(root),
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
            val location = parseLocation(item) ?: continue
            val type = item.optText("type")
            val subtype = item.optText("subtype")
            val category = WazeAlertRules.categoryFor(type, subtype) ?: continue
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
            )
        }
        return alerts.distinctBy { it.id }
    }

    private fun parseJams(root: JSONObject): List<TrafficJam> {
        val array = root.optJSONArray("jams") ?: return emptyList()
        val jams = ArrayList<TrafficJam>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val points = parseJamPoints(item) ?: continue
            val level = (
                item.optDoubleOrNull("level") ?: item.optDoubleOrNull("severity") ?: 0.0
            ).toInt().coerceIn(0, 5)
            val uuid = item.optText("uuid").ifEmpty { item.optText("id") }
            val first = points.first()
            val id = uuid.ifEmpty { "waze-jam-$index-${first.latitude}-${first.longitude}" }
            jams += TrafficJam(
                id = id,
                level = level,
                points = points,
                street = item.optText("street").ifEmpty { null },
                reportedAtMillis = item.optLongOrNull("pubMillis"),
            )
        }
        return jams.distinctBy { it.id }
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
}
