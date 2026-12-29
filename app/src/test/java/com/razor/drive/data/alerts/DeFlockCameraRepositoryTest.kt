package com.razor.drive.data.alerts

import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import com.razor.drive.testCamera
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeFlockCameraRepositoryTest {

    private val paris = GeoPoint(48.8584, 2.2945)
    private var now = 1_000_000L

    private class FakeSource(
        var result: List<DeFlockCamera>? = emptyList(),
        var error: Exception? = null,
    ) : DeFlockCameraSource {
        var beforeReturn: (() -> Unit)? = null
        val calls = mutableListOf<Pair<GeoPoint, Int>>()

        override suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<DeFlockCamera>? {
            calls += center to radiusMeters
            beforeReturn?.invoke()
            error?.let { throw it }
            return result
        }
    }

    @Test
    fun parse_readsAlprNodesAndSkipsOtherElements() {
        val json = """
            {
              "elements": [
                {"type":"node","id":101,"lat":37.78,"lon":-122.47,"tags":{"surveillance:type":"ALPR","operator":"San Francisco Police Department","manufacturer":"Flock Safety"}},
                {"type":"node","id":102,"lat":37.74,"lon":-122.40,"tags":{"surveillance":"alpr","manufacturer":"Flock Safety"}},
                {"type":"node","id":103,"lat":37.75,"lon":-122.41,"tags":{"surveillance:type":"CCTV"}},
                {"type":"node","id":104,"lon":-122.41,"tags":{"surveillance:type":"ALPR"}},
                {"type":"node","id":105,"lat":37.76,"lon":-122.42},
                {"type":"node","id":101,"lat":37.78,"lon":-122.47,"tags":{"surveillance:type":"ALPR","operator":"San Francisco Police Department"}}
              ]
            }
        """.trimIndent()

        val cameras = OverpassDeFlockParser.parse(json)

        assertEquals(2, cameras.size)
        assertEquals("deflock_101", cameras[0].id)
        assertEquals(GeoPoint(37.78, -122.47), cameras[0].location)
        assertEquals("San Francisco Police Department", cameras[0].operatorName)
        assertEquals("deflock_102", cameras[1].id)
        assertEquals("Flock Safety", cameras[1].operatorName)
    }

    @Test
    fun parse_handlesBadOrEmptyInput() {
        assertTrue(OverpassDeFlockParser.parse("not json").isEmpty())
        assertTrue(OverpassDeFlockParser.parse("<html>406 Not Acceptable</html>").isEmpty())
        assertTrue(OverpassDeFlockParser.parse("{}").isEmpty())
        assertTrue(OverpassDeFlockParser.parse("{\"elements\":[]}").isEmpty())
    }

    @Test
    fun overpassAroundQuery_asksForAlprNodesAroundCenter() {
        val query = overpassAroundQuery(GeoPoint(48.8584, 2.2945), 5_000)

        assertTrue(query.startsWith("[out:json]"))
        assertTrue(query.contains("node[\"surveillance:type\"=\"ALPR\"](around:5000,48.8584,2.2945)"))
        assertTrue(query.contains("node[\"surveillance\"=\"ALPR\"](around:5000,48.8584,2.2945)"))
    }

    @Test
    fun camerasNear_reusesCacheWhileCloseAndFresh() = runTest {
        val cam = testCamera("deflock_1")
        val source = FakeSource(result = listOf(cam))
        val repository = OverpassDeFlockCameraRepository(source, clock = { now })

        assertEquals(listOf(cam), repository.camerasNear(paris))
        assertEquals(5_000, source.calls.first().second)

        now += 60_000L
        val closeBy = GeoPoint(paris.latitude + 0.005, paris.longitude)
        assertEquals(listOf(cam), repository.camerasNear(closeBy))
        assertEquals("a close call reuses the cache", 1, source.calls.size)

        val farAway = GeoPoint(paris.latitude + 0.03, paris.longitude)
        assertEquals(listOf(cam), repository.camerasNear(farAway))
        assertEquals("moving more than 2 km fetches again", 2, source.calls.size)

        now += 5 * 60_000L
        assertEquals(listOf(cam), repository.camerasNear(farAway))
        assertEquals("the cache expires after 5 minutes", 3, source.calls.size)
    }

    @Test
    fun camerasNear_keepsLastCacheOnFailure() = runTest {
        val cam = testCamera("deflock_1")
        val source = FakeSource(result = listOf(cam))
        val repository = OverpassDeFlockCameraRepository(source, clock = { now })

        assertEquals(listOf(cam), repository.camerasNear(paris))
        source.error = IOException("offline")
        now += 6 * 60_000L
        assertEquals("a failed refresh keeps the last cameras", listOf(cam), repository.camerasNear(paris))
        assertEquals(2, source.calls.size)

        repository.clear()
        assertNull("no cameras after clear while offline", repository.camerasNear(paris))
        assertEquals(3, source.calls.size)
    }

    @Test
    fun camerasNear_returnsNullWhenFirstFetchFails() = runTest {
        val source = FakeSource(error = IOException("offline"))
        val repository = OverpassDeFlockCameraRepository(source, clock = { now })

        assertNull(repository.camerasNear(paris))
    }

    @Test
    fun clearDuringFetch_doesNotRefillCache() = runTest {
        val cam = testCamera("deflock_1")
        val source = FakeSource(result = listOf(cam))
        val repository = OverpassDeFlockCameraRepository(source, clock = { now })
        source.beforeReturn = { repository.clear() }

        assertNull("a fetch cleared in flight must not fill the cache", repository.camerasNear(paris))
        source.beforeReturn = null
        assertEquals(listOf(cam), repository.camerasNear(paris))
        assertEquals(2, source.calls.size)
    }
}
