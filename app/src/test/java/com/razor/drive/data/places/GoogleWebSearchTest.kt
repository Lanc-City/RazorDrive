package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceType
import com.razor.drive.model.SearchProvider
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GoogleWebSearchTest {

    private val bias = GeoPoint(latitude = 37.7749, longitude = -122.4194)

    @Test
    fun parse_readsNameAddressCoordinatesAndType() {
        val places = GoogleWebSearchParser.parse(reply(queryEcho(), placeEntry()), bias)

        assertEquals(1, places.size)
        val place = places.single()
        assertEquals("Blue Bottle Coffee", place.name)
        assertEquals("66 Mint St, San Francisco, CA 94103", place.subtitle)
        assertEquals(37.7955, place.coordinate.latitude, 1e-6)
        assertEquals(-122.4019, place.coordinate.longitude, 1e-6)
        assertEquals(PlaceType.FOOD, place.type)
        assertEquals("google:0x8085809c7f2a4b3d:0x1a2b3c4d5e6f7a8b", place.id)
        assertTrue((place.distanceMiles ?: 0.0) > 0.0)
    }

    @Test
    fun parse_readsSingleEntryReplyWithoutQueryEcho() {
        val places = GoogleWebSearchParser.parse(reply(placeEntry(name = "Eiffel Tower")), bias)

        assertEquals(1, places.size)
        assertEquals("Eiffel Tower", places.single().name)
    }

    @Test
    fun parse_keepsAddressWhenItDoesNotStartWithName() {
        val places = GoogleWebSearchParser.parse(
            reply(
                placeEntry(
                    name = "Blue Bottle",
                    address = "66 Mint St, San Francisco, CA 94103",
                ),
            ),
            bias,
        )

        assertEquals("66 Mint St, San Francisco, CA 94103", places.single().subtitle)
    }

    @Test
    fun parse_nameWithCommas_keepsAddressSuffix() {
        val places = GoogleWebSearchParser.parse(
            reply(
                placeEntry(
                    name = "Cafe Suspiro - coffee, records, and books!",
                    address = "Cafe Suspiro - coffee, records, and books!, 1246 Folsom St, San Francisco, CA 94103",
                ),
            ),
            bias,
        )

        assertEquals("1246 Folsom St, San Francisco, CA 94103", places.single().subtitle)
    }

    @Test
    fun parse_skipsPlacesWithoutNameOrValidCoordinates() {
        val places = GoogleWebSearchParser.parse(
            reply(
                queryEcho(),
                placeEntry(name = null),
                placeEntry(name = "Far Away", latitude = 120.0, longitude = 10.0),
                placeEntry(name = "No Coordinates", latitude = null, longitude = null),
                placeEntry(name = "Kept", featureId = "0x1:0x2"),
            ),
            bias,
        )

        assertEquals(listOf("Kept"), places.map { it.name })
    }

    @Test
    fun parse_deduplicatesResultsByFeatureId() {
        val places = GoogleWebSearchParser.parse(
            reply(
                placeEntry(name = "First", featureId = "0xabc:0xdef"),
                placeEntry(name = "Second", featureId = "0xabc:0xdef"),
            ),
            bias,
        )

        assertEquals(listOf("First"), places.map { it.name })
    }

    @Test
    fun parse_returnsEmptyForUnreadableOrEmptyReplies() {
        assertTrue(GoogleWebSearchParser.parse("", bias).isEmpty())
        assertTrue(GoogleWebSearchParser.parse("<html>blocked</html>", bias).isEmpty())
        assertTrue(GoogleWebSearchParser.parse(")]}'\n[[\"nowhere\",[[]]]]", bias).isEmpty())
    }

    @Test
    fun parse_mapsGoogleCategoriesToPlaceTypes() {
        val places = GoogleWebSearchParser.parse(
            reply(
                placeEntry(name = "Cafe", categories = listOf("Coffee shop"), featureId = "0x1:0x1"),
                placeEntry(name = "Shop", categories = listOf("Electronics store"), featureId = "0x1:0x2"),
                placeEntry(name = "Hotel", categories = listOf("Hotel"), featureId = "0x1:0x3"),
                placeEntry(name = "Airport", categories = listOf("International airport"), featureId = "0x1:0x4"),
                placeEntry(name = "Park", categories = listOf("City park"), featureId = "0x1:0x5"),
                placeEntry(name = "Other", categories = listOf("Local business"), featureId = "0x1:0x6"),
            ),
            bias,
        )

        val types = places.associate { it.name to it.type }
        assertEquals(PlaceType.FOOD, types["Cafe"])
        assertEquals(PlaceType.SHOPPING, types["Shop"])
        assertEquals(PlaceType.LODGING, types["Hotel"])
        assertEquals(PlaceType.TRAVEL, types["Airport"])
        assertEquals(PlaceType.PARK, types["Park"])
        assertEquals(PlaceType.PLACE, types["Other"])
    }

    @Test
    fun parse_readsRatingCategoryAddressPhoneWebsiteAndHours() {
        val places = GoogleWebSearchParser.parse(
            reply(
                detailedEntry(
                    name = "Menasha Packaging",
                    latitude = 39.9626,
                    longitude = -76.7277,
                ),
            ),
            GeoPoint(39.9626, -76.7277),
        )

        val place = places.single()
        assertEquals("Menasha Packaging", place.name)
        assertEquals("100 Industrial Road, York, PA 17401", place.fullAddress)
        assertEquals("Manufacturer", place.categoryLabel)
        assertEquals(4.4, place.rating!!, 1e-6)
        assertEquals(87, place.reviewCount)
        assertEquals("+1 717-555-0100", place.phone)
        assertEquals("https://example.com", place.website)
        assertTrue(place.distanceMiles!! < 0.1)
        val hours = place.openingHours!!
        assertEquals(7, hours.days.size)
        assertEquals("Monday", hours.days.first().day)
        assertEquals("8 AM – 5 PM", hours.days.first().hours)
        assertEquals("Closed", hours.days.last().hours)
        assertEquals(true, hours.openNow)
        assertEquals("Open · Closes 5 PM", hours.statusText)
    }

    @Test
    fun parse_ranksLocalResultsBeforeDistantOnes() {
        val places = GoogleWebSearchParser.parse(
            reply(
                placeEntry(
                    name = "Menasha Packaging Richmond",
                    latitude = 39.8289,
                    longitude = -84.8902,
                    featureId = "0x1:0xfar",
                ),
                placeEntry(
                    name = "Menasha Packaging York",
                    latitude = 39.9626,
                    longitude = -76.7277,
                    featureId = "0x1:0xnear",
                ),
            ),
            GeoPoint(39.9626, -76.7277),
        )

        assertEquals(
            listOf("Menasha Packaging York", "Menasha Packaging Richmond"),
            places.map { it.name },
        )
    }

    @Test
    fun googleMapsSearchUrl_buildsKeyFreeMapSearchAroundBias() {
        val url = googleMapsSearchUrl(
            "https://www.google.com/search".toHttpUrl(),
            "coffee shop",
            GeoPoint(latitude = 37.7749, longitude = -122.4194),
        )

        assertEquals("www.google.com", url.host)
        assertEquals("/search", url.encodedPath)
        assertEquals("map", url.queryParameter("tbm"))
        assertEquals("coffee shop", url.queryParameter("q"))
        assertEquals("en", url.queryParameter("hl"))
        assertEquals("us", url.queryParameter("gl"))
        val pb = url.queryParameter("pb")!!
        assertTrue(pb.startsWith("!4m12!1m3!1d10000"))
        assertTrue(pb.contains("!2d-122.4194"))
        assertTrue(pb.contains("!3d37.7749"))
        assertTrue(pb.contains("!7i20"))
        assertTrue(url.queryParameterNames.none { it.contains("key", ignoreCase = true) })
    }

    @Test
    fun search_requestsGoogleWithViewportHeadersAndParsesReply() = runTest {
        var requested: HttpUrl? = null
        var headers: okhttp3.Headers? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requested = chain.request().url
            headers = chain.request().headers
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(reply(placeEntry()).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val service = GoogleWebSearchService(
            http = com.razor.drive.data.network.JsonHttpClient(client, StandardTestDispatcher(testScheduler)),
        )

        val places = service.search("coffee", bias)

        assertEquals(SearchProvider.GOOGLE, service.provider)
        assertEquals(listOf("Blue Bottle Coffee"), places.map { it.name })
        assertEquals("coffee", requested?.queryParameter("q"))
        assertEquals("map", requested?.queryParameter("tbm"))
        assertEquals("en-US,en;q=0.9", headers?.get("Accept-Language"))
    }

    @Test
    fun search_ranksMatchingNamesBeforeTakingTheLimit() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    reply(
                        placeEntry(
                            name = "Corner Diner",
                            latitude = 37.7950,
                            longitude = -122.4010,
                            featureId = "0x1:0x1",
                        ),
                        placeEntry(
                            name = "Blue Bottle Coffee",
                            latitude = 37.7955,
                            longitude = -122.4019,
                            featureId = "0x1:0x2",
                        ),
                    ).toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()
        val service = GoogleWebSearchService(
            http = com.razor.drive.data.network.JsonHttpClient(client, StandardTestDispatcher(testScheduler)),
        )

        val places = service.search("blue", bias, limit = 1)

        assertEquals(listOf("Blue Bottle Coffee"), places.map { it.name })
    }

    @Test
    fun search_httpErrorThrows() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Unavailable")
                .body("".toResponseBody(null))
                .build()
        }.build()
        val service = GoogleWebSearchService(
            http = com.razor.drive.data.network.JsonHttpClient(client, StandardTestDispatcher(testScheduler)),
        )

        try {
            service.search("coffee", bias)
            fail("expected an IOException for HTTP 503")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("503"))
        }
    }

    private fun queryEcho(): JSONArray {
        val echo = JSONArray()
        for (index in 0 until 11) echo.put(JSONObject.NULL)
        return echo
    }

    private fun placeEntry(
        name: String? = "Blue Bottle Coffee",
        latitude: Double? = 37.7955,
        longitude: Double? = -122.4019,
        address: String = "Blue Bottle Coffee, 66 Mint St, San Francisco, CA 94103",
        categories: List<String> = listOf("Coffee shop"),
        featureId: String = "0x8085809c7f2a4b3d:0x1a2b3c4d5e6f7a8b",
    ): JSONArray {
        val details = JSONArray()
        for (index in 0 until 79) details.put(JSONObject.NULL)
        if (latitude != null && longitude != null) {
            val coordinates = JSONArray()
                .put(JSONObject.NULL)
                .put(JSONObject.NULL)
                .put(latitude)
                .put(longitude)
            details.put(9, coordinates)
        }
        details.put(10, featureId)
        if (name != null) details.put(11, name)
        details.put(13, JSONArray(categories))
        details.put(18, address)
        val entry = JSONArray()
        for (index in 0 until 15) entry.put(JSONObject.NULL)
        entry.put(14, details)
        return entry
    }

    private fun detailedEntry(
        name: String,
        latitude: Double,
        longitude: Double,
    ): JSONArray {
        val details = JSONArray()
        for (index in 0 until 204) details.put(JSONObject.NULL)
        details.put(4, JSONArray().apply { for (i in 0 until 9) put(JSONObject.NULL); put(7, 4.4); put(8, 87) })
        details.put(7, JSONArray().put("https://example.com"))
        details.put(9, JSONArray().put(JSONObject.NULL).put(JSONObject.NULL).put(latitude).put(longitude))
        details.put(10, "0x123:0x456")
        details.put(11, name)
        details.put(13, JSONArray().put("Manufacturer"))
        details.put(18, "$name, 100 Industrial Road, York, PA 17401")
        details.put(39, "100 Industrial Road, York, PA 17401")
        details.put(178, JSONArray().put(JSONArray().put("+1 717-555-0100")))
        val days = JSONArray()
        val names = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        names.forEachIndexed { index, day ->
            val hoursArray = if (index < 6) JSONArray().put("8 AM – 5 PM") else JSONArray().put("Closed")
            days.put(JSONArray().put(day).put(index).put("").put(JSONArray().put(hoursArray)))
        }
        val status = JSONArray()
        for (index in 0 until 9) status.put(JSONObject.NULL)
        status.put(4, JSONArray().put("Open · Closes 5 PM"))
        status.put(8, JSONArray().put("Open"))
        details.put(203, JSONArray().put(days).put(status))
        val entry = JSONArray()
        for (index in 0 until 15) entry.put(JSONObject.NULL)
        entry.put(14, details)
        return entry
    }

    private fun reply(vararg entries: JSONArray): String {
        val rows = JSONArray()
        for (entry in entries) rows.put(entry)
        val first = JSONArray().put("coffee").put(rows)
        return ")]}'\n" + JSONArray().put(first).toString()
    }
}
