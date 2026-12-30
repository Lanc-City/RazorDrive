package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.TrafficFlow
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GoogleTrafficRouteSourceTest {

    private val origin = GeoPoint(latitude = 37.7749, longitude = -122.4194)
    private val destination = GeoPoint(latitude = 37.7955, longitude = -122.3934)

    @Test
    fun parse_readsCorridorGeometryLiveDurationTrafficAndClosure() {
        val corridors = GoogleDirectionsParser.parse(googleBody())

        val corridor = corridors.single()
        assertEquals("google-0", corridor.id)
        assertEquals(600.0, corridor.distanceMeters, 0.0)
        assertEquals("live traffic duration replaces the base duration", 150.0, corridor.durationSeconds, 0.0)
        assertEquals("Market St", corridor.summary)

        assertEquals(3, corridor.geometry.size)
        assertEquals(37.7749, corridor.geometry[0].latitude, 1e-6)
        assertEquals(-122.4194, corridor.geometry[0].longitude, 1e-6)
        assertEquals(37.7769, corridor.geometry[2].latitude, 1e-6)
        assertEquals(-122.4174, corridor.geometry[2].longitude, 1e-6)

        assertEquals(2, corridor.traffic.size)
        assertEquals(0.0, corridor.traffic[0].startMeters, 0.0)
        assertEquals(300.0, corridor.traffic[0].endMeters, 0.0)
        assertEquals(TrafficFlow.FREE_FLOW, corridor.traffic[0].flow)
        assertEquals(25.0, corridor.traffic[0].speedMph!!, 0.0)
        assertEquals(300.0, corridor.traffic[1].startMeters, 0.0)
        assertEquals(600.0, corridor.traffic[1].endMeters, 0.0)
        assertEquals(TrafficFlow.SLOW, corridor.traffic[1].flow)
        assertEquals(8.0, corridor.traffic[1].speedMph!!, 0.0)

        val restriction = corridor.restrictions.single()
        assertTrue("a closed-road warning is a closure", restriction.isClosure)
        assertEquals("Parts of this road may be closed at certain times or days", restriction.text)
        assertEquals(37.7749, restriction.location.latitude, 1e-5)
        assertEquals(-122.4194, restriction.location.longitude, 1e-5)
    }

    @Test
    fun parse_restrictionKindsAndUnrelatedNotes() {
        val restricted = GoogleDirectionsParser.parse(
            googleBody(restriction = "This route has restricted usage or private roads"),
        ).single().restrictions.single()
        assertFalse("restricted usage is not a closure", restricted.isClosure)
        assertFalse("restricted usage is not a toll", restricted.isToll)
        assertEquals("This route has restricted usage or private roads", restricted.text)

        val unrelated = GoogleDirectionsParser.parse(
            googleBody(restriction = "Destination will be on the right"),
        ).single()
        assertTrue("arrival side notes are not restrictions", unrelated.restrictions.isEmpty())

        val routeWarning = GoogleDirectionsParser.parse(
            googleBody(restriction = null, routeWarning = "This route has restricted usage or private roads"),
        ).single().restrictions.single()
        assertFalse(routeWarning.isClosure)
        assertFalse(routeWarning.isToll)
        assertEquals("This route has restricted usage or private roads", routeWarning.text)
    }

    @Test
    fun parse_tollWarningsBecomeTollNotices() {
        val routeToll = GoogleDirectionsParser.parse(
            googleBody(restriction = null, routeWarning = "This route has tolls."),
        ).single().restrictions.single()
        assertTrue("a route toll warning is a toll notice", routeToll.isToll)
        assertFalse(routeToll.isClosure)
        assertEquals("This route has tolls.", routeToll.text)

        val stepToll = GoogleDirectionsParser.parse(
            googleBody(restriction = "Toll road"),
        ).single().restrictions.single()
        assertTrue("a step toll warning is a toll notice", stepToll.isToll)
        assertFalse(stepToll.isClosure)
        assertEquals("Toll road", stepToll.text)
    }

    @Test
    fun parse_routeTollWarningAndStepTollWarningBecomeOneCleanNotice() {
        val restrictions = GoogleDirectionsParser.parse(
            googleBody(restriction = "Toll road", routeWarning = "This route has tolls."),
        ).single().restrictions

        val notice = restrictions.single()
        assertTrue(notice.isToll)
        assertFalse(notice.isClosure)
        assertEquals("route-level toll warning wins over the step text", "This route has tolls.", notice.text)
    }

    @Test
    fun parse_withoutLiveTrafficDuration_usesBaseDuration() {
        val corridor = GoogleDirectionsParser.parse(googleBody(liveDuration = 0.0)).single()
        assertEquals(120.0, corridor.durationSeconds, 0.0)
    }

    @Test
    fun parse_notAGoogleReplyOrWithoutGeometry_returnsEmpty() {
        assertTrue(GoogleDirectionsParser.parse("").isEmpty())
        assertTrue(GoogleDirectionsParser.parse("<html>blocked</html>").isEmpty())
        assertTrue(GoogleDirectionsParser.parse(")]}'\n[]").isEmpty())

        val root = JSONArray(googleBody().substringAfter('\n'))
        val results = root.getJSONArray(0)
        val geometry = results.getJSONArray(7).getJSONArray(0)
        geometry.put(0, JSONArray().put(377749000))
        geometry.put(1, JSONArray().put(-1224194000))
        assertTrue("a route with fewer than two points is skipped", GoogleDirectionsParser.parse(root.toString()).isEmpty())
    }

    @Test
    fun directionsPageUrl_sendsOnlyCoordinatesAndDrivingOptions() {
        val url = googleDirectionsPageUrl(
            "https://www.google.com".toHttpUrl(),
            origin,
            destination,
            RoutePreferences(avoidHighways = true),
        )

        assertEquals("www.google.com", url.host)
        assertEquals("/maps/dir/", url.encodedPath)
        assertEquals("1", url.queryParameter("api"))
        assertEquals("37.774900,-122.419400", url.queryParameter("origin"))
        assertEquals("37.795500,-122.393400", url.queryParameter("destination"))
        assertEquals("driving", url.queryParameter("travelmode"))
        assertEquals("highways", url.queryParameter("avoid"))
        assertNull("no account selector", url.queryParameter("authuser"))
        assertTrue(
            "no account, user, or profile parameter",
            url.queryParameterNames.none { name ->
                val lower = name.lowercase()
                lower.contains("user") || lower.contains("account") || lower.contains("profile") || lower.contains("cookie")
            },
        )
    }

    @Test
    fun directionsPageUrl_combinesTollsHighwaysAndFerriesInAvoidOption() {
        val url = googleDirectionsPageUrl(
            "https://www.google.com".toHttpUrl(),
            origin,
            destination,
            RoutePreferences(avoidHighways = true, avoidTolls = true, avoidFerries = true),
        )
        assertEquals("highways,tolls,ferries", url.queryParameter("avoid"))

        val tollsOnly = googleDirectionsPageUrl(
            "https://www.google.com".toHttpUrl(),
            origin,
            destination,
            RoutePreferences(avoidTolls = true),
        )
        assertEquals("tolls", tollsOnly.queryParameter("avoid"))
    }

    @Test
    fun directionsPageUrl_withoutAvoidHighways_hasNoAvoidOption() {
        val url = googleDirectionsPageUrl("https://www.google.com".toHttpUrl(), origin, destination)
        assertNull(url.queryParameter("avoid"))
        assertEquals("driving", url.queryParameter("travelmode"))
    }

    @Test
    fun previewDirectionsUrl_extractsPayloadAndDropsAccountAndSignature() {
        val page = """
            <link href="https://www.google.com/maps/preview/directions?authuser=0&amp;hl=en&amp;gl=us&amp;pb=%211m4%213d37.7749&amp;sig=secret" as="fetch">
        """.trimIndent()

        val url = googlePreviewDirectionsUrl("https://www.google.com".toHttpUrl(), page)!!

        assertEquals("www.google.com", url.host)
        assertEquals("/maps/preview/directions", url.encodedPath)
        assertEquals("!1m4!3d37.7749", url.queryParameter("pb"))
        assertEquals("en", url.queryParameter("hl"))
        assertEquals("us", url.queryParameter("gl"))
        assertNull("account selector is removed", url.queryParameter("authuser"))
        assertNull("request signature is removed", url.queryParameter("sig"))
        assertNull(googlePreviewDirectionsUrl("https://www.google.com".toHttpUrl(), "<html></html>"))
    }

    @Test
    fun corridors_requestsAnonymousUrlsAndParsesTheReply() = runTest {
        val requested = mutableListOf<Request>()
        val page = """<link href="/maps/preview/directions?authuser=0&amp;pb=%211m4%21&amp;sig=xyz">"""
        val service = source { chain ->
            val request = chain.request()
            requested += request
            when {
                request.url.encodedPath.startsWith("/maps/dir") -> response(request, 200, page)
                request.url.encodedPath.startsWith("/maps/preview/directions") -> response(request, 200, googleBody())
                else -> response(request, 404, "")
            }
        }

        val corridors = service.corridors(origin, destination, RoutePreferences(avoidHighways = true))

        assertEquals(1, corridors.size)
        assertEquals(2, requested.size)
        val pageUrl = requested[0].url
        assertEquals("/maps/dir/", pageUrl.encodedPath)
        assertEquals("1", pageUrl.queryParameter("api"))
        assertEquals("driving", pageUrl.queryParameter("travelmode"))
        assertEquals("highways", pageUrl.queryParameter("avoid"))
        assertNull(pageUrl.queryParameter("authuser"))
        val previewUrl = requested[1].url
        assertEquals("/maps/preview/directions", previewUrl.encodedPath)
        assertEquals("!1m4!", previewUrl.queryParameter("pb"))
        assertNull(previewUrl.queryParameter("authuser"))
        assertNull(previewUrl.queryParameter("sig"))
        for (request in requested) {
            assertNull("no cookie header", request.header("Cookie"))
            assertNull("no authorization header", request.header("Authorization"))
            assertTrue(
                "Google Maps must see a web page User-Agent to preload the route",
                request.header("User-Agent")!!.startsWith("Mozilla/5.0"),
            )
        }
    }

    @Test
    fun corridors_rateLimited_throwsSoRoutingCanFallBack() = runTest {
        val service = source { chain -> response(chain.request(), 429, "Too Many Requests") }

        try {
            service.corridors(origin, destination)
            fail("expected an IOException for HTTP 429")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("429"))
        }
    }

    @Test
    fun corridors_pageWithoutRouteRequest_throws() = runTest {
        val service = source { chain -> response(chain.request(), 200, "<html>no route data</html>") }

        try {
            service.corridors(origin, destination)
            fail("expected an IOException for a page without a route request")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("no route request"))
        }
    }

    private fun TestScope.source(interceptor: (okhttp3.Interceptor.Chain) -> Response): GoogleTrafficRouteSource {
        val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val dispatcher = StandardTestDispatcher(testScheduler)
        return GoogleTrafficRouteSource(
            http = JsonHttpClient(client, dispatcher),
            ioDispatcher = dispatcher,
        )
    }

    private fun response(request: Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "Error")
        .body(body.toResponseBody("text/html".toMediaType()))
        .build()

    /** A small Google live directions reply with three geometry points, traffic, and one warning. */
    private fun googleBody(
        restriction: String? = "Parts of this road may be closed at certain times or days",
        liveDuration: Double = 150.0,
        routeWarning: String? = null,
    ): String {
        val geometry = JSONArray()
            .put(JSONArray().put(377749000).put(10_000).put(10_000))
            .put(JSONArray().put(-1224194000).put(10_000).put(10_000))

        val step = JSONArray()
        step.put(3721)
        step.put("")
        step.put(JSONArray().put(300.0).put("0.2 mi").put(1))
        step.put(JSONArray().put(30.0).put("1 min"))
        repeat(5) { step.put(JSONObject.NULL) }
        val warnings = if (restriction != null) {
            JSONArray().put(JSONArray().put(1).put(restriction).put(JSONObject.NULL))
        } else {
            null
        }
        step.put(warnings ?: JSONObject.NULL)
        // Live steps live at route[1][0][1][1][1], and each step entry wraps its data at [0].
        val steps = JSONArray().put(JSONArray().put(step))
        val legDetails = JSONArray()
            .put(JSONObject.NULL)
            .put(JSONArray().put(JSONObject.NULL).put(steps))
        repeat(3) { legDetails.put(JSONObject.NULL) }
        val leg = JSONArray()
            .put(JSONObject.NULL)
            .put(legDetails)
            .put(JSONObject.NULL)
            .put(JSONObject.NULL)
            .put(JSONArray())
        val routeLegs = JSONArray().put(leg)

        val segments = JSONArray()
            .put(JSONArray().put(0).put(0).put(JSONObject.NULL).put(4))
            .put(JSONArray().put(300).put(40).put(JSONObject.NULL).put(4).put(25.0))
            .put(JSONArray().put(600).put(80).put(JSONObject.NULL).put(2).put(8.0))
        val traffic = JSONArray().put(segments)

        val summary = JSONArray()
            .put(0)
            .put("Market St")
            .put(JSONArray().put(600.0).put("0.4 mi").put(1))
            .put(JSONArray().put(120.0).put("2 min"))
        repeat(5) { summary.put(JSONObject.NULL) }
        // Route-level warnings sit at summary[9] in the live payload: [1, "This route has tolls."].
        if (routeWarning != null) {
            summary.put(JSONArray().put(JSONArray().put(1).put(routeWarning).put(JSONObject.NULL)))
        } else {
            summary.put(JSONObject.NULL)
        }
        if (liveDuration > 0.0) {
            summary.put(JSONArray().put(JSONArray().put(liveDuration).put("3 min")))
        } else {
            summary.put(JSONObject.NULL)
        }

        val route = JSONArray()
            .put(summary)
            .put(routeLegs)
            .put(JSONObject.NULL)
            .put(traffic)

        val results = JSONArray()
        results.put(JSONObject.NULL)
        results.put(JSONArray().put(route))
        for (index in 2..6) results.put(JSONObject.NULL)
        results.put(JSONArray().put(geometry))

        return ")]}'\n" + JSONArray().put(results).toString()
    }
}
