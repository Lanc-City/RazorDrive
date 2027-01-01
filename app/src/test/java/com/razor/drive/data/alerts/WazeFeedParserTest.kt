package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeFeedParserTest {

    @Test
    fun parse_readsAlertsWithCategoriesLocationNamesAndTimes() {
        val json = """
            {"alerts":[
              {"uuid":"a1","type":"POLICE","subtype":"POLICE_HIDING","street":"Market Street","city":"San Francisco","reportDescription":"Speed trap","reportedBy":"wazer_1","pubMillis":1700000000000,"nThumbsUp":14,"location":{"x":-122.4194,"y":37.7749}},
              {"uuid":"a2","type":"ACCIDENT","subtype":"ACCIDENT_MAJOR","city":"San Francisco","nThumbsUp":-3,"location":{"x":-122.41,"y":37.78}},
              {"uuid":"a3","type":"WEATHERHAZARD","subtype":"HAZARD_WEATHER_FOG","location":{"latitude":37.76,"longitude":-122.43}},
              {"id":"a4","type":"HAZARD","subtype":"HAZARD_ON_ROAD_POT_HOLE","location":{"x":-122.42,"y":37.77}},
              {"uuid":"a5","type":"CONSTRUCTION","subtype":"CONSTRUCTION_MAJOR","location":{"x":-122.40,"y":37.79}},
              {"uuid":"a6","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_EVENT","location":{"x":-122.39,"y":37.80}},
              {"uuid":"a7","type":"SPEEDCAMERA","subtype":"SPEEDCAMERA_50","location":{"x":-122.38,"y":37.81}},
              {"uuid":"a8","type":"REDLIGHTCAMERA","subtype":"REDLIGHTCAMERA_50","location":{"x":-122.37,"y":37.82}},
              {"uuid":"a9","type":"JAM","subtype":"JAM_HEAVY","location":{"x":-122.36,"y":37.83}},
              {"uuid":"bad","type":"POLICE","location":{"x":200.0,"y":40.0}},
              {"uuid":"a1","type":"POLICE","location":{"x":-122.4194,"y":37.7749}}
            ]}
        """.trimIndent()

        val alerts = WazeFeedParser.parse(json).alerts

        assertEquals(8, alerts.size)
        val police = alerts[0]
        assertEquals("a1", police.id)
        assertEquals(RoadAlertCategory.POLICE, police.category)
        assertEquals(37.7749, police.location.latitude, 0.0)
        assertEquals(-122.4194, police.location.longitude, 0.0)
        assertEquals("Market Street", police.roadName)
        assertEquals("San Francisco", police.context)
        assertEquals("Speed trap", police.description)
        assertEquals("wazer_1", police.reporter)
        assertEquals(1_700_000_000_000L, police.reportedAtMillis)
        assertEquals(14, police.thumbsUpCount)
        assertEquals(RoadAlertCategory.CRASH, alerts[1].category)
        assertEquals("San Francisco", alerts[1].roadName)
        assertNull("city is not repeated as context when it is the road name", alerts[1].context)
        assertEquals("negative thumbs-up counts clamp to zero", 0, alerts[1].thumbsUpCount)
        assertEquals(RoadAlertCategory.HAZARD, alerts[2].category)
        assertEquals("missing thumbs-up counts default to zero", 0, alerts[2].thumbsUpCount)
        assertEquals(RoadAlertCategory.HAZARD, alerts[3].category)
        assertEquals("a4", alerts[3].id)
        assertNull(alerts[3].reportedAtMillis)
        assertEquals(RoadAlertCategory.ROADWORKS, alerts[4].category)
        assertEquals(RoadAlertCategory.CLOSURE, alerts[5].category)
        assertEquals(RoadAlertCategory.SPEED_CAMERA, alerts[6].category)
        assertEquals(RoadAlertCategory.SPEED_CAMERA, alerts[7].category)
    }

    @Test
    fun parse_mapsClosureTypesFlagsAndClosureJamsToClosureAlerts() {
        val json = """
            {"alerts":[
              {"uuid":"c1","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_CONSTRUCTION","street":"W College Ave","location":{"x":-76.73,"y":39.96},"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"c2","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_FUTURE_REASON","street":"W College Ave","location":{"x":-76.73,"y":39.96}},
              {"uuid":"c3","type":"SOMETHING_NEW","roadClosure":true,"street":"W College Ave","location":{"x":-76.73,"y":39.96}},
              {"uuid":"j1","type":"JAM","subtype":"JAM_HEAVY_TRAFFIC","location":{"x":-76.73,"y":39.96}}
            ],"jams":[
              {"uuid":"closed-jam","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_EVENT","street":"W College Ave","level":5,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"flagged-jam","type":"JAM","isClosed":"true","street":"W College Ave","level":5,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"normal-jam","type":"JAM","subtype":"JAM_HEAVY_TRAFFIC","street":"Market Street","level":3,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"future-jam","type":"JAM","subtype":"JAM_FUTURE_LEVEL","street":"Market Street","level":2,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]}
            ]}
        """.trimIndent()

        val feed = WazeFeedParser.parse(json)

        assertEquals(
            "closure reports and closure-flagged jams become closure alerts",
            listOf("c1", "c2", "c3", "closed-jam", "flagged-jam"),
            feed.alerts.map { it.id },
        )
        assertTrue(feed.alerts.all { it.category == RoadAlertCategory.CLOSURE })
        assertTrue("closures must not remain in the jam line list", feed.jams.none { it.id in setOf("closed-jam", "flagged-jam") })

        val closedJam = feed.alerts.first { it.id == "closed-jam" }
        assertEquals("W College Ave", closedJam.roadName)
        assertEquals(GeoPoint(39.96, -76.73), closedJam.location)
        assertEquals(
            "the closure keeps its closed stretch so the map can draw the closure bar",
            listOf(GeoPoint(39.96, -76.73), GeoPoint(39.97, -76.72)),
            closedJam.points,
        )
        assertEquals(
            "a closure alert keeps its polyline too",
            listOf(GeoPoint(39.96, -76.73), GeoPoint(39.97, -76.72)),
            feed.alerts.first { it.id == "c1" }.points,
        )

        assertEquals(
            "plain and unrecognized-subtype jam lines stay traffic jams",
            listOf("normal-jam", "future-jam"),
            feed.jams.map { it.id },
        )
        assertEquals(listOf(3, 2), feed.jams.map { it.level })
    }

    @Test
    fun parse_mapsClosureJamsMarkedByCauseAlertAndCauseTypeToClosureAlertsWithLines() {
        val json = """
            {"jams":[
              {"uuid":"cause-closure","street":"W College Ave","level":5,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}],"causeAlert":{"uuid":"cause-1","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_EVENT","street":"W College Ave","nThumbsUp":7,"pubMillis":1700000000000}},
              {"uuid":"cause-type-closure","street":"W College Ave","level":5,"causeType":"ROAD_CLOSED","line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"blocked-jam","street":"W College Ave","level":5,"blockingAlertUuid":"alert-1","line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"police-jam","street":"W College Ave","level":3,"causeAlert":{"type":"POLICE"},"blockingAlertUuid":"alert-2","line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]},
              {"uuid":"plain-jam","street":"Market Street","level":2,"line":[{"x":-76.73,"y":39.96},{"x":-76.72,"y":39.97}]}
            ]}
        """.trimIndent()

        val feed = WazeFeedParser.parse(json)

        assertEquals(
            "closure jams marked by causeAlert, causeType, or a blocking alert become closures",
            listOf("cause-closure", "cause-type-closure", "blocked-jam"),
            feed.alerts.map { it.id },
        )
        assertTrue(feed.alerts.all { it.category == RoadAlertCategory.CLOSURE })
        assertTrue("closure alerts keep the two-point line", feed.alerts.all { it.points.size == 2 })
        val causeClosure = feed.alerts.first { it.id == "cause-closure" }
        assertEquals("W College Ave", causeClosure.roadName)
        assertEquals(7, causeClosure.thumbsUpCount)
        assertEquals(1_700_000_000_000L, causeClosure.reportedAtMillis)
        assertEquals(
            "a jam caused by a non-closure alert stays a traffic jam",
            listOf("police-jam", "plain-jam"),
            feed.jams.map { it.id },
        )
    }

    @Test
    fun parse_closureAlertWithOnlyALineUsesItsFirstPointAndKeepsTheStretch() {
        val json = """
            {"alerts":[
              {"uuid":"line-only-closure","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_EVENT","street":"W College Ave",
               "line":[{"x":-76.7315,"y":39.9601},{"x":-76.7300,"y":39.9580}]}
            ]}
        """.trimIndent()

        val feed = WazeFeedParser.parse(json)
        val closure = feed.alerts.single()

        assertEquals(RoadAlertCategory.CLOSURE, closure.category)
        assertEquals(GeoPoint(latitude = 39.9601, longitude = -76.7315), closure.location)
        assertEquals(2, closure.points.size)
        assertTrue("a closure report must not become a jam line", feed.jams.isEmpty())
    }

    @Test
    fun parse_mapsStoppedCarHazardSubtypesAndKeepsGenericHazardsGeneric() {
        val json = """
            {"alerts":[
              {"uuid":"car-shoulder","type":"HAZARD","subtype":"HAZARD_ON_SHOULDER_CAR_STOPPED","street":"US-30 E","location":{"x":-76.73,"y":39.96}},
              {"uuid":"car-road","type":"HAZARD","subtype":"HAZARD_ON_ROAD_CAR_STOPPED","location":{"x":-76.72,"y":39.97}},
              {"uuid":"weather-car","type":"WEATHERHAZARD","subtype":"HAZARD_ON_SHOULDER_CAR_STOPPED","location":{"x":-76.71,"y":39.98}},
              {"uuid":"generic","type":"HAZARD","subtype":"HAZARD_ON_ROAD_POT_HOLE","location":{"x":-76.70,"y":39.99}}
            ]}
        """.trimIndent()

        val alerts = WazeFeedParser.parse(json).alerts

        assertEquals(4, alerts.size)
        assertTrue(alerts.all { it.category == RoadAlertCategory.HAZARD })
        assertEquals(RoadAlertSubtype.CAR_STOPPED, alerts[0].subtype)
        assertEquals("US-30 E", alerts[0].roadName)
        assertEquals(RoadAlertSubtype.CAR_STOPPED, alerts[1].subtype)
        assertEquals(RoadAlertSubtype.CAR_STOPPED, alerts[2].subtype)
        assertEquals("generic hazards must keep the generic hazard subtype", RoadAlertSubtype.NONE, alerts[3].subtype)
    }

    @Test
    fun parse_mapsMobilePoliceCameraSubtype() {
        val json = """
            {"alerts":[
              {"uuid":"mobile-1","type":"POLICE","subtype":"POLICE_WITH_MOBILE_CAMERA","street":"Winands Rd","city":"Owings Mills","reportedBy":"anonymous","location":{"x":-76.73,"y":39.42}},
              {"uuid":"police-1","type":"POLICE","subtype":"POLICE_HIDING","street":"Winands Rd","location":{"x":-76.73,"y":39.43}}
            ]}
        """.trimIndent()

        val alerts = WazeFeedParser.parse(json).alerts

        assertEquals(2, alerts.size)
        val mobile = alerts[0]
        assertEquals(RoadAlertCategory.SPEED_CAMERA, mobile.category)
        assertEquals(RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA, mobile.subtype)
        assertEquals("Winands Rd", mobile.roadName)
        assertEquals("Owings Mills", mobile.context)
        assertEquals("anonymous", mobile.reporter)
        assertEquals(RoadAlertCategory.POLICE, alerts[1].category)
        assertEquals("plain police reports keep no subtype", RoadAlertSubtype.NONE, alerts[1].subtype)
    }

    @Test
    fun parse_readsJamsWithLevelClampedAndLinePoints() {
        val json = """
            {"alerts":[],"jams":[
              {"uuid":"j1","level":3,"street":"Market Street","pubMillis":1700000000000,"line":[{"x":-122.4194,"y":37.7749},{"x":-122.4150,"y":37.7800}]},
              {"uuid":"j2","level":9,"line":[{"x":-122.41,"y":37.78},{"x":-122.40,"y":37.79}]},
              {"uuid":"j3","level":2,"line":[{"x":-122.41,"y":37.78}]},
              {"uuid":"j4","line":[{"x":-122.41,"y":37.78},{"x":-122.40,"y":37.79}]}
            ]}
        """.trimIndent()

        val jams = WazeFeedParser.parse(json).jams

        assertEquals(3, jams.size)
        val first = jams[0]
        assertEquals("j1", first.id)
        assertEquals(3, first.level)
        assertEquals(2, first.points.size)
        assertEquals(37.7749, first.points[0].latitude, 0.0)
        assertEquals("Market Street", first.street)
        assertEquals(1_700_000_000_000L, first.reportedAtMillis)
        assertEquals(5, jams[1].level)
        assertEquals(0, jams[2].level)
        assertEquals("j4", jams[2].id)
    }

    @Test
    fun parse_readsJamPolylineAndSegmentPathsWithLngLatCoordinatesAndSeverity() {
        val json = """
            {"jams":[
              {"uuid":"p1","polyline":[{"x":-122.41,"y":37.77},[-122.40,37.78]],"severity":5},
              {"uuid":"p2","segments":[
                {"line":[{"lon":-122.42,"lat":37.76},{"lon":-122.41,"lat":37.77}]},
                [[-122.41,37.77],[-122.40,37.78]]
              ]},
              {"uuid":"p3","path":[[-122.43,37.75],[-122.42,37.76]],"level":2},
              {"uuid":"p4","line":[[-122.43,37.75]]}
            ]}
        """.trimIndent()

        val jams = WazeFeedParser.parse(json).jams

        assertEquals(3, jams.size)
        assertEquals("p1", jams[0].id)
        assertEquals(5, jams[0].level)
        assertEquals(listOf(GeoPoint(37.77, -122.41), GeoPoint(37.78, -122.40)), jams[0].points)
        assertEquals("p2", jams[1].id)
        assertEquals(0, jams[1].level)
        assertEquals(
            listOf(GeoPoint(37.76, -122.42), GeoPoint(37.77, -122.41), GeoPoint(37.78, -122.40)),
            jams[1].points,
        )
        assertEquals("p3", jams[2].id)
        assertEquals(2, jams[2].level)
        assertEquals(listOf(GeoPoint(37.75, -122.43), GeoPoint(37.76, -122.42)), jams[2].points)
    }

    @Test
    fun parse_badOrChangedInput_returnsEmptyFeed() {
        assertTrue(WazeFeedParser.parse("").isEmpty)
        assertTrue(WazeFeedParser.parse("[]").isEmpty)
        assertTrue(WazeFeedParser.parse("not json").isEmpty)
        assertTrue(WazeFeedParser.parse("""{"alerts":"oops"}""").isEmpty)
        assertTrue(WazeFeedParser.parse("""{"alerts":[null,3,"x"]}""").isEmpty)
        assertTrue(WazeFeedParser.parse("""{"jams":[{"uuid":"j"}]}""").isEmpty)
    }
}
