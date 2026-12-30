package com.razor.drive.ui.map

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficJamOverlayTest {

    @Test
    fun trafficJamFeatureCollection_buildsLineStringsInLngLatOrderWithSeverityColor() {
        val jam = TrafficJam(
            id = "jam-1",
            level = 4,
            points = listOf(
                GeoPoint(latitude = 37.7749, longitude = -122.4194),
                GeoPoint(latitude = 37.7800, longitude = -122.4100),
            ),
        )
        val singlePoint = TrafficJam(id = "bad-short", level = 2, points = listOf(GeoPoint(37.77, -122.42)))
        val jams = listOf(jam, singlePoint)

        val json = JSONObject(trafficJamFeatureCollection(jams))
        val features = json.getJSONArray("features")

        assertEquals(1, features.length())
        assertEquals(1, trafficJamLineCount(jams))
        val feature = features.getJSONObject(0)
        assertEquals("Feature", feature.getString("type"))
        val properties = feature.getJSONObject("properties")
        assertEquals("jam-1", properties.getString(PROP_ID))
        assertEquals("#DC2626", properties.getString(PROP_JAM_COLOR))
        assertEquals(RoadAlertCategory.TRAFFIC_JAM.name, properties.getString(PROP_CATEGORY))
        val geometry = feature.getJSONObject("geometry")
        assertEquals("LineString", geometry.getString("type"))
        val coordinates = geometry.getJSONArray("coordinates")
        assertEquals(2, coordinates.length())
        assertEquals(-122.4194, coordinates.getJSONArray(0).getDouble(0), 1e-9)
        assertEquals(37.7749, coordinates.getJSONArray(0).getDouble(1), 1e-9)
        assertEquals(-122.4100, coordinates.getJSONArray(1).getDouble(0), 1e-9)
        assertEquals(37.7800, coordinates.getJSONArray(1).getDouble(1), 1e-9)
    }

    @Test
    fun trafficJamFeatureCollection_emptyOrInvalidJamsDrawNothing() {
        val json = JSONObject(trafficJamFeatureCollection(emptyList()))
        assertEquals(0, json.getJSONArray("features").length())
        assertEquals(0, trafficJamLineCount(emptyList()))
        assertFalse(TrafficJam(id = "empty", level = 0, points = emptyList()).isDrawableOnMap())
        assertTrue(
            TrafficJam(
                id = "ok",
                level = 0,
                points = listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 1.0)),
            ).isDrawableOnMap(),
        )
    }
}
