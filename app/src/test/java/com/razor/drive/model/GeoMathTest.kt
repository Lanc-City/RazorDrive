package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {

    @Test
    fun distanceMiles_sanFranciscoToLosAngeles_matchesGreatCircle() {
        val sanFrancisco = GeoPoint(37.7749, -122.4194)
        val losAngeles = GeoPoint(34.0522, -118.2437)
        assertEquals(347.5, distanceMiles(sanFrancisco, losAngeles), 3.0)
    }

    @Test
    fun distanceMiles_samePoint_isZero() {
        val point = GeoPoint(37.7749, -122.4194)
        assertEquals(0.0, distanceMiles(point, point), 1e-9)
    }

    @Test
    fun distanceMiles_isSymmetricAndCloseForShortDistances() {
        val a = GeoPoint(37.7749, -122.4194)
        val b = GeoPoint(37.7955, -122.4019)
        assertEquals(distanceMiles(a, b), distanceMiles(b, a), 1e-9)
        assertEquals(1.7, distanceMiles(a, b), 0.1)
    }

    @Test
    fun drivingRoute_distanceMiles_convertsFromMeters() {
        val route = DrivingRoute(
            id = "r",
            distanceMeters = 1609.344,
            durationSeconds = 60.0,
            geometry = listOf(DefaultLocation, DefaultLocation),
        )
        assertEquals(1.0, route.distanceMiles, 1e-9)
    }

    @Test
    fun destinationPoint_north_increasesLatitudeOnly() {
        val origin = GeoPoint(37.7749, -122.4194)
        val north = destinationPoint(origin, bearingDegrees = 0.0, distanceMeters = 111.2)
        assertEquals(origin.latitude + 0.001, north.latitude, 1e-4)
        assertEquals(origin.longitude, north.longitude, 1e-9)
    }

    @Test
    fun destinationPoint_eastOnEquator_increasesLongitudeOnly() {
        val origin = GeoPoint(0.0, 0.0)
        val east = destinationPoint(origin, bearingDegrees = 90.0, distanceMeters = 111.2)
        assertEquals(0.0, east.latitude, 1e-9)
        assertEquals(0.001, east.longitude, 1e-4)
    }

    @Test
    fun destinationPoint_isAtRequestedDistanceFromOrigin() {
        val origin = GeoPoint(37.7749, -122.4194)
        for (bearing in listOf(0.0, 45.0, 135.0, 225.0, 300.0)) {
            val target = destinationPoint(origin, bearing, distanceMeters = 500.0)
            val meters = distanceMiles(origin, target) * DrivingRoute.METERS_PER_MILE
            assertEquals("bearing $bearing", 500.0, meters, 0.5)
        }
    }

    @Test
    fun destinationPoint_wrapsAcrossTheDateLine() {
        val origin = GeoPoint(0.0, 179.9999)
        val east = destinationPoint(origin, bearingDegrees = 90.0, distanceMeters = 100.0)
        assertTrue(east.longitude < 0.0)
        assertTrue(east.longitude > -180.0)
    }
}
