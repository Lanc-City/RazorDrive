package com.razor.drive.data.routing

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoutePreferences
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OsrmRoutingServiceTest {

    private val origin = GeoPoint(latitude = 37.7749, longitude = -122.4194)
    private val destination = GeoPoint(latitude = 37.7955, longitude = -122.3934)

    private val okBody = """
        {
          "code": "Ok",
          "routes": [
            {
              "distance": 1200.0,
              "duration": 120.0,
              "geometry": { "coordinates": [[-122.4194, 37.7749], [-122.3934, 37.7955]] },
              "legs": []
            }
          ]
        }
    """.trimIndent()

    private fun jsonResponse(request: okhttp3.Request, code: Int, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "Error")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()

    @Test
    fun routeRequest_withoutHeading_sendsNoBearingsParameter() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                requested += chain.request().url
                jsonResponse(chain.request(), 200, okBody)
            },
        )

        val routes = service.drivingRoutes(origin = origin, destination = destination)

        assertEquals(1, routes.size)
        val url = requested.single()
        assertNull("no heading means no bearings option", url.queryParameter("bearings"))
        assertEquals("asks for up to two alternatives", "2", url.queryParameter("alternatives"))
        assertEquals("full", url.queryParameter("overview"))
        assertEquals("geojson", url.queryParameter("geometries"))
        assertEquals("true", url.queryParameter("steps"))
    }

    @Test
    fun routeRequest_withHeading_sendsNormalizedOriginBearing() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                requested += chain.request().url
                jsonResponse(chain.request(), 200, okBody)
            },
        )

        service.drivingRoutes(origin = origin, destination = destination, originHeadingDegrees = 405f)

        // 405 degrees wraps to 45, with a 60 degree range on each side; the destination entry is empty.
        assertEquals("45,60;", requested.single().queryParameter("bearings"))
    }

    @Test
    fun routeRequest_whenServerRejectsBearings_retriesWithoutThem() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                val url = chain.request().url
                requested += url
                if (url.queryParameter("bearings") != null) {
                    // What the public OSRM demo does when it does not accept a routing option.
                    jsonResponse(chain.request(), 400, """{"code":"InvalidOptions","message":"Unsupported option"}""")
                } else {
                    jsonResponse(chain.request(), 200, okBody)
                }
            },
        )

        val routes = service.drivingRoutes(origin = origin, destination = destination, originHeadingDegrees = 90f)

        assertEquals("rerouting still works when bearings are rejected", 1, routes.size)
        assertEquals(2, requested.size)
        assertEquals("90,60;", requested[0].queryParameter("bearings"))
        assertNull(requested[1].queryParameter("bearings"))
    }

    @Test
    fun routeRequest_withAvoidHighways_sendsMotorwayExcludeAndRetriesWithoutItWhenRejected() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                val url = chain.request().url
                requested += url
                if (url.queryParameter("exclude") != null) {
                    // The public OSRM demo rejects the motorway exclusion option.
                    jsonResponse(chain.request(), 400, """{"code":"InvalidOptions","message":"Unsupported option"}""")
                } else {
                    jsonResponse(chain.request(), 200, okBody)
                }
            },
        )

        val routes = service.drivingRoutes(
            origin = origin,
            destination = destination,
            preferences = RoutePreferences(avoidHighways = true, avoidTolls = true, avoidFerries = true),
        )

        assertEquals("routing still works when exclude is rejected", 1, routes.size)
        assertEquals(2, requested.size)
        assertEquals("motorway,toll,ferry", requested[0].queryParameter("exclude"))
        assertNull(requested[1].queryParameter("exclude"))
    }

    @Test
    fun routeRequest_withHeadingAndAvoidOptions_keepsHeadingWhenExcludeIsRejected() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                val url = chain.request().url
                requested += url
                if (url.queryParameter("exclude") != null) {
                    jsonResponse(chain.request(), 400, """{"code":"InvalidValue","message":"Exclude flag combination is not supported."}""")
                } else {
                    jsonResponse(chain.request(), 200, okBody)
                }
            },
        )

        val routes = service.drivingRoutes(
            origin = origin,
            destination = destination,
            originHeadingDegrees = 90f,
            preferences = RoutePreferences(avoidHighways = true, avoidTolls = true),
        )

        assertEquals(1, routes.size)
        assertEquals(2, requested.size)
        assertEquals("motorway,toll", requested[0].queryParameter("exclude"))
        assertEquals("90,60;", requested[0].queryParameter("bearings"))
        assertNull(requested[1].queryParameter("exclude"))
        assertEquals("reroute keeps its origin heading when exclude is rejected", "90,60;", requested[1].queryParameter("bearings"))
    }

    @Test
    fun routeRequest_httpErrorWithoutHeading_throws() = runTest {
        val service = service(
            interceptor = { chain -> jsonResponse(chain.request(), 503, "") },
        )

        try {
            service.drivingRoutes(origin = origin, destination = destination)
            fail("expected an IOException for HTTP 503")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("503"))
        }
    }

    @Test
    fun routeRequest_serverErrorWithHeading_doesNotRetryReducedUrls() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                requested += chain.request().url
                jsonResponse(chain.request(), 503, "")
            },
        )

        try {
            service.drivingRoutes(origin = origin, destination = destination, originHeadingDegrees = 90f)
            fail("expected an IOException for HTTP 503")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("503"))
        }
        assertEquals("a busy server must not be asked again for every reduced URL", 1, requested.size)
    }

    @Test
    fun routeRequest_networkError_doesNotRetryReducedUrls() = runTest {
        val requested = mutableListOf<okhttp3.HttpUrl>()
        val service = service(
            interceptor = { chain ->
                requested += chain.request().url
                throw IOException("connect timed out")
            },
        )

        try {
            service.drivingRoutes(
                origin = origin,
                destination = destination,
                originHeadingDegrees = 90f,
                preferences = RoutePreferences(avoidTolls = true),
            )
            fail("expected the network error to be reported")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("connect timed out"))
        }
        assertEquals("a network error must not be repeated on every reduced URL", 1, requested.size)
    }

    private fun TestScope.service(interceptor: (okhttp3.Interceptor.Chain) -> Response): OsrmRoutingService {
        val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val dispatcher = StandardTestDispatcher(testScheduler)
        return OsrmRoutingService(
            http = JsonHttpClient(client, dispatcher),
            ioDispatcher = dispatcher,
        )
    }
}
