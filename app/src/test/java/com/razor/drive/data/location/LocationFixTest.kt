package com.razor.drive.data.location

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.UserLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationFixTest {

    @Test
    fun locationFixOf_convertsSpeedToMphAndKeepsAccuracyAndHeading() {
        val fix = locationFixOf(
            latitude = 48.8584,
            longitude = 2.2945,
            accuracyMeters = 6.5f,
            speedMetersPerSecond = 10f,
            bearingDegrees = 405f,
        )

        assertNotNull(fix)
        assertEquals(GeoPoint(48.8584, 2.2945), fix!!.coordinate)
        assertEquals(6.5f, fix.accuracyMeters, 0f)
        assertEquals(22.369f, fix.speedMph, 0.01f)
        assertEquals(45f, fix.headingDegrees!!, 0.001f)
    }

    @Test
    fun locationFixOf_missingValues_becomeZeroSpeedAndNullHeading() {
        val fix = locationFixOf(
            latitude = 48.8584,
            longitude = 2.2945,
            accuracyMeters = null,
            speedMetersPerSecond = null,
            bearingDegrees = null,
        )!!

        assertEquals(0f, fix.accuracyMeters, 0f)
        assertEquals(0f, fix.speedMph, 0f)
        assertNull(fix.headingDegrees)
    }

    @Test
    fun locationFixOf_ignoresNonFiniteAndNegativeValues() {
        val fix = locationFixOf(
            latitude = 48.8584,
            longitude = 2.2945,
            accuracyMeters = Float.NaN,
            speedMetersPerSecond = -3f,
            bearingDegrees = Float.NaN,
        )!!

        assertEquals(0f, fix.accuracyMeters, 0f)
        assertEquals(0f, fix.speedMph, 0f)
        assertNull(fix.headingDegrees)
    }

    @Test
    fun locationFixOf_invalidCoordinates_returnsNull() {
        assertNull(locationFixOf(95.0, 0.0, 5f, 1f, 10f))
        assertNull(locationFixOf(0.0, 181.0, 5f, 1f, 10f))
        assertNull(locationFixOf(Double.NaN, 0.0, 5f, 1f, 10f))
    }

    @Test
    fun locationFixOf_dropsRoughBearingButKeepsAccurateOrUnknownBearing() {
        val rough = locationFixOf(48.8584, 2.2945, 5f, 10f, 90f, bearingAccuracyDegrees = 60f)!!
        assertNull("a bearing the phone rates 60 degrees off must not be trusted", rough.headingDegrees)

        val accurate = locationFixOf(48.8584, 2.2945, 5f, 10f, 90f, bearingAccuracyDegrees = 10f)!!
        assertEquals(90f, accurate.headingDegrees!!, 0.001f)

        val unknown = locationFixOf(48.8584, 2.2945, 5f, 10f, 90f, bearingAccuracyDegrees = null)!!
        assertEquals("a phone that gives no bearing accuracy keeps the bearing", 90f, unknown.headingDegrees!!, 0.001f)
    }

    @Test
    fun userLocation_showsHeadingOnlyWithBearingAndDrivingSpeed() {
        val base = UserLocation(coordinate = GeoPoint(48.8584, 2.2945))

        assertFalse(base.showsHeading)
        assertFalse(base.copy(headingDegrees = 90f, speedMph = 0f).showsHeading)
        assertFalse(base.copy(headingDegrees = 90f, speedMph = 2.9f).showsHeading)
        assertTrue(base.copy(headingDegrees = 90f, speedMph = 3f).showsHeading)
        assertTrue(base.copy(headingDegrees = 90f, speedMph = 35f).showsHeading)
        assertFalse(base.copy(headingDegrees = null, speedMph = 35f).showsHeading)
    }
}
