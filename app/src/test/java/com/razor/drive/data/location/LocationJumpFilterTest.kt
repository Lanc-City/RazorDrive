package com.razor.drive.data.location

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.destinationPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationJumpFilterTest {

    private val origin = GeoPoint(37.7749, -122.4194)
    private fun north(meters: Double): GeoPoint = destinationPoint(origin, 0.0, meters)

    @Test
    fun firstFix_isAlwaysAccepted() {
        val filter = LocationJumpFilter()

        assertTrue(filter.accept(north(0.0), accuracyMeters = 5.0, speedMetersPerSecond = 0.0, elapsedMillis = 1_000L))
        assertEquals(0, filter.dropped)
    }

    @Test
    fun impossibleJump_isDroppedUntilTheGiveUpTime() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 5.0, 0.0, 1_000L))

        // 300 m in one second at a reported standstill cannot be driving.
        assertFalse(filter.accept(north(300.0), 5.0, 0.0, 2_000L))
        assertEquals(1, filter.dropped)
        assertFalse(filter.accept(north(600.0), 5.0, 0.0, 3_000L))
        assertEquals(2, filter.dropped)

        // After the give-up window the next fix is taken whatever it says, for example out of a tunnel.
        assertTrue(filter.accept(north(900.0), 5.0, 0.0, 6_000L))
        assertEquals(0, filter.dropped)
    }

    @Test
    fun believableMove_atReportedSpeed_isAccepted() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 5.0, 12.0, 1_000L))
        // 14 m in one second at 12 m/s (27 mph): 4 m beyond the accuracy slack, well inside fastest().
        assertTrue(filter.accept(north(14.0), 5.0, 12.0, 2_000L))
        assertEquals(0, filter.dropped)
    }

    @Test
    fun accuracyCircles_widenTheSlackForRoughFixes() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 40.0, 0.0, 1_000L))
        // 90 m in one second between two 40 m fixes: 10 m beyond the slack, still within 20 m/s.
        assertTrue(filter.accept(north(90.0), 40.0, 0.0, 2_000L))
        // A 300 m jump between the same fixes is far beyond the slack and the believable speed.
        assertFalse(filter.accept(north(400.0), 40.0, 0.0, 2_000L))
    }

    @Test
    fun sharperFixInsideARoughFixCircle_isTakenAsGpsSettling() {
        val filter = LocationJumpFilter()
        // A phone-mast guess 300 m off, then a sharp GPS fix 200 m away one second later.
        assertTrue(filter.accept(north(0.0), 300.0, null, 1_000L))
        assertTrue(filter.accept(north(200.0), 8.0, 0.0, 2_000L))
        assertEquals(0, filter.dropped)
    }

    @Test
    fun usableGpsFix_replacesANetworkGuessAtOnce() {
        val filter = LocationJumpFilter()
        // A phone-mast guess 600 m off with a large 1500 m accuracy circle anchors the filter.
        assertTrue(filter.accept(north(0.0), 1500.0, null, 1_000L, fromGps = false))
        // The first real GPS fix 600 m away is kept at once, not held back until the give-up time.
        assertTrue(filter.accept(north(600.0), 8.0, 0.0, 2_000L, fromGps = true))
        assertEquals(0, filter.dropped)
        // The GPS fix is now the anchor: a bad GPS jump in the next second is still dropped.
        assertFalse(filter.accept(north(1200.0), 8.0, 0.0, 3_000L, fromGps = true))
        assertEquals(1, filter.dropped)
    }

    @Test
    fun roughGpsFix_doesNotReplaceANetworkGuess() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 30.0, null, 1_000L, fromGps = false))
        // A 300 m jump with a 150 m accuracy claim is not a usable GPS fix; it waits for give-up.
        assertFalse(filter.accept(north(300.0), 150.0, 0.0, 2_000L, fromGps = true))
        assertEquals(1, filter.dropped)
    }

    @Test
    fun unknownSpeed_allowsFastMotorwayDriving() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 5.0, null, 1_000L))
        // 40 m in one second (about 90 mph) with no reported speed is believable.
        assertTrue(filter.accept(north(40.0), 5.0, null, 2_000L))
    }

    @Test
    fun reset_forgetsTheLastKeptFix() {
        val filter = LocationJumpFilter()
        assertTrue(filter.accept(north(0.0), 5.0, 0.0, 1_000L))
        assertFalse(filter.accept(north(500.0), 5.0, 0.0, 2_000L))

        filter.reset()

        assertTrue(filter.accept(north(500.0), 5.0, 0.0, 2_000L))
        assertEquals(0, filter.dropped)
    }
}
