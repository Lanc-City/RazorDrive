package com.razor.drive.ui.map

import com.razor.drive.model.AlertDistance
import com.razor.drive.model.GeoPoint
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityAlertTrackerTest {

    private data class Target(val id: String, val location: GeoPoint)

    private val origin = GeoPoint(48.8584, 2.2945)

    /** A point near [origin] offset by the given north and east meters. */
    private fun point(northMeters: Double, eastMeters: Double = 0.0): GeoPoint = GeoPoint(
        latitude = origin.latitude + northMeters / METERS_PER_DEGREE_LATITUDE,
        longitude = origin.longitude + eastMeters / (METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(origin.latitude))),
    )

    private fun target(id: String, northMeters: Double, eastMeters: Double = 0.0): Target =
        Target(id, point(northMeters, eastMeters))

    private fun moving(
        speedMph: Float = 40f,
        headingDegrees: Float? = 0f,
        routePath: AlertRoutePath? = null,
        traveledMeters: Double = 0.0,
        offRoute: Boolean = false,
        position: GeoPoint = origin,
    ): AlertApproachContext = AlertApproachContext(
        position = position,
        speedMph = speedMph,
        headingDegrees = headingDegrees,
        routePath = routePath,
        traveledMeters = traveledMeters,
        offRoute = offRoute,
    )

    private fun ProximityAlertTracker.next(
        candidates: List<Target>,
        approach: AlertApproachContext = moving(),
        distancePreference: AlertDistance = AlertDistance.NORMAL,
        nowMillis: Long = 0L,
    ): Target? = nextAlert(
        approach = approach,
        candidates = candidates,
        distancePreference = distancePreference,
        idOf = Target::id,
        locationOf = Target::location,
        nowMillis = nowMillis,
    )

    @Test
    fun nearestItemInRange_warnsOnceAndEachItemWarnsOnce() {
        val tracker = ProximityAlertTracker()
        // At 60 mph the normal lead is about 215 m, so all three of these are in range.
        val near = target("near", 160.0)
        val closer = target("closer", 80.0)
        val far = target("far", 400.0)
        val candidates = listOf(far, near, closer)
        val approach = moving(speedMph = 60f)

        val first = tracker.next(candidates, approach, nowMillis = 1_000L)
        assertEquals("the nearest item in range warns first", "closer", first?.id)

        val second = tracker.next(candidates, approach, nowMillis = 2_000L)
        assertEquals("the other item in range can warn next", "near", second?.id)

        assertNull("an announced item never repeats on later updates", tracker.next(candidates, approach, nowMillis = 3_000L))
        assertNull("an item beyond the lead distance never warns", tracker.next(listOf(far), approach, nowMillis = 4_000L))
    }

    @Test
    fun leadDistance_isSpeedScaledAndClampedToTightBounds() {
        assertEquals("a slow car still gets the minimum 100 m lead", 100.0, AlertApproachPolicy.leadMeters(10f, AlertDistance.NORMAL), 0.01)
        val normal60 = 60.0 * 0.44704 * 8.0
        assertEquals("normal timing gives about 8 seconds at 60 mph", normal60, AlertApproachPolicy.leadMeters(60f, AlertDistance.NORMAL), 0.5)
        assertEquals("a fast car is capped at 250 m, not blocks away", 250.0, AlertApproachPolicy.leadMeters(100f, AlertDistance.NORMAL), 0.01)
        assertTrue(
            "early timing leads farther than near timing at highway speed",
            AlertApproachPolicy.leadMeters(70f, AlertDistance.EARLY) >
                AlertApproachPolicy.leadMeters(70f, AlertDistance.NEAR),
        )
    }

    @Test
    fun thresholdControlsWhenItemWarns() {
        // At 60 mph: Near is about 161 m, Normal about 215 m, and Early is capped at 250 m.
        val item = target("item", 190.0)
        val approach = moving(speedMph = 60f)

        assertNull(
            "190 m is outside the near lead at 60 mph",
            ProximityAlertTracker().next(listOf(item), approach, AlertDistance.NEAR, 1_000L),
        )
        assertEquals(
            "190 m is inside the normal lead at 60 mph",
            "item",
            ProximityAlertTracker().next(listOf(item), approach, AlertDistance.NORMAL, 2_000L)?.id,
        )
        assertNull(
            "the 250 m cap rejects an alert 300 m ahead even with early timing",
            ProximityAlertTracker().next(
                listOf(target("far", 300.0)),
                moving(speedMph = 100f),
                AlertDistance.EARLY,
                3_000L,
            ),
        )
    }

    @Test
    fun stationaryAndOneMphFixes_neverWarn() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 50.0)

        assertNull("a stopped car does not warn", tracker.next(listOf(item), moving(speedMph = 0f), nowMillis = 1_000L))
        assertNull("a 1 mph drift does not warn", tracker.next(listOf(item), moving(speedMph = 1f), nowMillis = 2_000L))
        assertEquals(
            "the same alert warns once the car is moving at 5 mph or more",
            "item",
            tracker.next(listOf(item), moving(speedMph = 5f), nowMillis = 3_000L)?.id,
        )
    }

    @Test
    fun freeDriving_headingConeRejectsSideAndBehindAlerts() {
        val approach = moving(speedMph = 60f, headingDegrees = 0f)
        val side = target("side", 20.0, 60.0) // about 72 degrees right of north
        val behind = target("behind", -60.0)
        val ahead = target("ahead", 120.0)

        assertNull(
            "an alert on a cross street to the side does not warn",
            ProximityAlertTracker().next(listOf(side), approach, nowMillis = 1_000L),
        )
        assertNull(
            "an alert behind the car does not warn",
            ProximityAlertTracker().next(listOf(behind), approach, nowMillis = 2_000L),
        )
        assertEquals(
            "an alert ahead inside the cone warns",
            "ahead",
            ProximityAlertTracker().next(listOf(ahead), approach, nowMillis = 3_000L)?.id,
        )
    }

    @Test
    fun freeDriving_headingConeBoundaryIsAboutThirtyFiveDegrees() {
        val inside = Target("inside", point(100.0, 60.0)) // about 31 degrees off north
        val outside = Target("outside", point(100.0, 80.0)) // about 39 degrees off north
        val approach = moving(speedMph = 60f, headingDegrees = 0f)

        assertNull(
            "an alert about 39 degrees off the heading is outside the cone",
            ProximityAlertTracker().next(listOf(outside), approach, nowMillis = 1_000L),
        )
        assertEquals(
            "an alert about 31 degrees off the heading is inside the cone",
            "inside",
            ProximityAlertTracker().next(listOf(inside), approach, nowMillis = 2_000L)?.id,
        )
    }

    @Test
    fun freeDriving_withoutHeading_usesDistanceWindowOnly() {
        val approach = moving(speedMph = 60f, headingDegrees = null)
        val item = target("item", 120.0)

        assertEquals(
            "a moving car with no bearing still warns inside the lead window",
            "item",
            ProximityAlertTracker().next(listOf(item), approach, nowMillis = 1_000L)?.id,
        )
    }

    @Test
    fun activeRoute_projectsAheadAndRejectsSideBehindAndFarAlerts() {
        val route = AlertRoutePath(listOf(origin, point(600.0)))
        // At 30 mph the normal lead is about 107 m, so 80 m ahead warns and 150 m ahead waits.
        val approach = moving(speedMph = 30f, routePath = route, traveledMeters = 100.0)
        val onRouteAhead = target("on-route", 180.0)
        val roadsideNear = target("roadside", 180.0, 20.0)
        val parallelRoad = target("parallel", 180.0, 70.0)
        val behind = target("behind", 60.0)
        val beyondLead = target("beyond", 280.0)

        assertNull(
            "an alert on a parallel road outside the corridor is rejected",
            ProximityAlertTracker().next(listOf(parallelRoad), approach, nowMillis = 1_000L),
        )
        assertNull(
            "an alert behind the route progress is rejected",
            ProximityAlertTracker().next(listOf(behind), approach, nowMillis = 2_000L),
        )
        assertNull(
            "an alert farther ahead than the speed-scaled lead is rejected",
            ProximityAlertTracker().next(listOf(beyondLead), approach, nowMillis = 3_000L),
        )
        assertEquals(
            "an alert slightly off the line but inside the corridor can warn",
            "roadside",
            ProximityAlertTracker().next(listOf(roadsideNear), approach, nowMillis = 4_000L)?.id,
        )
        assertEquals(
            "an alert on the route ahead warns",
            "on-route",
            ProximityAlertTracker().next(listOf(onRouteAhead), approach, nowMillis = 5_000L)?.id,
        )
    }

    @Test
    fun activeRoute_leadGrowsWithSpeed() {
        val route = AlertRoutePath(listOf(origin, point(600.0)))
        val item = target("ahead", 280.0) // 180 m ahead of the current route progress

        assertNull(
            "180 m ahead is outside the 107 m lead at 30 mph",
            ProximityAlertTracker().next(
                listOf(item),
                moving(speedMph = 30f, routePath = route, traveledMeters = 100.0),
                nowMillis = 1_000L,
            ),
        )
        assertEquals(
            "180 m ahead is inside the 215 m lead at 60 mph",
            "ahead",
            ProximityAlertTracker().next(
                listOf(item),
                moving(speedMph = 60f, routePath = route, traveledMeters = 100.0),
                nowMillis = 2_000L,
            )?.id,
        )
    }

    @Test
    fun activeRoute_stationaryAtStartDoesNotWarn() {
        val route = AlertRoutePath(listOf(origin, point(600.0)))
        val item = target("ahead", 80.0)

        assertNull(
            "an alert ahead does not fire while the car is stationary at the route start",
            ProximityAlertTracker().next(
                listOf(item),
                moving(speedMph = 0f, routePath = route, traveledMeters = 0.0),
                nowMillis = 1_000L,
            ),
        )
    }

    @Test
    fun offRoute_usesFreeDrivingHeadingInsteadOfTheOldRoute() {
        val route = AlertRoutePath(listOf(origin, point(600.0)))
        // Heading east while off the old northbound route: the old route's alert is to the side.
        val approach = moving(speedMph = 40f, headingDegrees = 90f, routePath = route, traveledMeters = 100.0, offRoute = true)
        val onOldRoute = target("old-route", 150.0)
        val onCurrentStreet = target("current-street", 0.0, 90.0)

        assertNull(
            "an alert on the old route is ignored while off-route and heading away from it",
            ProximityAlertTracker().next(listOf(onOldRoute), approach, nowMillis = 1_000L),
        )
        assertEquals(
            "an alert ahead on the street the car actually drives warns while off-route",
            "current-street",
            ProximityAlertTracker().next(listOf(onCurrentStreet), approach, nowMillis = 2_000L)?.id,
        )
    }

    @Test
    fun leavingItemFarBehind_forgetsItSoTheNextApproachWarns() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 150.0)
        val approach = moving(speedMph = 60f)

        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 0L)?.id)
        assertNull("staying near must not repeat the warning", tracker.next(listOf(item), approach, nowMillis = 10_000L))

        tracker.next(listOf(item), moving(speedMph = 60f, position = point(1_500.0)), nowMillis = 20_000L)
        assertEquals("a new approach after leaving warns again", "item", tracker.next(listOf(item), approach, nowMillis = 30_000L)?.id)
    }

    @Test
    fun cooldownExpiry_forgetsItemEvenWithoutLeaving() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 120.0)
        val approach = moving(speedMph = 60f)

        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 0L)?.id)
        assertNull(
            "still remembered just before the cooldown ends",
            tracker.next(listOf(item), approach, nowMillis = ProximityAlertTracker.COOLDOWN_MILLIS - 1),
        )
        assertEquals(
            "remembered only until the cooldown ends",
            "item",
            tracker.next(listOf(item), approach, nowMillis = ProximityAlertTracker.COOLDOWN_MILLIS)?.id,
        )
    }

    @Test
    fun itemNoLongerAmongCandidates_isForgotten() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 120.0)
        val approach = moving(speedMph = 60f)

        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 0L)?.id)
        assertNull(tracker.next(listOf(item), approach, nowMillis = 10_000L))
        // The alert leaves the feed (expired or filtered out) and later comes back near the driver.
        assertNull(tracker.next(emptyList(), approach, nowMillis = 20_000L))
        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 30_000L)?.id)
    }

    @Test
    fun clear_forgetsAnnouncedItems() {
        val tracker = ProximityAlertTracker()
        val item = target("item", 120.0)
        val approach = moving(speedMph = 60f)

        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 0L)?.id)
        tracker.clear()
        assertEquals("item", tracker.next(listOf(item), approach, nowMillis = 10L)?.id)
    }

    private companion object {
        const val METERS_PER_DEGREE_LATITUDE = 111_320.0
    }
}
