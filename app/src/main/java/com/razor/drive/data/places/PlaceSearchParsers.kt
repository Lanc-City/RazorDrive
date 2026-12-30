package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceType
import com.razor.drive.model.distanceMiles
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private const val SUBTITLE_PART_LIMIT = 3

/**
 * Maps OpenStreetMap tags to a result row icon category.
 *
 * @param category OSM key, such as `amenity` or `shop`.
 * @param type OSM value, such as `cafe` or `hotel`.
 */
internal fun placeTypeFor(category: String, type: String): PlaceType {
    val key = category.lowercase(Locale.US)
    val value = type.lowercase(Locale.US)
    return when (key) {
        "amenity", "craft", "catering" -> when (value) {
            "restaurant", "cafe", "fast_food", "food_court", "bar", "pub", "biergarten", "ice_cream",
            "bakery", "canteen", "ice_cream_shop" -> PlaceType.FOOD
            "fuel", "charging_station", "parking", "car_rental", "car_sharing", "car_wash", "bus_station",
            "taxi", "ferry_terminal", "bicycle_rental" -> PlaceType.TRAVEL
            else -> PlaceType.PLACE
        }
        "shop" -> when (value) {
            "bakery", "confectionery", "pastry", "coffee", "tea", "deli", "greengrocer", "butcher",
            "seafood", "cheese", "wine", "alcohol", "beverages" -> PlaceType.FOOD
            else -> PlaceType.SHOPPING
        }
        "tourism" -> when (value) {
            "hotel", "motel", "hostel", "guest_house", "apartment", "chalet", "resort", "camp_site",
            "caravan_site" -> PlaceType.LODGING
            "attraction", "viewpoint", "zoo", "theme_park", "aquarium" -> PlaceType.PARK
            else -> PlaceType.PLACE
        }
        "leisure" -> when (value) {
            "park", "garden", "playground", "pitch", "nature_reserve", "stadium", "sports_centre",
            "golf_course", "fitness_centre" -> PlaceType.PARK
            else -> PlaceType.PLACE
        }
        "railway", "aeroway" -> PlaceType.TRAVEL
        "highway" -> if (value == "bus_stop" || value == "rest_area" || value == "services") {
            PlaceType.TRAVEL
        } else {
            PlaceType.PLACE
        }
        "landuse" -> if (value == "forest" || value == "meadow" || value == "recreation_ground" || value == "village_green" || value == "grass") {
            PlaceType.PARK
        } else {
            PlaceType.PLACE
        }
        else -> PlaceType.PLACE
    }
}

/** Joins address parts into a short subtitle, skipping blanks and parts that repeat the place name. */
private fun subtitleFrom(parts: List<String>, name: String, limit: Int = SUBTITLE_PART_LIMIT): String =
    parts.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
        .distinctBy { it.lowercase(Locale.US) }
        .take(limit)
        .joinToString(", ")

/** Parses a Photon `/api/` GeoJSON FeatureCollection response. */
object PhotonResponseParser {

    fun parse(body: String, bias: GeoPoint): List<PlaceResult> {
        val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
        val places = ArrayList<PlaceResult>(features.length())
        for (index in 0 until features.length()) {
            val feature = features.optJSONObject(index) ?: continue
            places += parseFeature(feature, bias) ?: continue
        }
        return places
    }

    private fun parseFeature(feature: JSONObject, bias: GeoPoint): PlaceResult? {
        val coordinates = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
        val longitude = coordinates.optDouble(0, Double.NaN)
        val latitude = coordinates.optDouble(1, Double.NaN)
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null

        val properties = feature.optJSONObject("properties") ?: JSONObject()
        val street = listOf(properties.text("housenumber"), properties.text("street"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        val locality = properties.text("locality")
        val city = properties.text("city")
        val state = properties.text("state")
        val country = properties.text("country")
        val name = properties.text("name")
            .ifEmpty { street }
            .ifEmpty { city }
            .ifEmpty { locality }
            .ifEmpty { state }
            .ifEmpty { country }
        if (name.isEmpty()) return null

        val coordinate = GeoPoint(latitude = latitude, longitude = longitude)
        val osmId = properties.text("osm_id")
        val osmType = properties.text("osm_type").uppercase(Locale.US)
        val protoId = listOf("photon", osmType, osmId)
            .filter { it.isNotEmpty() }
            .joinToString(":")
        val postcode = properties.text("postcode")
        val fullAddress = subtitleFrom(listOf(street, locality, city, state, postcode, country), name, limit = 8)
        return PlaceResult(
            id = if (protoId == "photon") "photon:$latitude,$longitude" else protoId,
            name = name,
            subtitle = subtitleFrom(listOf(street, locality, city, state, country), name),
            coordinate = coordinate,
            type = placeTypeFor(properties.text("osm_key"), properties.text("osm_value")),
            distanceMiles = distanceMiles(bias, coordinate),
            fullAddress = fullAddress,
            osmRef = if (osmType.isNotEmpty() && osmId.isNotEmpty()) "$osmType$osmId" else "",
        )
    }
}

/** Parses a Nominatim `/search` response in `jsonv2` format with `addressdetails=1`. */
object NominatimResponseParser {

    fun parse(body: String, bias: GeoPoint): List<PlaceResult> {
        val results = JSONArray(body)
        val places = ArrayList<PlaceResult>(results.length())
        for (index in 0 until results.length()) {
            val item = results.optJSONObject(index) ?: continue
            places += parseItem(item, bias) ?: continue
        }
        return places
    }

    private fun parseItem(item: JSONObject, bias: GeoPoint): PlaceResult? {
        val latitude = item.optString("lat").toDoubleOrNull() ?: return null
        val longitude = item.optString("lon").toDoubleOrNull() ?: return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null

        val displayName = item.optString("display_name").trim()
        val address = item.optJSONObject("address")
        val name = item.optString("name").trim()
            .ifEmpty { address?.optString("amenity").orEmpty().trim() }
            .ifEmpty { displayName.substringBefore(',').trim() }
        if (name.isEmpty()) return null

        val street = listOf(
            address?.optString("house_number").orEmpty().trim(),
            address?.optString("road").orEmpty().trim(),
        ).filter { it.isNotEmpty() }.joinToString(" ")
        val area = firstFilled(address, "neighbourhood", "suburb", "quarter", "city_district")
        val city = firstFilled(address, "city", "town", "village", "municipality", "hamlet")
        val state = address?.optString("state").orEmpty().trim()
        val country = address?.optString("country").orEmpty().trim()

        val parts = if (address != null) {
            listOf(street, area, city, state, country)
        } else {
            displayName.split(',').drop(1).map { it.trim() }
        }
        val coordinate = GeoPoint(latitude = latitude, longitude = longitude)
        val placeId = item.optString("place_id").trim()
        val extraTags = item.optJSONObject("extratags")
        val rawOsmType = item.optString("osm_type").trim().lowercase(Locale.US)
        val osmType = when (rawOsmType.firstOrNull()) {
            'n' -> "N"
            'w' -> "W"
            'r' -> "R"
            else -> ""
        }
        val osmId = item.optString("osm_id").trim()
        val phone = extraTags?.text("phone").orEmpty().ifEmpty { extraTags?.text("contact:phone").orEmpty() }
        val website = extraTags?.text("website").orEmpty().ifEmpty { extraTags?.text("contact:website").orEmpty() }
        val rawHours = extraTags?.text("opening_hours").orEmpty()
        return PlaceResult(
            id = if (placeId.isEmpty()) "nominatim:$latitude,$longitude" else "nominatim:$placeId",
            name = name,
            subtitle = subtitleFrom(parts, name),
            coordinate = coordinate,
            type = placeTypeFor(item.optString("category"), item.optString("type")),
            distanceMiles = distanceMiles(bias, coordinate),
            fullAddress = subtitleFrom(displayName.split(',').map { it.trim() }, name, limit = 10)
                .ifEmpty { subtitleFrom(parts, name, limit = 10) },
            categoryLabel = item.optString("type").trim().replace('_', ' '),
            phone = phone,
            website = website,
            openingHours = if (rawHours.isNotEmpty()) parseOsmOpeningHours(rawHours) else null,
            osmRef = if (osmType.isNotEmpty() && osmId.isNotEmpty()) "$osmType$osmId" else "",
        )
    }

    private fun firstFilled(json: JSONObject?, vararg keys: String): String {
        if (json == null) return ""
        for (key in keys) {
            val value = json.optString(key).trim()
            if (value.isNotEmpty()) return value
        }
        return ""
    }
}

private fun JSONObject.text(key: String): String = optString(key).trim()
