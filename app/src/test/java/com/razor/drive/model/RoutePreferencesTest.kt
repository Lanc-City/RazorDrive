package com.razor.drive.model

import com.razor.drive.testRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePreferencesTest {

    private fun step(roadName: String = "", ref: String = "") = RouteStep(
        id = "step",
        instruction = "Continue",
        icon = ManeuverIcon.STRAIGHT,
        location = GeoPoint(37.7749, -122.4194),
        distanceMeters = 100.0,
        durationSeconds = 10.0,
        roadName = roadName,
        ref = ref,
    )

    @Test
    fun interstateRefs_areHighways() {
        assertTrue(step(roadName = "Santa Monica Freeway", ref = "I 10").isHighwayStep())
        assertTrue(step(ref = "I-405").isHighwayStep())
        assertTrue(step(ref = "I95").isHighwayStep())
    }

    @Test
    fun freewayAndExpresswayNames_areHighways() {
        assertTrue(step(roadName = "Harbor Freeway").isHighwayStep())
        assertTrue(step(roadName = "Long Island Expressway").isHighwayStep())
        assertTrue(step(roadName = "New Jersey Turnpike").isHighwayStep())
        assertTrue(step(roadName = "Southeast Expy").isHighwayStep())
        assertTrue(step(roadName = "Route 66 Fwy").isHighwayStep())
    }

    @Test
    fun ordinaryStreetsAndUsHighways_areNotHighways() {
        assertFalse(step(roadName = "Garden State Parkway").isHighwayStep())
        assertFalse(step(roadName = "Market Street").isHighwayStep())
        assertFalse(step(roadName = "US 30", ref = "US 30").isHighwayStep())
        assertFalse(step(roadName = "Arsenal Road").isHighwayStep())
        assertFalse(step(roadName = "Lincoln Highway", ref = "US 30").isHighwayStep())
        assertFalse(step(roadName = "Main Street", ref = "CA 110").isHighwayStep())
        assertFalse(step().isHighwayStep())
    }

    @Test
    fun usesHighways_isTrueWhenAnyStepIsAHighway() {
        val streetOnly = testRoute("a", 1000.0, 60.0, steps = listOf(step(roadName = "Market Street")))
        val withHighway = testRoute(
            "b",
            1000.0,
            60.0,
            steps = listOf(step(roadName = "Market Street"), step(roadName = "Santa Monica Freeway", ref = "I 10")),
        )
        assertFalse(streetOnly.usesHighways())
        assertTrue(withHighway.usesHighways())
    }

    @Test
    fun preferredRoute_withoutAvoidHighways_returnsFastest() {
        val fastest = testRoute("fast", 1000.0, 60.0, steps = listOf(step(ref = "I 10")))
        val slower = testRoute("slow", 1500.0, 90.0, steps = listOf(step(roadName = "Market Street")))

        assertEquals(fastest, preferredRoute(listOf(fastest, slower), RoutePreferences()))
        assertEquals(fastest, preferredRoute(listOf(fastest, slower), RoutePreferences(avoidHighways = false)))
    }

    @Test
    fun preferredRoute_withAvoidHighways_picksFastestRouteThatStaysOffHighways() {
        val fastHighway = testRoute("fast", 1000.0, 60.0, steps = listOf(step(ref = "I 10")))
        val mediumHighway = testRoute("medium", 1200.0, 75.0, steps = listOf(step(roadName = "Harbor Freeway")))
        val slowStreet = testRoute("slow", 1300.0, 90.0, steps = listOf(step(roadName = "Market Street")))
        val slowerStreet = testRoute("slower", 1400.0, 100.0, steps = listOf(step(roadName = "Mission Street")))
        val routes = listOf(fastHighway, mediumHighway, slowStreet, slowerStreet)
        val preferences = RoutePreferences(avoidHighways = true)

        assertEquals(slowStreet, preferredRoute(routes, preferences))
        assertTrue(hasRouteAvoidingHighways(routes, preferences))
    }

    @Test
    fun preferredRoute_withAvoidHighways_keepsFastestWhenNoRouteAvoidsHighways() {
        val fastest = testRoute("fast", 1000.0, 60.0, steps = listOf(step(ref = "I 10")))
        val slower = testRoute("slow", 1500.0, 90.0, steps = listOf(step(roadName = "Harbor Freeway")))
        val routes = listOf(fastest, slower)
        val preferences = RoutePreferences(avoidHighways = true)

        assertEquals(fastest, preferredRoute(routes, preferences))
        assertFalse(hasRouteAvoidingHighways(routes, preferences))
    }

    @Test
    fun defaultPreferences_doNotAvoidTollsHighwaysOrFerries() {
        val defaults = RoutePreferences()
        assertFalse(defaults.avoidTolls)
        assertFalse(defaults.avoidHighways)
        assertFalse(defaults.avoidFerries)
        assertFalse(defaults.avoidsAnything)
    }

    @Test
    fun preferredRoute_withAvoidTolls_picksFastestRouteWithoutTollNotice() {
        val tollFast = testRoute("toll-fast", 1000.0, 60.0).copy(
            restrictions = listOf(
                RoadRestriction(
                    text = "This route has tolls",
                    location = GeoPoint(37.7749, -122.4194),
                    isClosure = false,
                    isToll = true,
                ),
            ),
        )
        val freeSlow = testRoute("free-slow", 1200.0, 80.0)
        assertTrue(tollFast.usesTollRoads())
        assertFalse(freeSlow.usesTollRoads())

        assertEquals(freeSlow, preferredRoute(listOf(tollFast, freeSlow), RoutePreferences(avoidTolls = true)))
        assertEquals("without Avoid tolls the fastest route stays selected", tollFast, preferredRoute(listOf(tollFast, freeSlow), RoutePreferences()))
        assertEquals(
            "when every option has a toll notice the fastest is kept",
            tollFast,
            preferredRoute(listOf(tollFast, freeSlow.copy(restrictions = tollFast.restrictions)), RoutePreferences(avoidTolls = true)),
        )
    }

    @Test
    fun avoidCountAndFlag_reflectTollsHighwaysAndFerries() {
        assertFalse(RoutePreferences().avoidsAnything)
        assertEquals(0, RoutePreferences().avoidCount)
        assertEquals(3, RoutePreferences(avoidHighways = true, avoidTolls = true, avoidFerries = true).avoidCount)
        assertTrue(RoutePreferences(avoidFerries = true).avoidsAnything)
    }

    @Test
    fun preferredRoute_withNoRoutes_isNull() {
        assertNull(preferredRoute(emptyList(), RoutePreferences()))
        assertNull(preferredRoute(emptyList(), RoutePreferences(avoidHighways = true)))
    }
}
