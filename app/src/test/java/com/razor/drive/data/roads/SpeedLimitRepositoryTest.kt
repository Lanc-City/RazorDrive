package com.razor.drive.data.roads

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.SpeedLimitRoad
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedLimitRepositoryTest {

    private val position = GeoPoint(37.7749, -122.4194)
    private val road = SpeedLimitRoad(
        id = 101,
        maxspeedMph = 25,
        geometry = listOf(GeoPoint(37.7749, -122.4196), GeoPoint(37.7749, -122.4192)),
    )

    private class FakeSource(
        var result: List<SpeedLimitRoad>? = emptyList(),
        var error: Exception? = null,
    ) : SpeedLimitSource {
        val calls = mutableListOf<Pair<GeoPoint, Int>>()

        override suspend fun fetchNear(center: GeoPoint, radiusMeters: Int): List<SpeedLimitRoad>? {
            calls += center to radiusMeters
            error?.let { throw it }
            return result
        }
    }

    @Test
    fun query_asksOverpassForTaggedWaysAroundThePoint() {
        val query = overpassSpeedLimitQuery(GeoPoint(37.7749, -122.4194), 120)
        assertEquals(
            "[out:json][timeout:10];" +
                "way(around:120,37.7749,-122.4194)[\"highway\"][\"maxspeed\"];" +
                "out tags geom;",
            query,
        )
    }

    @Test
    fun parser_readsValidWaysAndSkipsEverythingElse() {
        val json = """
            {"elements":[
              {"type":"way","id":101,"tags":{"highway":"residential","maxspeed":"25 mph"},"geometry":[{"lat":37.7749,"lon":-122.4196},{"lat":37.7749,"lon":-122.4192}]},
              {"type":"way","id":102,"tags":{"highway":"primary","maxspeed":"50 km/h"},"geometry":[{"lat":37.7800,"lon":-122.4100},{"lat":37.7810,"lon":-122.4100},{"lat":37.7820,"lon":-122.4100}]},
              {"type":"way","id":103,"tags":{"highway":"service","maxspeed":"none"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":37.781,"lon":-122.41}]},
              {"type":"way","id":104,"tags":{"highway":"path","maxspeed":"walk"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":37.781,"lon":-122.41}]},
              {"type":"way","id":105,"tags":{"highway":"residential"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":37.781,"lon":-122.41}]},
              {"type":"way","id":106,"tags":{"highway":"residential","maxspeed":"30 mph"},"geometry":[{"lat":37.78,"lon":-122.41}]},
              {"type":"node","id":107,"tags":{"maxspeed":"30 mph"},"lat":37.78,"lon":-122.41},
              {"type":"way","id":108,"tags":{"highway":"residential","maxspeed":"30 mph"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":200.0,"lon":-122.41},{"lat":37.79,"lon":-122.41}]},
              {"type":"way","id":109,"tags":{"highway":"residential","maxspeed":"30 mph"},"geometry":[{"lat":999.0,"lon":-122.41},{"lat":999.5,"lon":-122.41}]}
            ]}
        """.trimIndent()

        val roads = OverpassSpeedLimitParser.parse(json)

        assertEquals(3, roads.size)
        assertEquals(101L, roads[0].id)
        assertEquals(25, roads[0].maxspeedMph)
        assertEquals(2, roads[0].geometry.size)
        assertEquals(102L, roads[1].id)
        assertEquals(31, roads[1].maxspeedMph)
        assertEquals(3, roads[1].geometry.size)
        assertEquals(37.7749, roads[0].geometry[0].latitude, 0.0)
        // Way 108 keeps its two valid points and drops the out-of-range middle point.
        assertEquals(108L, roads[2].id)
        assertEquals(30, roads[2].maxspeedMph)
        assertEquals(2, roads[2].geometry.size)
    }

    @Test
    fun parser_handlesBadInputAndDuplicateIds() {
        assertTrue(OverpassSpeedLimitParser.parse("").isEmpty())
        assertTrue(OverpassSpeedLimitParser.parse("not json").isEmpty())
        assertTrue(OverpassSpeedLimitParser.parse("[]").isEmpty())
        assertTrue(OverpassSpeedLimitParser.parse("""{"elements":"oops"}""").isEmpty())
        val duplicate = """
            {"elements":[
              {"type":"way","id":7,"tags":{"maxspeed":"20 mph"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":37.781,"lon":-122.41}]},
              {"type":"way","id":7,"tags":{"maxspeed":"30 mph"},"geometry":[{"lat":37.78,"lon":-122.41},{"lat":37.781,"lon":-122.41}]}
            ]}
        """.trimIndent()
        val roads = OverpassSpeedLimitParser.parse(duplicate)
        assertEquals(1, roads.size)
        assertEquals(20, roads.single().maxspeedMph)
    }

    @Test
    fun repository_reusesFreshCacheNearbyAndRefetchesAfterTtlOrMovingAway() = runTest {
        var now = 1_000_000L
        val source = FakeSource(result = listOf(road))
        val repository = OverpassSpeedLimitRepository(source) { now }

        assertEquals(25, repository.limitMphNear(position))
        assertEquals(1, source.calls.size)
        assertEquals(120, source.calls.single().second)

        // Same spot within the TTL: cached roads answer with no request.
        now += 30_000
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(1, source.calls.size)

        // About 22 m away, still within the 80 m reuse radius and TTL: cached roads reused.
        val nearby = GeoPoint(position.latitude + 0.0002, position.longitude)
        now += 20_000
        assertEquals(25, repository.limitMphNear(nearby))
        assertEquals(1, source.calls.size)

        // Cache expired: one new fetch.
        now += 11_000
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(2, source.calls.size)

        // Moved about 110 m away while the cache is fresh: outside the reuse radius. The retry
        // backoff still applies, so the new fetch runs once 10 s have passed since the last attempt.
        val moved = GeoPoint(position.latitude + 0.001, position.longitude)
        assertEquals(null, repository.limitMphNear(moved))
        assertEquals(2, source.calls.size)
        now += 10_000
        assertEquals(null, repository.limitMphNear(moved))
        assertEquals(3, source.calls.size)
        assertEquals(moved, source.calls.last().first)
    }

    @Test
    fun repository_keepsCachedRoadsOnFailureAndBacksOffRetries() = runTest {
        var now = 1_000_000L
        val source = FakeSource(result = listOf(road))
        val repository = OverpassSpeedLimitRepository(source) { now }
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(1, source.calls.size)

        // TTL expired; the server fails. The previous road limit stays visible.
        now += 61_000
        source.error = IllegalStateException("overpass down")
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(2, source.calls.size)

        // Retry backoff: no new request within 10 s.
        now += 5_000
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(2, source.calls.size)

        // A null result also keeps the cached roads and counts as an attempt.
        source.error = null
        source.result = null
        now += 5_000
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(3, source.calls.size)
        now += 5_000
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(3, source.calls.size)

        // After the backoff and a successful fetch with new roads, the new limit applies.
        source.result = listOf(road.copy(maxspeedMph = 35))
        now += 5_000
        assertEquals(35, repository.limitMphNear(position))
        assertEquals(4, source.calls.size)
    }

    @Test
    fun repository_clearDropsCacheAndAllowsImmediateRefetch() = runTest {
        var now = 1_000_000L
        val source = FakeSource(result = listOf(road))
        val repository = OverpassSpeedLimitRepository(source) { now }
        assertEquals(25, repository.limitMphNear(position))
        assertEquals(1, source.calls.size)

        repository.clear()
        source.result = listOf(road.copy(maxspeedMph = 30))
        assertEquals(30, repository.limitMphNear(position))
        assertEquals(2, source.calls.size)

        // With no roads after clearing, the limit is unknown.
        repository.clear()
        source.result = emptyList()
        assertNull(repository.limitMphNear(position))
        assertEquals(3, source.calls.size)
    }
}
