package com.razor.drive.ui.map

import com.razor.drive.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProximityAlertTrackerTest {

    private data class Target(val id: String, val location: GeoPoint)

    private val origin = GeoPoint(48.8584, 2.2945)

    /** A point [meters] north of [origin]. */
    private fun north(meters: Double): GeoPoint =
        GeoPoint(origin.latitude + meters / METERS_PER_DEGREE_LATITUDE, origin.longitude)

    private fun target(id: String, meters: Double): Target = Target(id, north(meters))

    private fun ProximityAlertTracker.next(
        candidates: List<Target>,
        thresholdMeters: Double,
        nowMillis: Long,
        position: GeoPoint = origin,
    ): Target? = nextAlert(
        position = position,
        candidates = candidates,
        thresholdMeters = thresholdMeters,
        idOf = Target::id,
        locationOf = Target::location,
        nowMillis = nowMillis,
    )

    @Test
    fun nearestItemInRange_warnsOnceAndEachItemWarnsOnce() {
        val tracker = ProximityAlertTracker()
        val near = target("near", 300.0)
        val closer = target("closer", 150.0)
        val far = target("far", 900.0)
        val candidates = listOf(far, near, closer)

        val first = tracker.next(candidates, thresholdMeters = 650.0, nowMillis = 1_000L)
        assertEquals("the nearest item in range warns first", "closer", first?.id)

        val second = tracker.next(candidates, thresholdMeters = 650.0, nowMillis = 2_000L)
        assertEquals("the other item in range can warn next", "near", second?.id)

        assertNull("an announced item never repeats on later updates", tracker.next(candidates, 650.0, 3_000L))
        assertNull("an item beyond the threshold never warns", tracker.next(listOf(far), 650.0, 4_000L))
    }

    @Test
    fun thresholdControlsWhenItemWarns() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 700.0)

        assertNull("700 m is outside the normal 650 m threshold", tracker.next(listOf(item), 650.0, 1_000L))
        assertNull("700 m is outside the near 400 m threshold", tracker.next(listOf(item), 400.0, 2_000L))
        assertEquals("700 m is inside the early 800 m threshold", "item", tracker.next(listOf(item), 800.0, 3_000L)?.id)
    }

    @Test
    fun leavingItemFarBehind_forgetsItSoTheNextApproachWarns() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 300.0)

        assertEquals("item", tracker.next(listOf(item), 650.0, 0L)?.id)
        assertNull("staying near must not repeat the warning", tracker.next(listOf(item), 650.0, 10_000L))

        tracker.next(listOf(item), 650.0, 20_000L, position = north(3_000.0))
        assertEquals("a new approach after leaving warns again", "item", tracker.next(listOf(item), 650.0, 30_000L)?.id)
    }

    @Test
    fun cooldownExpiry_forgetsItemEvenWithoutLeaving() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 300.0)

        assertEquals("item", tracker.next(listOf(item), 650.0, 0L)?.id)
        assertNull(
            "still remembered just before the cooldown ends",
            tracker.next(listOf(item), 650.0, ProximityAlertTracker.COOLDOWN_MILLIS - 1),
        )
        assertEquals(
            "remembered only until the cooldown ends",
            "item",
            tracker.next(listOf(item), 650.0, ProximityAlertTracker.COOLDOWN_MILLIS)?.id,
        )
    }

    @Test
    fun itemNoLongerAmongCandidates_isForgotten() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 300.0)

        assertEquals("item", tracker.next(listOf(item), 650.0, 0L)?.id)
        assertNull(tracker.next(listOf(item), 650.0, 10_000L))
        // The alert leaves the feed (expired or filtered out) and later comes back near the driver.
        assertNull(tracker.next(emptyList(), 650.0, 20_000L))
        assertEquals("item", tracker.next(listOf(item), 650.0, 30_000L)?.id)
    }

    @Test
    fun clear_forgetsAnnouncedItems() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 300.0)

        assertEquals("item", tracker.next(listOf(item), 650.0, 0L)?.id)
        tracker.clear()
        assertEquals("item", tracker.next(listOf(item), 650.0, 10L)?.id)
    }

    private companion object {
        const val METERS_PER_DEGREE_LATITUDE = 111_320.0
    }
}
