package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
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
