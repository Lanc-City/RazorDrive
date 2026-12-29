package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedLimitTest {

    @Test
    fun parseMph_keepsExplicitMphValues() {
        assertEquals(25, SpeedLimitParser.parseMph("25 mph"))
        assertEquals(65, SpeedLimitParser.parseMph(" 65 MPH "))
        assertEquals(15, SpeedLimitParser.parseMph("15mp/h"))
        assertEquals(45, SpeedLimitParser.parseMph("45 mi/h"))
    }

    @Test
    fun parseMph_convertsMetricAndKnotValuesToWholeMph() {
        assertEquals(31, SpeedLimitParser.parseMph("50 km/h"))
        assertEquals(31, SpeedLimitParser.parseMph("50 kmh"))
        assertEquals(37, SpeedLimitParser.parseMph("60 kph"))
        assertEquals(19, SpeedLimitParser.parseMph("30 km/h"))
        assertEquals(12, SpeedLimitParser.parseMph("10 knots"))
        assertEquals(23, SpeedLimitParser.parseMph("20 kn"))
        assertEquals(31, SpeedLimitParser.parseMph("50km/h"))
    }

    @Test
    fun parseMph_readsBareNumbersAsUsMph() {
        assertEquals(30, SpeedLimitParser.parseMph("30"))
        assertEquals(55, SpeedLimitParser.parseMph("55.0"))
        assertEquals(8, SpeedLimitParser.parseMph("7.5"))
    }

    @Test
    fun parseMph_rejectsNonNumericAndImplausibleValues() {
        assertNull(SpeedLimitParser.parseMph(null))
        assertNull(SpeedLimitParser.parseMph(""))
        assertNull(SpeedLimitParser.parseMph("   "))
        assertNull(SpeedLimitParser.parseMph("none"))
        assertNull(SpeedLimitParser.parseMph("signals"))
        assertNull(SpeedLimitParser.parseMph("variable"))
        assertNull(SpeedLimitParser.parseMph("walk"))
        assertNull(SpeedLimitParser.parseMph("0"))
        assertNull(SpeedLimitParser.parseMph("0 mph"))
        assertNull(SpeedLimitParser.parseMph("-25 mph"))
        assertNull(SpeedLimitParser.parseMph("abc"))
        assertNull(SpeedLimitParser.parseMph("25 parsecs"))
        assertNull(SpeedLimitParser.parseMph("201 mph"))
        assertNull(SpeedLimitParser.parseMph("999 km/h"))
    }

    @Test
    fun nearestLimitMph_picksTheClosestRoadInsideTheMatchDistance() {
        val position = GeoPoint(37.7749, -122.4194)
        val farRoad = SpeedLimitRoad(
            id = 1,
            maxspeedMph = 55,
            geometry = listOf(GeoPoint(37.7759, -122.4194), GeoPoint(37.7770, -122.4194)),
        )
        val nearRoad = SpeedLimitRoad(
            id = 2,
            maxspeedMph = 25,
            geometry = listOf(GeoPoint(37.7749, -122.4200), GeoPoint(37.7749, -122.4190)),
        )
        assertEquals(25, SpeedLimitParser.nearestLimitMph(position, listOf(farRoad, nearRoad)))
        assertEquals(25, SpeedLimitParser.nearestLimitMph(position, listOf(nearRoad)))
    }

    @Test
    fun nearestLimitMph_returnsNullWhenEveryRoadIsTooFarAwayOrListIsEmpty() {
        val position = GeoPoint(37.7749, -122.4194)
        // About 111 m north, well beyond the 35 m match distance.
        val tooFar = SpeedLimitRoad(
            id = 1,
            maxspeedMph = 25,
            geometry = listOf(GeoPoint(37.7759, -122.4194), GeoPoint(37.7770, -122.4194)),
        )
        assertNull(SpeedLimitParser.nearestLimitMph(position, listOf(tooFar)))
        assertNull(SpeedLimitParser.nearestLimitMph(position, emptyList()))
    }

    @Test
    fun distanceToSegment_projectsOntoSegmentAndClampsToEndpoints() {
        val metersPerDegreeLat = 111_320.0
        val start = GeoPoint(37.7749, -122.4194)
        val end = GeoPoint(37.7749, -122.4100)
        // 10 m north of the segment midpoint.
        val midpointLongitude = (start.longitude + end.longitude) / 2.0
        val aboveMiddle = GeoPoint(start.latitude + 10.0 / metersPerDegreeLat, midpointLongitude)
        val middleDistance = SpeedLimitParser.distanceToSegmentMeters(aboveMiddle, start, end)
        assertEquals(10.0, middleDistance, 0.2)

        // Beyond the start point: nearest point is the segment start.
        val beyondStart = GeoPoint(start.latitude + 10.0 / metersPerDegreeLat, start.longitude - 0.001)
        val expected = kotlin.math.hypot(10.0, 0.001 * metersPerDegreeLat * kotlin.math.cos(Math.toRadians(start.latitude)))
        assertEquals(expected, SpeedLimitParser.distanceToSegmentMeters(beyondStart, start, end), 0.5)
    }

    @Test
    fun distanceToPath_handlesEmptySinglePointAndPolylinePaths() {
        val position = GeoPoint(37.7749, -122.4194)
        assertEquals(Double.MAX_VALUE, SpeedLimitParser.distanceToPathMeters(position, emptyList()), 0.0)

        // A single point about 11 m north.
        val nearby = GeoPoint(37.7749 + 0.0001, -122.4194)
        val single = SpeedLimitParser.distanceToPathMeters(position, listOf(nearby))
        assertTrue("single point path should be about 11 m, was $single", single in 8.0..14.0)

        // A two-segment L-shaped path passing close to the position.
        val path = listOf(
            GeoPoint(37.7749, -122.4200),
            GeoPoint(37.7749, -122.4190),
            GeoPoint(37.7760, -122.4190),
        )
        assertTrue(SpeedLimitParser.distanceToPathMeters(position, path) < 1.0)
    }
}
