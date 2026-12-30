package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RoutePreferences
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ValhallaRoutingServiceTest {

    private val origin = GeoPoint(latitude = 37.7749, longitude = -122.4194)
    private val destination = GeoPoint(latitude = 37.7955, longitude = -122.3934)
    private val points = listOf(
        origin,
        GeoPoint(latitude = 37.7765, longitude = -122.4174),
        destination,
    )

    @Test
    fun parse_readsShapeSummaryAndManeuvers() {
        val routes = ValhallaResponseParser.parse(valhallaBody(encodePolyline(points)))

        val route = routes.single()
        assertEquals("valhalla-0", route.id)
        assertEquals(1609.344, route.distanceMeters, 1e-6)
        assertEquals(100.0, route.durationSeconds, 0.0)
        assertEquals(3, route.geometry.size)
        assertEquals(origin.latitude, route.geometry[0].latitude, 1e-5)
        assertEquals(origin.longitude, route.geometry[0].longitude, 1e-5)
        assertEquals(destination.latitude, route.geometry[2].latitude, 1e-5)
        assertEquals(destination.longitude, route.geometry[2].longitude, 1e-5)

        val steps = route.steps
        assertEquals(3, steps.size)
        assertEquals("step-0", steps[0].id)
        assertEquals("Drive north on Market Street", steps[0].instruction)
        assertEquals(ManeuverIcon.STRAIGHT, steps[0].icon)
        assertEquals("Market Street", steps[0].roadName)
        assertEquals(0.4 * 1609.344, steps[0].distanceMeters, 1e-6)
        assertEquals(40.0, steps[0].durationSeconds, 0.0)
        assertEquals(origin.latitude, steps[0].location.latitude, 1e-5)

        assertEquals("Turn right onto 2nd Street", steps[1].instruction)
        assertEquals(ManeuverIcon.RIGHT, steps[1].icon)
        assertEquals("2nd Street", steps[1].roadName)
        assertEquals(ManeuverIcon.ARRIVE, steps[2].icon)
        assertEquals(0.0, steps[2].distanceMeters, 0.0)
        assertEquals("", steps[2].roadName)
    }

    @Test
    fun parse_tollFlagAddsTollNoticeAndAlternatesKeepTheirOwnTollFlag() {
        val main = trip(encodePolyline(points), lengthMiles = 1.0, timeSeconds = 100.0, street = "Toll Road", hasToll = true)
        val alternate = trip(encodePolyline(points), lengthMiles = 1.2, timeSeconds = 140.0, street = "Free Road", hasToll = false)
        val body = JSONObject()
            .put("trip", main)
            .put("alternates", JSONArray().put(JSONObject().put("trip", alternate)))
            .toString()

        val routes = ValhallaResponseParser.parse(body)

        val notice = routes[0].restrictions.single()
        assertTrue("a toll trip carries a toll notice", notice.isToll)
        assertFalse("a toll notice is not a closure", notice.isClosure)
        assertEquals("This route has tolls", notice.text)
        assertEquals(origin, notice.location)
        assertTrue("an alternate without has_toll has no toll notice", routes[1].restrictions.isEmpty())
    }

    @Test
    fun parse_readsAlternatesAfterTheMainRoute() {
        val body = JSONObject(valhallaBody(encodePolyline(points)))
            .put(
                "alternates",
                JSONArray().put(
                    JSONObject().put(
                        "trip",
                        trip(
                            shape = encodePolyline(points),
                            lengthMiles = 2.0,
                            timeSeconds = 200.0,
                            street = "Alternate Street",
                        ),
                    ),
                ),
            )
            .toString()

        val routes = ValhallaResponseParser.parse(body)

        assertEquals(2, routes.size)
        assertEquals("valhalla-0", routes[0].id)
        assertEquals(100.0, routes[0].durationSeconds, 0.0)
        assertEquals("valhalla-1", routes[1].id)
        assertEquals(2.0 * 1609.344, routes[1].distanceMeters, 1e-6)
        assertEquals(200.0, routes[1].durationSeconds, 0.0)
    }

    @Test
    fun valhallaManeuverIcon_mapsTurnTypes() {
        assertEquals(ManeuverIcon.STRAIGHT, ValhallaResponseParser.valhallaManeuverIcon(2))
        assertEquals(ManeuverIcon.ARRIVE, ValhallaResponseParser.valhallaManeuverIcon(4))
        assertEquals(ManeuverIcon.ARRIVE, ValhallaResponseParser.valhallaManeuverIcon(5))
        assertEquals(ManeuverIcon.RIGHT, ValhallaResponseParser.valhallaManeuverIcon(10))
        assertEquals(ManeuverIcon.LEFT, ValhallaResponseParser.valhallaManeuverIcon(15))
        assertEquals(ManeuverIcon.SLIGHT_RIGHT, ValhallaResponseParser.valhallaManeuverIcon(9))
        assertEquals(ManeuverIcon.SLIGHT_LEFT, ValhallaResponseParser.valhallaManeuverIcon(16))
        assertEquals(ManeuverIcon.SHARP_RIGHT, ValhallaResponseParser.valhallaManeuverIcon(11))
        assertEquals(ManeuverIcon.SHARP_LEFT, ValhallaResponseParser.valhallaManeuverIcon(14))
        assertEquals(ManeuverIcon.U_TURN, ValhallaResponseParser.valhallaManeuverIcon(12))
        assertEquals(ManeuverIcon.ROUNDABOUT, ValhallaResponseParser.valhallaManeuverIcon(26))
    }

    @Test
    fun decodePolyline_roundTripsCoordinates() {
        val decoded = ValhallaResponseParser.decodePolyline(encodePolyline(points))
        assertEquals(points.size, decoded.size)
        for (index in points.indices) {
            assertEquals(points[index].latitude, decoded[index].latitude, 1e-5)
            assertEquals(points[index].longitude, decoded[index].longitude, 1e-5)
        }
    }

    @Test
    fun parse_invalidReply_throwsAndEmptyTripReturnsEmpty() {
        assertTrue(ValhallaResponseParser.parse("{}").isEmpty())
        try {
            ValhallaResponseParser.parse("<html>error</html>")
            fail("expected a JSONException")
        } catch (_: org.json.JSONException) {
            // Expected.
        }
    }

    @Test
    fun routeRequest_postsOnlyLocationsCostingAndOptions() = runTest {
        var request: Request? = null
        var requestBody = ""
        val service = service { chain ->
            request = chain.request()
            val buffer = Buffer()
            chain.request().body?.writeTo(buffer)
            requestBody = buffer.readUtf8()
            response(chain.request(), 200, valhallaBody(encodePolyline(points)))
        }

        val routes = service.drivingRoutes(
            origin = origin,
            destination = destination,
            originHeadingDegrees = 405f,
            preferences = RoutePreferences(avoidHighways = true, avoidTolls = true, avoidFerries = true),
        )

        assertEquals(1, routes.size)
        val sent = request!!
        assertEquals("POST", sent.method)
        assertEquals("valhalla1.openstreetmap.de", sent.url.host)
        assertEquals("/route", sent.url.encodedPath)
        assertNull("no authorization header", sent.header("Authorization"))
        assertNull("no cookie header", sent.header("Cookie"))

        val json = JSONObject(requestBody)
        assertEquals("auto", json.getString("costing"))
        assertEquals("miles", json.getJSONObject("directions_options").getString("units"))
        val autoOptions = json.getJSONObject("costing_options").getJSONObject("auto")
        assertEquals(0.0, autoOptions.getDouble("use_highways"), 0.0)
        assertEquals(0.0, autoOptions.getDouble("use_tolls"), 0.0)
        assertEquals(0.0, autoOptions.getDouble("use_ferries"), 0.0)
        assertEquals(2, json.getInt("alternates"))
        val locations = json.getJSONArray("locations")
        assertEquals(2, locations.length())
        assertEquals(origin.latitude, locations.getJSONObject(0).getDouble("lat"), 0.0)
        assertEquals(origin.longitude, locations.getJSONObject(0).getDouble("lon"), 0.0)
        assertEquals("405 degrees wraps to 45", 45, locations.getJSONObject(0).getInt("heading"))
        assertEquals(60, locations.getJSONObject(0).getInt("heading_tolerance"))
        assertEquals(destination.latitude, locations.getJSONObject(1).getDouble("lat"), 0.0)
        assertFalse(locations.getJSONObject(1).has("heading"))
        for (key in json.keys()) {
            val lower = key.lowercase()
            assertFalse("no account or profile field", lower.contains("user") || lower.contains("account") || lower.contains("profile") || lower.contains("api_key"))
        }
    }

    @Test
    fun routeRequest_withoutOptions_omitsHeadingAndHighwayCosting() {
        val json = JSONObject(valhallaRequestBody(origin, destination))
        assertEquals("auto", json.getString("costing"))
        val first = json.getJSONArray("locations").getJSONObject(0)
        assertFalse(first.has("heading"))
        assertFalse(json.has("costing_options"))
    }

    @Test
    fun routeRequest_httpError_throws() = runTest {
        val service = service { chain -> response(chain.request(), 503, "") }

        try {
            service.drivingRoutes(origin = origin, destination = destination)
            fail("expected an IOException for HTTP 503")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("503"))
        }
    }

    private fun TestScope.service(interceptor: (okhttp3.Interceptor.Chain) -> Response): ValhallaRoutingService {
        val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val dispatcher = StandardTestDispatcher(testScheduler)
        return ValhallaRoutingService(
            http = JsonHttpClient(client, dispatcher),
            ioDispatcher = dispatcher,
        )
    }

    private fun response(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "Error")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    private fun valhallaBody(shape: String): String =
        JSONObject().put("trip", trip(shape, lengthMiles = 1.0, timeSeconds = 100.0, street = "Market Street")).toString()

    private fun trip(
        shape: String,
        lengthMiles: Double,
        timeSeconds: Double,
        street: String,
        hasToll: Boolean = false,
    ): JSONObject {
        val maneuvers = JSONArray()
            .put(
                JSONObject()
                    .put("type", 2)
                    .put("instruction", "Drive north on $street.")
                    .put("street_names", JSONArray().put(street))
                    .put("length", lengthMiles * 0.4)
                    .put("time", timeSeconds * 0.4)
                    .put("begin_shape_index", 0)
                    .put("end_shape_index", 1),
            )
            .put(
                JSONObject()
                    .put("type", 10)
                    .put("instruction", "Turn right onto 2nd Street.")
                    .put("street_names", JSONArray().put("2nd Street"))
                    .put("length", lengthMiles * 0.6)
                    .put("time", timeSeconds * 0.6)
                    .put("begin_shape_index", 1)
                    .put("end_shape_index", 2),
            )
            .put(
                JSONObject()
                    .put("type", 4)
                    .put("instruction", "You have arrived at your destination.")
                    .put("street_names", JSONArray())
                    .put("length", 0.0)
                    .put("time", 0.0)
                    .put("begin_shape_index", 2)
                    .put("end_shape_index", 2),
            )
        return JSONObject()
            .put(
                "summary",
                JSONObject().put("length", lengthMiles).put("time", timeSeconds).put("has_toll", hasToll),
            )
            .put(
                "legs",
                JSONArray().put(
                    JSONObject()
                        .put("shape", shape)
                        .put(
                            "summary",
                            JSONObject().put("length", lengthMiles).put("time", timeSeconds).put("has_toll", hasToll),
                        )
                        .put("maneuvers", maneuvers),
                ),
            )
    }

    /** Google-style encoded polyline (precision 6) for test coordinates. */
    private fun encodePolyline(points: List<GeoPoint>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble()).toLong()
        val out = StringBuilder()
        var prevLat = 0L
        var prevLng = 0L
        for (point in points) {
            val lat = Math.round(point.latitude * factor)
            val lng = Math.round(point.longitude * factor)
            encodeValue(lat - prevLat, out)
            encodeValue(lng - prevLng, out)
            prevLat = lat
            prevLng = lng
        }
        return out.toString()
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var remaining = if (value < 0) (value shl 1).inv() else value shl 1
        while (remaining >= 0x20) {
            out.append(((((remaining and 0x1f).toInt()) or 0x20) + 63).toChar())
            remaining = remaining shr 5
        }
        out.append((remaining.toInt() + 63).toChar())
    }
}
