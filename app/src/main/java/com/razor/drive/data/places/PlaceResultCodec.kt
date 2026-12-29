package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceType
import org.json.JSONArray
import org.json.JSONObject

/** Encodes and decodes [PlaceResult] values for DataStore string keys. */
object PlaceResultCodec {

    /** Serializes [place] to a compact JSON object string. */
    fun encode(place: PlaceResult): String = JSONObject().apply {
        put("id", place.id)
        put("name", place.name)
        put("subtitle", place.subtitle)
        put("latitude", place.coordinate.latitude)
        put("longitude", place.coordinate.longitude)
        put("type", place.type.name)
        place.distanceMiles?.let { put("distanceMiles", it) }
    }.toString()

    /** Reads a place written by [encode], or returns null for missing or unreadable text. */
    fun decode(value: String?): PlaceResult? {
        if (value.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(value)
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = json.optString("name").takeIf { it.isNotBlank() } ?: return null
            val latitude = json.optDouble("latitude", Double.NaN)
            val longitude = json.optDouble("longitude", Double.NaN)
            if (latitude.isNaN() || longitude.isNaN() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
                return null
            }
            val type = PlaceType.entries.firstOrNull { it.name == json.optString("type") } ?: PlaceType.PLACE
            val distanceMiles = if (json.has("distanceMiles")) {
                json.optDouble("distanceMiles", Double.NaN).takeIf { !it.isNaN() }
            } else {
                null
            }
            PlaceResult(
                id = id,
                name = name,
                subtitle = json.optString("subtitle"),
                coordinate = GeoPoint(latitude, longitude),
                type = type,
                distanceMiles = distanceMiles,
            )
        }.getOrNull()
    }

    /** Serializes [places] to a JSON array of place strings. */
    fun encodeList(places: List<PlaceResult>): String = JSONArray().apply {
        places.forEach { place -> put(encode(place)) }
    }.toString()

    /** Reads the list written by [encodeList], skipping unreadable entries. */
    fun decodeList(value: String?): List<PlaceResult> {
        if (value.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(value)
            (0 until array.length()).mapNotNull { index -> decode(array.optString(index)) }
        }.getOrDefault(emptyList())
    }
}
