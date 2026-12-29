package com.razor.drive.data.alerts

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.TrafficJam
import java.util.Locale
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
            alerts += RoadAlert(
                id = id,
                category = category,
                location = location,
                roadName = item.optText("street").ifEmpty { item.optText("city") }.ifEmpty { null },
                description = item.optText("reportDescription").ifEmpty { item.optText("description") }.ifEmpty { null },
                reportedAtMillis = item.optLongOrNull("pubMillis"),
            )
        }
        return alerts.distinctBy { it.id }
    }

    private fun parseJams(root: JSONObject): List<TrafficJam> {
        val array = root.optJSONArray("jams") ?: return emptyList()
        val jams = ArrayList<TrafficJam>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val line = item.optJSONArray("line") ?: continue
            val points = ArrayList<GeoPoint>(line.length())
            for (pointIndex in 0 until line.length()) {
                val point = line.optJSONObject(pointIndex) ?: continue
                val longitude = point.optDoubleOrNull("x") ?: point.optDoubleOrNull("lon") ?: point.optDoubleOrNull("longitude")
                val latitude = point.optDoubleOrNull("y") ?: point.optDoubleOrNull("lat") ?: point.optDoubleOrNull("latitude")
                validPoint(latitude, longitude)?.let { points += it }
            }
            if (points.size < 2) continue
            val level = (item.optDoubleOrNull("level")?.toInt() ?: 0).coerceIn(0, 5)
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

    private fun JSONObject.optLongOrNull(key: String): Long? =
        optDoubleOrNull(key)?.toLong()?.takeIf { it > 0L }
}
