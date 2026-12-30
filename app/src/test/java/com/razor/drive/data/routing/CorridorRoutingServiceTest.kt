package com.razor.drive.data.routing

import com.razor.drive.FakeRoutingService
import com.razor.drive.FakeTrafficRouteSource
import com.razor.drive.testPlace
import com.razor.drive.model.CorridorTrafficSpan
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RoadRestriction
import com.razor.drive.model.RoutePreferences
import com.razor.drive.model.RoutePreview
import com.razor.drive.model.RouteStep
import com.razor.drive.model.TrafficCorridor
import com.razor.drive.model.TrafficFlow
import com.razor.drive.model.RouteProgressTracker
import com.razor.drive.ui.map.routeBadges
import com.razor.drive.ui.search.formatDuration
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CorridorRoutingServiceTest {

    private val origin = GeoPoint(latitude = 37.7749, longitude = -122.4194)
    private val corner = offsetNorth(origin, 500.0)
    private val destination = offsetEast(corner, 700.0)

    private fun offsetNorth(point: GeoPoint, meters: Double): GeoPoint =
        GeoPoint(point.latitude + meters / 111_194.93, point.longitude)

    private fun offsetEast(point: GeoPoint, meters: Double): GeoPoint = GeoPoint(
        point.latitude,
        point.longitude + meters / (111_194.93 * Math.cos(Math.toRadians(point.latitude))),
    )

    private val corridorGeometry = listOf(origin, corner, destination)

    private val corridor = TrafficCorridor(
        id = "corridor-0",
        distanceMeters = 1200.0,
        durationSeconds = 150.0,
        geometry = corridorGeometry,
        traffic = listOf(CorridorTrafficSpan(0.0, 1200.0, TrafficFlow.MODERATE, 22.0)),
        restrictions = listOf(RoadRestriction("Road may be closed", corner, isClosure = true)),
        summary = "Market St",
    )

    private fun turnRoute(
        id: String = "turn-0",
        street: String = "Market Street",
        turnLocation: GeoPoint = corner,
        geometry: List<GeoPoint> = corridorGeometry,
    ): DrivingRoute = DrivingRoute(
        id = id,
        distanceMeters = 1200.0,
        durationSeconds = 120.0,
        geometry = geometry,
        steps = listOf(
            RouteStep("step-0", "Head out on $street", ManeuverIcon.STRAIGHT, geometry.first(), 500.0, 50.0, street),
            RouteStep("step-1", "Turn right onto 2nd Street", ManeuverIcon.RIGHT, turnLocation, 700.0, 70.0, "2nd Street"),
            RouteStep("step-2", "Arrive at destination", ManeuverIcon.ARRIVE, geometry.last(), 0.0, 0.0, ""),
        ),
    )

    private fun service(
        source: FakeTrafficRouteSource = FakeTrafficRouteSource(corridors = listOf(corridor)),
        osrm: FakeRoutingService = FakeRoutingService(routes = listOf(turnRoute())),
        valhalla: FakeRoutingService = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0", street = "Valhalla Street"))),
        corridorTimeoutMillis: Long = 12_500L,
        corridorAllowed: suspend () -> Boolean = { true },
    ) = CorridorRoutingService(
        corridorSource = source,
        osrm = osrm,
        valhalla = valhalla,
        corridorTimeoutMillis = corridorTimeoutMillis,
        corridorAllowed = corridorAllowed,
    )

    @Test
    fun corridorWithMatchingOsrmRoute_usesCorridorLineTimeTrafficAndClosure() = runTest {
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))
        val osrm = FakeRoutingService(routes = listOf(turnRoute()))
        val valhalla = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0")))

        val routes = service(source, osrm, valhalla).drivingRoutes(origin, destination)

        val route = routes.single()
        assertTrue(route.trafficAware)
        assertEquals("corridor-0", route.id)
        assertEquals("live corridor distance", 1200.0, route.distanceMeters, 0.0)
        assertEquals("live corridor time", 150.0, route.durationSeconds, 0.0)
        assertEquals(corridorGeometry, route.geometry)
        assertEquals(corridor.traffic, route.traffic)
        assertEquals(corridor.restrictions, route.restrictions)
        assertEquals(listOf("step-0", "step-1", "step-2"), route.steps.map { it.id })
        assertEquals("OSRM street names stay on the steps", "Market Street", route.steps[0].roadName)
        assertEquals(500.0, route.steps[0].distanceMeters, 2.0)
        assertEquals(700.0, route.steps[1].distanceMeters, 2.0)
        assertEquals(0.0, route.steps[2].distanceMeters, 0.0)
        assertEquals(corner, route.steps[1].location)
        assertEquals(1, source.calls.size)
        assertEquals(1, osrm.calls.size)
        assertEquals("Valhalla is asked for alternatives too", 1, valhalla.calls.size)
        assertEquals(RoutePreferences(), valhalla.routePreferences.single())
    }

    @Test
    fun alignedRoute_offRouteCheckAndTurnCalloutFollowTheCorridor() = runTest {
        // The turn maneuver sits 6 m off the corridor corner. It must snap onto the corridor.
        val shiftedCorner = offsetEast(corner, 6.0)
        val route = service(
            osrm = FakeRoutingService(
                routes = listOf(turnRoute(turnLocation = shiftedCorner)),
            ),
        ).drivingRoutes(origin, destination).single()

        assertEquals("turn point snaps to the corridor corner", corner, route.steps[1].location)
        assertEquals(corridorGeometry, route.geometry)

        val approaching = RouteProgressTracker(route).update(offsetNorth(corner, -10.0), speedMph = 0f)
        assertEquals(1, approaching.stepIndex)
        assertEquals("10 m before the turn", 10.0, approaching.distanceToStepMeters, 2.0)
        assertEquals("on the corridor line", 0.0, approaching.distanceFromRouteMeters, 0.5)
        assertEquals("incoming road runs north", 0.0, approaching.maneuverEntryHeadingDegrees!!, 1.0)
        assertEquals("outgoing road runs east", 90.0, approaching.maneuverExitHeadingDegrees!!, 1.0)
        assertEquals(-10.0, approaching.maneuverOvershootMeters, 1.0)

        val offRoute = RouteProgressTracker(route).update(offsetEast(offsetNorth(origin, 250.0), 60.0), speedMph = 0f)
        assertEquals("off-route distance is measured from the corridor", 60.0, offRoute.distanceFromRouteMeters, 1.0)
    }

    @Test
    fun maneuverInsideACorridorSegment_isInsertedAsAVertex() = runTest {
        val straightEnd = offsetNorth(origin, 1000.0)
        val midStep = offsetNorth(origin, 300.0)
        val straightCorridor = TrafficCorridor(
            id = "straight",
            distanceMeters = 1000.0,
            durationSeconds = 120.0,
            geometry = listOf(origin, straightEnd),
        )
        val route = DrivingRoute(
            id = "osrm-0",
            distanceMeters = 1000.0,
            durationSeconds = 100.0,
            geometry = listOf(origin, midStep, straightEnd),
            steps = listOf(
                RouteStep("step-0", "Head north", ManeuverIcon.STRAIGHT, origin, 300.0, 30.0, "Market Street"),
                RouteStep("step-1", "Continue north", ManeuverIcon.STRAIGHT, midStep, 700.0, 70.0, "Market Street"),
                RouteStep("step-2", "Arrive at destination", ManeuverIcon.ARRIVE, straightEnd, 0.0, 0.0, ""),
            ),
        )

        val aligned = service(
            source = FakeTrafficRouteSource(corridors = listOf(straightCorridor)),
            osrm = FakeRoutingService(routes = listOf(route)),
            valhalla = FakeRoutingService(),
        ).drivingRoutes(origin, straightEnd).single()

        assertEquals("projected maneuver becomes a corridor vertex", 3, aligned.geometry.size)
        assertEquals(midStep.latitude, aligned.steps[1].location.latitude, 1e-5)
        assertEquals(midStep.longitude, aligned.steps[1].location.longitude, 1e-5)
        assertEquals(300.0, aligned.steps[0].distanceMeters, 2.0)
        assertEquals(700.0, aligned.steps[1].distanceMeters, 2.0)
        val progress = RouteProgressTracker(aligned).update(offsetNorth(origin, 290.0), speedMph = 0f)
        assertEquals(1, progress.stepIndex)
        assertEquals(10.0, progress.distanceToStepMeters, 2.0)
    }

    @Test
    fun osrmFailure_fallsBackToValhallaManeuversOnTheCorridor() = runTest {
        val osrm = FakeRoutingService(error = IOException("OSRM offline"))
        val valhalla = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0", street = "Valhalla Street")))
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))

        val route = service(source, osrm, valhalla).drivingRoutes(origin, destination).single()

        assertEquals(1, osrm.calls.size)
        assertEquals("Valhalla runs after OSRM fails", 1, valhalla.calls.size)
        assertEquals("Valhalla Street", route.steps[0].roadName)
        assertEquals(corridorGeometry, route.geometry)
        assertEquals(150.0, route.durationSeconds, 0.0)
        assertTrue(route.trafficAware)
    }

    @Test
    fun osrmRouteOnAnotherPath_keepsCorridorWithValhallaAndOsrmAlternative() = runTest {
        val farGeometry = corridorGeometry.map { offsetNorth(it, 500.0) }
        val farTurn = turnRoute(turnLocation = offsetNorth(corner, 500.0), geometry = farGeometry)
        val osrm = FakeRoutingService(routes = listOf(farTurn))
        val valhalla = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0", street = "Valhalla Street")))
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))

        val routes = service(source, osrm, valhalla).drivingRoutes(origin, destination)

        assertEquals("corridor route and the distinct OSRM alternative are both offered", 2, routes.size)
        val live = routes.first { it.trafficAware }
        assertEquals("corridor-0", live.id)
        assertEquals("Valhalla Street", live.steps[0].roadName)
        assertEquals(corridorGeometry, live.geometry)
        assertEquals(150.0, live.durationSeconds, 0.0)
        assertEquals(farTurn, routes.first { !it.trafficAware })
        assertEquals(1, osrm.calls.size)
        assertEquals(1, valhalla.calls.size)
    }

    @Test
    fun corridorFailure_mergesDirectOsrmAndValhallaRoutes() = runTest {
        val source = FakeTrafficRouteSource(error = IOException("HTTP 429 from www.google.com"))
        val direct = turnRoute()
        val osrm = FakeRoutingService(routes = listOf(direct))
        val valhalla = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0")))

        val routes = service(source, osrm, valhalla).drivingRoutes(origin, destination)

        assertEquals(listOf(direct), routes)
        assertEquals(1, source.calls.size)
        assertEquals("Valhalla is asked for alternatives even without a corridor", 1, valhalla.calls.size)
        assertFalse(routes.single().trafficAware)
    }

    @Test
    fun corridorTimeout_fallsBackToDirectOsrm() = runTest {
        val slowSource = object : TrafficRouteSource {
            override suspend fun corridors(
                origin: GeoPoint,
                destination: GeoPoint,
                preferences: RoutePreferences,
            ): List<TrafficCorridor> {
                delay(10_000)
                return listOf(corridor)
            }
        }
        val direct = turnRoute()
        val osrm = FakeRoutingService(routes = listOf(direct))
        val valhalla = FakeRoutingService()
        val slowService = CorridorRoutingService(
            corridorSource = slowSource,
            osrm = osrm,
            valhalla = valhalla,
            corridorTimeoutMillis = 100L,
        )

        val routes = slowService.drivingRoutes(origin, destination)

        assertEquals(listOf(direct), routes)
        assertEquals("Valhalla is still asked after a corridor timeout", 1, valhalla.calls.size)
    }

    @Test
    fun corridorSlowerThanFourSeconds_isStillUsed() = runTest {
        val slowSource = object : TrafficRouteSource {
            override suspend fun corridors(
                origin: GeoPoint,
                destination: GeoPoint,
                preferences: RoutePreferences,
            ): List<TrafficCorridor> {
                delay(5_000)
                return listOf(corridor)
            }
        }
        val osrm = FakeRoutingService(routes = listOf(turnRoute().copy(durationSeconds = 255.0)))
        val routes = CorridorRoutingService(
            corridorSource = slowSource,
            osrm = osrm,
            valhalla = FakeRoutingService(),
        ).drivingRoutes(origin, destination)

        val route = routes.single()
        assertTrue(route.trafficAware)
        assertEquals("corridor time is kept after a slow two-request Google lookup", 150.0, route.durationSeconds, 0.0)
    }

    @Test
    fun corridorEmptyAndOsrmFails_usesValhallaFallback() = runTest {
        val source = FakeTrafficRouteSource(corridors = emptyList())
        val osrm = FakeRoutingService(error = IOException("OSRM offline"))
        val valhallaRoute = turnRoute(id = "valhalla-0", street = "Valhalla Street")
        val valhalla = FakeRoutingService(routes = listOf(valhallaRoute))

        val routes = service(source, osrm, valhalla).drivingRoutes(origin, destination)

        assertEquals(listOf(valhallaRoute), routes)
        assertEquals(1, valhalla.calls.size)
    }

    @Test
    fun corridorDisabled_skipsGoogleAndUsesOsrm() = runTest {
        val source = FakeTrafficRouteSource(error = IOException("must not be called"))
        val direct = turnRoute()
        val osrm = FakeRoutingService(routes = listOf(direct))
        val valhalla = FakeRoutingService()
        val preferences = RoutePreferences(avoidHighways = true)

        val routes = service(
            source = source,
            osrm = osrm,
            valhalla = valhalla,
            corridorAllowed = { false },
        ).drivingRoutes(origin, destination, preferences = preferences)

        assertEquals(listOf(direct), routes)
        assertTrue("Use without Google must skip the Google corridor", source.calls.isEmpty())
        assertEquals(preferences, osrm.routePreferences.single())
        assertEquals(preferences, valhalla.routePreferences.single())
    }

    @Test
    fun noTurnByTurnSourceAvailable_keepsCorridorRouteWithoutSteps() = runTest {
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))
        val osrm = FakeRoutingService(error = IOException("OSRM offline"))
        val valhalla = FakeRoutingService(error = IOException("Valhalla offline"))

        val route = service(source, osrm, valhalla).drivingRoutes(origin, destination).single()

        assertEquals("corridor-0", route.id)
        assertTrue(route.trafficAware)
        assertTrue(route.steps.isEmpty())
        assertEquals(corridorGeometry, route.geometry)
        assertEquals(150.0, route.durationSeconds, 0.0)
        assertEquals(corridor.traffic, route.traffic)
        assertEquals(corridor.restrictions, route.restrictions)
    }

    @Test
    fun corridorAndTurnPathsDiffer_keepsBothCorridorAndDirectRoute() = runTest {
        val farGeometry = corridorGeometry.map { offsetNorth(it, 900.0) }
        val direct = turnRoute(turnLocation = offsetNorth(corner, 900.0), geometry = farGeometry)
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))
        val osrm = FakeRoutingService(routes = listOf(direct))
        val valhalla = FakeRoutingService(routes = listOf(direct.copy(id = "valhalla-0")))

        val routes = service(source, osrm, valhalla).drivingRoutes(origin, destination)

        assertEquals(2, routes.size)
        assertEquals("the distinct direct route stays as an option", direct, routes.first())
        assertFalse(routes.first().trafficAware)
        val live = routes.last()
        assertEquals("corridor-0", live.id)
        assertTrue(live.trafficAware)
        assertTrue("no matching turn route means no steps", live.steps.isEmpty())
        assertEquals(corridorGeometry, live.geometry)
        assertEquals(150.0, live.durationSeconds, 0.0)
        assertEquals(1, valhalla.calls.size)
    }

    @Test
    fun noCorridorAndNoRouteFromEitherService_returnsEmpty() = runTest {
        val routes = service(
            source = FakeTrafficRouteSource(corridors = emptyList()),
            osrm = FakeRoutingService(routes = emptyList()),
            valhalla = FakeRoutingService(routes = emptyList()),
        ).drivingRoutes(origin, destination)

        assertTrue(routes.isEmpty())
    }

    @Test
    fun noCorridorAndBothServicesFail_throws() = runTest {
        val service = service(
            source = FakeTrafficRouteSource(error = IOException("Google down")),
            osrm = FakeRoutingService(error = IOException("OSRM down")),
            valhalla = FakeRoutingService(error = IOException("Valhalla down")),
        )

        try {
            service.drivingRoutes(origin, destination)
            fail("expected the Valhalla error when both turn services fail")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("Valhalla down"))
        }
    }

    @Test
    fun avoidOptionsArePassedToCorridorAndBothTurnSources() = runTest {
        val source = FakeTrafficRouteSource(corridors = listOf(corridor))
        val osrm = FakeRoutingService(routes = listOf(turnRoute()))
        val valhalla = FakeRoutingService(routes = listOf(turnRoute(id = "valhalla-0")))
        val preferences = RoutePreferences(avoidHighways = true, avoidTolls = true, avoidFerries = true)

        service(source, osrm = osrm, valhalla = valhalla)
            .drivingRoutes(origin, destination, preferences = preferences)

        assertEquals(preferences, source.calls.single().third)
        assertEquals(preferences, osrm.routePreferences.single())
        assertEquals(preferences, valhalla.routePreferences.single())
    }

    @Test
    fun matchLimit_keepsShortRoutesTightAndAllowsDriftOnLongRoutes() {
        assertEquals(120.0, corridorMatchMaxDeviationMeters(1_200.0), 0.0)
        assertEquals(120.0, corridorMatchMaxDeviationMeters(10_000.0), 0.0)
        assertEquals(320.0, corridorMatchMaxDeviationMeters(40_000.0), 0.0)
        assertEquals(500.0, corridorMatchMaxDeviationMeters(79_258.0), 0.0)
        assertEquals(500.0, corridorMatchMaxDeviationMeters(500_000.0), 0.0)
    }

    @Test
    fun nearIdenticalLimit_staysTightOnShortRoutesAndAllowsDriftOnLongRoutes() {
        assertEquals(60.0, nearIdenticalThresholdMeters(1_200.0), 0.0)
        assertEquals(60.0, nearIdenticalThresholdMeters(10_000.0), 0.0)
        assertEquals(200.0, nearIdenticalThresholdMeters(40_000.0), 0.0)
        assertEquals(250.0, nearIdenticalThresholdMeters(500_000.0), 0.0)
    }

    @Test
    fun multipleCorridors_areReturnedFastestFirstWithDistinctTurnRoutes() = runTest {
        val slowGeometry = corridorGeometry.map { offsetNorth(it, 400.0) }
        val slow = corridor.copy(id = "slow", durationSeconds = 200.0, geometry = slowGeometry)
        val fast = corridor.copy(id = "fast", durationSeconds = 100.0)
        val source = FakeTrafficRouteSource(corridors = listOf(slow, fast))
        val osrm = FakeRoutingService(
            routes = listOf(
                turnRoute(id = "turn-0"),
                turnRoute(id = "turn-1", turnLocation = offsetNorth(corner, 400.0), geometry = slowGeometry),
            ),
        )

        val routes = service(source, osrm, valhalla = FakeRoutingService())
            .drivingRoutes(origin, destination)

        assertEquals(2, routes.size)
        assertEquals("fastest corridor comes first", listOf(100.0, 200.0), routes.map { it.durationSeconds })
        assertEquals(listOf("fast", "slow"), routes.map { it.id })
    }

    @Test
    fun corridorFasterThanRawTurnRoutes_setsCalloutAndPreviewToCorridorTime() = runTest {
        val liveFast = corridor.copy(durationSeconds = 300.0)
        val osrm = FakeRoutingService(
            routes = listOf(turnRoute(id = "turn-0").copy(durationSeconds = 420.0)),
        )
        val valhalla = FakeRoutingService(
            routes = listOf(turnRoute(id = "valhalla-0").copy(durationSeconds = 460.0)),
        )

        val routes = service(FakeTrafficRouteSource(corridors = listOf(liveFast)), osrm, valhalla)
            .drivingRoutes(origin, destination)

        val route = routes.single()
        assertTrue(route.trafficAware)
        assertEquals("live corridor time wins over slower raw turn times", 300.0, route.durationSeconds, 0.0)
        assertEquals("OSRM still supplies the maneuvers", "Market Street", route.steps[0].roadName)
        assertEquals(corridorGeometry, route.geometry)

        val preview = RoutePreview(
            origin = origin,
            destination = testPlace(),
            routes = routes,
            selectedRouteId = route.id,
            requestId = 1L,
        )
        assertEquals("route callout shows the corridor time", "5 min", routeBadges(preview).single().durationText)
        assertEquals("preview summary shows the corridor time", "5 min", formatDuration(preview.selectedRoute.durationSeconds))
    }

    @Test
    fun corridorWithoutMatchingTurnRoute_staysAsLiveOptionWithCorridorTime() = runTest {
        val farGeometry = corridorGeometry.map { offsetNorth(it, 900.0) }
        val direct = turnRoute(
            id = "turn-0",
            turnLocation = offsetNorth(corner, 900.0),
            geometry = farGeometry,
        ).copy(durationSeconds = 200.0)
        val liveFast = corridor.copy(durationSeconds = 90.0)

        val routes = service(
            source = FakeTrafficRouteSource(corridors = listOf(liveFast)),
            osrm = FakeRoutingService(routes = listOf(direct)),
            valhalla = FakeRoutingService(),
        ).drivingRoutes(origin, destination)

        assertEquals("live corridor and direct turn route are both offered", 2, routes.size)
        val live = routes.first()
        assertEquals("corridor-0", live.id)
        assertTrue(live.trafficAware)
        assertTrue("no matching turn route means no steps", live.steps.isEmpty())
        assertEquals(90.0, live.durationSeconds, 0.0)
        assertEquals(corridorGeometry, live.geometry)
        assertEquals(direct, routes[1])
    }

    @Test
    fun mergesOsrmAndValhallaAlternativesAndDeduplicatesNearIdenticalGeometries() = runTest {
        val geometryA = corridorGeometry
        val geometryB = corridorGeometry.map { offsetNorth(it, 500.0) }
        val geometryC = corridorGeometry.map { offsetNorth(it, 1000.0) }
        val geometryNearA = corridorGeometry.map { offsetNorth(it, 15.0) }
        val osrm = FakeRoutingService(
            routes = listOf(
                turnRoute(id = "route-0", geometry = geometryA).copy(durationSeconds = 200.0),
                turnRoute(id = "route-1", turnLocation = offsetNorth(corner, 500.0), geometry = geometryB)
                    .copy(durationSeconds = 240.0),
            ),
        )
        val valhalla = FakeRoutingService(
            routes = listOf(
                turnRoute(id = "valhalla-0", street = "Near Duplicate", geometry = geometryNearA)
                    .copy(durationSeconds = 210.0),
                turnRoute(id = "valhalla-1", turnLocation = offsetNorth(corner, 1000.0), geometry = geometryC)
                    .copy(durationSeconds = 230.0),
            ),
        )
        val preferences = RoutePreferences(avoidTolls = true)

        val routes = service(
            source = FakeTrafficRouteSource(corridors = emptyList()),
            osrm = osrm,
            valhalla = valhalla,
        ).drivingRoutes(origin, destination, preferences = preferences)

        assertEquals("three distinct routes from both turn engines", listOf("route-0", "valhalla-1", "route-1"), routes.map { it.id })
        assertEquals(preferences, osrm.routePreferences.single())
        assertEquals(preferences, valhalla.routePreferences.single())
    }
}
