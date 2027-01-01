package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(RoadAlertCategory.HAZARD, WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_ROAD_LANE_CLOSED"))
        assertEquals(RoadAlertCategory.CLOSURE, WazeAlertRules.categoryFor("ROAD_CLOSED", "ROAD_CLOSED_EVENT"))
        assertEquals(
            "a construction-caused closure stays a closure, not roadworks",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryFor("ROAD_CLOSED", "ROAD_CLOSED_CONSTRUCTION"),
        )
        assertEquals(
            "a closure with a new subtype stays a closure",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryFor("ROAD_CLOSED", "ROAD_CLOSED_FUTURE_REASON"),
        )
        assertEquals(
            "a closure subtype under the jam type still maps to a closure",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryFor("JAM", "ROAD_CLOSED_EVENT"),
        )
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryFor("SPEEDCAMERA", "SPEEDCAMERA_50"))
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryFor("REDLIGHTCAMERA", "REDLIGHTCAMERA_50"))
    }

    @Test
    fun categoryFor_explicitClosureFlagsWinOverJamAndUnknownTypes() {
        assertEquals(
            "a closure flag turns a jam into a closure",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryFor("JAM", "JAM_HEAVY_TRAFFIC", closureFlag = true),
        )
        assertEquals(
            "a closure flag maps an unknown type to a closure",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryFor("SOMETHING_NEW", null, closureFlag = true),
        )
        assertTrue(WazeAlertRules.isRoadClosure("ROAD_CLOSED", "UNKNOWN_SUBTYPE"))
        assertTrue(WazeAlertRules.isRoadClosure("JAM", "UNKNOWN_CLOSURE"))
        assertTrue(WazeAlertRules.isRoadClosure(null, null, closureFlag = true))
        assertFalse(WazeAlertRules.isRoadClosure("JAM", "JAM_HEAVY_TRAFFIC"))
        assertFalse(WazeAlertRules.isRoadClosure("HAZARD", "HAZARD_ON_ROAD_LANE_CLOSED"))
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
        assertEquals(
            "a closure type with an unrecognized subtype stays a closure",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryForIds(13, 9999),
        )
        assertEquals(
            "a closure subtype id maps to closure even under another type id",
            RoadAlertCategory.CLOSURE,
            WazeAlertRules.categoryForIds(6, 1399),
        )
    }

    @Test
    fun subtype_mapsStoppedCarHazardsAndKeepsThemUnderHazardCategory() {
        assertEquals(
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeFor("HAZARD", "HAZARD_ON_SHOULDER_CAR_STOPPED"),
        )
        assertEquals(
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeFor("HAZARD", "HAZARD_ON_ROAD_CAR_STOPPED"),
        )
        assertEquals(
            "weather hazard wrapper with a stopped-car subtype still maps to the car subtype",
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeFor("WEATHERHAZARD", "HAZARD_ON_ROAD_CAR_STOPPED"),
        )
        assertEquals(
            "an equivalent stopped-car token variation maps to the car subtype",
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeFor("HAZARD", "HAZARD_ON_SHOULDER_STOPPED_CAR"),
        )
        assertEquals(
            "generic hazards keep the generic hazard type",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeFor("HAZARD", "HAZARD_ON_ROAD"),
        )
        assertEquals(
            "unknown hazard text keeps the generic hazard type",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeFor("HAZARD", "HAZARD_ON_SHOULDER"),
        )
        assertEquals(
            "a stopped-car subtype under a non-hazard type is ignored",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeFor("POLICE", "CAR_STOPPED"),
        )
        assertEquals(
            "stopped-car hazard reports remain under the Hazards category and switch",
            RoadAlertCategory.HAZARD,
            WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_SHOULDER_CAR_STOPPED"),
        )
        assertEquals(
            "stopped-car hazards on the road remain under the Hazards category",
            RoadAlertCategory.HAZARD,
            WazeAlertRules.categoryFor("HAZARD", "HAZARD_ON_ROAD_CAR_STOPPED"),
        )
    }

    @Test
    fun subtypeForIds_mapsStoppedCarNumericSubtypes() {
        assertEquals(
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeForIds(6, 607),
        )
        assertEquals(
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeForIds(6, 624),
        )
        assertEquals(
            "weather hazard type with a stopped-car subtype keeps the car subtype",
            RoadAlertSubtype.CAR_STOPPED,
            WazeAlertRules.subtypeForIds(100, 607),
        )
        assertEquals(
            "generic numeric hazards keep no subtype",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeForIds(6, 601),
        )
        assertEquals(
            "construction hazards keep no car subtype",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeForIds(6, 623),
        )
        assertEquals(
            "stopped-car subtype ids under non-hazard types are ignored",
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeForIds(2, 607),
        )
        assertEquals(
            "stopped-car hazards stay under the Hazards category",
            RoadAlertCategory.HAZARD,
            WazeAlertRules.categoryForIds(6, 607),
        )
        assertEquals(
            "stopped-car hazards on the road stay under the Hazards category",
            RoadAlertCategory.HAZARD,
            WazeAlertRules.categoryForIds(6, 624),
        )
    }

    @Test
    fun mobilePoliceCamera_mapsToMobileSubtypeUnderPoliceSwitch() {
        assertEquals(
            RoadAlertCategory.SPEED_CAMERA,
            WazeAlertRules.categoryFor("POLICE", "POLICE_WITH_MOBILE_CAMERA"),
        )
        assertEquals(
            RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
            WazeAlertRules.subtypeFor("POLICE", "POLICE_WITH_MOBILE_CAMERA"),
        )
        assertEquals(
            "an equivalent mobile camera token under POLICE maps to the subtype",
            RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
            WazeAlertRules.subtypeFor("POLICE", "MOBILE_CAMERA"),
        )
        assertEquals(
            "a police report without a camera keeps the plain police category",
            RoadAlertCategory.POLICE,
            WazeAlertRules.categoryFor("POLICE", "POLICE_HIDING"),
        )
        assertEquals(
            RoadAlertSubtype.NONE,
            WazeAlertRules.subtypeFor("POLICE", "POLICE_HIDING"),
        )
        assertEquals(
            RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
            WazeAlertRules.subtypeForIds(2, 203),
        )
        assertEquals(RoadAlertCategory.SPEED_CAMERA, WazeAlertRules.categoryForIds(2, 203))
    }

    @Test
    fun roadInfoClosure_onlyMatchesClosureTypeCode() {
        assertTrue(WazeAlertRules.isRoadInfoClosure(5))
        assertFalse(WazeAlertRules.isRoadInfoClosure(4))
        assertFalse(WazeAlertRules.isRoadInfoClosure(6))
        assertFalse(WazeAlertRules.isRoadInfoClosure(null))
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
