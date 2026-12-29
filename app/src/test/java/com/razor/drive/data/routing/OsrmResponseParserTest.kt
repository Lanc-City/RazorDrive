package com.razor.drive.data.routing

import com.razor.drive.model.ManeuverIcon
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsrmResponseParserTest {

    @Test
    fun parse_returnsRoutesInOrderWithGeoJsonGeometry() {
        val body = """
            {"code":"Ok","routes":[
              {"distance":2934.8,"duration":389.6,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.4150,37.7800],[-122.4090,37.7890]]}},
              {"distance":3359.4,"duration":434.9,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.4090,37.7890]]}}
            ],"waypoints":[]}
        """.trimIndent()

        val routes = OsrmResponseParser.parse(body)

        assertEquals(2, routes.size)
        val fastest = routes[0]
        assertEquals("route-0", fastest.id)
        assertEquals(2934.8, fastest.distanceMeters, 0.0)
        assertEquals(389.6, fastest.durationSeconds, 0.0)
        assertEquals(3, fastest.geometry.size)
        assertEquals(37.7749, fastest.geometry[0].latitude, 0.0)
        assertEquals(-122.4194, fastest.geometry[0].longitude, 0.0)
        assertEquals(37.7890, fastest.geometry[2].latitude, 0.0)
        assertEquals(-122.4090, fastest.geometry[2].longitude, 0.0)
        assertEquals("route-1", routes[1].id)
        assertEquals(2, routes[1].geometry.size)
    }

    @Test
    fun parse_readsStepsWithManeuversInstructionsAndDistances() {
        val body = """
            {"code":"Ok","routes":[
              {"distance":2934.8,"duration":389.6,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.4150,37.7800],[-122.4090,37.7890]]},
               "legs":[{"distance":2934.8,"duration":389.6,"steps":[
                 {"distance":248.0,"duration":20.0,"name":"Market Street",
                  "maneuver":{"type":"depart","modifier":"right","location":[-122.419449,37.774939]}},
                 {"distance":113.3,"duration":18.0,"name":"10th Street",
                  "maneuver":{"type":"turn","modifier":"right","location":[-122.417447,37.776509]}},
                 {"distance":1277.6,"duration":189.3,"name":"Larkin Street",
                  "maneuver":{"type":"new name","modifier":"slight right","location":[-122.416362,37.777545]}},
                 {"distance":1295.9,"duration":162.3,"name":"","ref":"US 101",
                  "maneuver":{"type":"rotary","modifier":"right","exit":2,"location":[-122.409036,37.789176]}},
                 {"distance":0.0,"duration":0.0,"name":"Sutter Street",
                  "maneuver":{"type":"arrive","modifier":null,"location":[-122.409036,37.789176]}}
               ]}]},
              {"distance":3359.4,"duration":434.9,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.4090,37.7890]]}}
            ],"waypoints":[]}
        """.trimIndent()

        val routes = OsrmResponseParser.parse(body)

        assertEquals(2, routes.size)
        val steps = routes[0].steps
        assertEquals(5, steps.size)
        assertEquals("step-0", steps[0].id)
        assertEquals(ManeuverIcon.STRAIGHT, steps[0].icon)
        assertEquals("Head out on Market Street", steps[0].instruction)
        assertEquals(248.0, steps[0].distanceMeters, 0.0)
        assertEquals(20.0, steps[0].durationSeconds, 0.0)
        assertEquals("Market Street", steps[0].roadName)
        assertEquals(37.774939, steps[0].location.latitude, 1e-6)
        assertEquals(-122.419449, steps[0].location.longitude, 1e-6)
        assertEquals("Turn right onto 10th Street", steps[1].instruction)
        assertEquals(ManeuverIcon.RIGHT, steps[1].icon)
        assertEquals("Continue onto Larkin Street", steps[2].instruction)
        assertEquals(ManeuverIcon.SLIGHT_RIGHT, steps[2].icon)
        assertEquals("At the roundabout, take exit 2 onto US 101", steps[3].instruction)
        assertEquals(ManeuverIcon.ROUNDABOUT, steps[3].icon)
        assertEquals("US 101", steps[3].roadName)
        assertEquals("US 101", steps[3].ref)
        assertEquals("", steps[0].ref)
        assertEquals("Arrive at destination", steps[4].instruction)
        assertEquals(ManeuverIcon.ARRIVE, steps[4].icon)
        assertTrue(routes[1].steps.isEmpty())
    }

    @Test
    fun parse_skipsStepsWithoutValidManeuverLocation() {
        val body = """
            {"code":"Ok","routes":[{"distance":100,"duration":10,
              "geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.41,37.78]]},
              "legs":[{"steps":[
                {"distance":10,"duration":1,"name":"A","maneuver":{"type":"depart","modifier":"right","location":[-122.4194,37.7749]}},
                {"distance":10,"duration":1,"name":"B"},
                {"distance":10,"duration":1,"name":"C","maneuver":{"type":"turn","modifier":"left","location":[500.0,37.78]}}
              ]}]}]}
        """.trimIndent()

        val steps = OsrmResponseParser.parse(body).single().steps

        assertEquals(1, steps.size)
        assertEquals("step-0", steps.single().id)
    }

    @Test
    fun parse_noRoute_returnsEmptyList() {
        val routes = OsrmResponseParser.parse(
            """{"code":"NoRoute","message":"Impossible route between points","routes":[]}""",
        )
        assertTrue(routes.isEmpty())
    }

    @Test(expected = JSONException::class)
    fun parse_otherErrorCode_throws() {
        OsrmResponseParser.parse("""{"code":"InvalidQuery","message":"Invalid coordinates"}""")
    }

    @Test
    fun parse_skipsRoutesWithTooFewPoints() {
        val body = """
            {"code":"Ok","routes":[
              {"distance":10,"duration":5,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749]]}},
              {"distance":20,"duration":9,"geometry":{"type":"LineString","coordinates":[[-122.4194,37.7749],[-122.41,37.78]]}}
            ]}
        """.trimIndent()

        val routes = OsrmResponseParser.parse(body)

        assertEquals(1, routes.size)
        assertEquals(20.0, routes.single().distanceMeters, 0.0)
    }
}
