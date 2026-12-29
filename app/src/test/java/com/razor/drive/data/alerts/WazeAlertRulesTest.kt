package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WazeAlertRulesTest {

    @Test
    fun categoryFor_mapsFeedTextTypes() {
        assertEquals(RoadAlertCategory.POLICE, WazeAlertRules.categoryFor("POLICE", "POLICE_HIDING"))
        assertEquals(RoadAlertCategory.CRASH, WazeAlertRules.categoryFor("ACCIDENT", "ACCIDENT_MAJOR"))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_ROAD"))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_ROAD_ICE"))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryFor("WEATHERHAZARD", "HAZARD_WEATHER_FOG"))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryFor("HAZARD", "BAD_WEATHER_SLIPPERY_ROAD"))
        assertEquals(RoadAlertCategory.ROADWORKS, WazeAlertRules.categoryFor("CONSTRUCTION", "CONSTRUCTION_MAJOR"))
        assertEquals(RoadAlertCategory.ROADWORKS, WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_ROAD_CONSTRUCTION"))
        assertEquals(RoadAlertCategory.CLOSURE, WazeAlertRules.categoryFor("ROAD_CLOSED", "ROAD_CLOSED_EVENT"))
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryFor("SPEEDCAMERA", "SPEEDCAMERA_50"))
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryFor("REDLIGHTCAMERA", "REDLIGHTCAMERA_50"))
    }

    @Test
    fun categoryFor_ignoresJamsAndUnknownTypes() {
        assertNull(WazeAlertRules.categoryFor("JAM", "JAM_HEAVY_TRAFFIC"))
        assertNull(WazeAlertRules.categoryFor("SOMETHING_NEW", null))
        assertNull(WazeAlertRules.categoryFor(null, null))
    }

    @Test
    fun categoryForIds_mapsAppServerReportTypes() {
        assertEquals(RoadAlertCategory.POLICE, WazeAlertRules.categoryForIds(2, 202))
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryForIds(2, 203))
        assertEquals(RoadAlertCategory.CRASH, WazeAlertRules.categoryForIds(3, 302))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryForIds(6, 605))
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryForIds(100, 610))
        assertEquals(RoadAlertCategory.ROADWORKS, WazeAlertRules.categoryForIds(6, 623))
        assertEquals(RoadAlertCategory.ROADWORKS, WazeAlertRules.categoryForIds(8, 0))
        assertEquals(RoadAlertCategory.CLOSURE, WazeAlertRules.categoryForIds(13, 0))
        assertEquals(RoadAlertCategory.CLOSURE, WazeAlertRules.categoryForIds(14, 1302))
    }

    @Test
    fun categoryForIds_ignoresJamsAndUnknownTypes() {
        assertNull(WazeAlertRules.categoryForIds(4, 402))
        assertNull(WazeAlertRules.categoryForIds(99, 0))
        assertNull(WazeAlertRules.categoryForIds(0, 0))
    }

    @Test
    fun shardRouter_picksRegionalLiveMapServer() {
        assertEquals("na", WazeShardRouter.shardFor(GeoPoint(37.7749, -122.4194)))
        assertEquals("row", WazeShardRouter.shardFor(GeoPoint(48.8584, 2.2945)))
        assertEquals("il", WazeShardRouter.shardFor(GeoPoint(32.0853, 34.7818)))
    }

    @Test
    fun rtRegionFor_picksAppServerRegion() {
        assertEquals("na", rtRegionFor(GeoPoint(37.7749, -122.4194)))
        assertEquals("row", rtRegionFor(GeoPoint(48.8584, 2.2945)))
        assertEquals("il", rtRegionFor(GeoPoint(32.0853, 34.7818)))
    }
}
