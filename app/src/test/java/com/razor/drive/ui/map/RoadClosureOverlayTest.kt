package com.razor.drive.ui.map

import com.razor.drive.R
import com.razor.drive.data.alerts.WazeFeedParser
import com.razor.drive.model.AppSettings
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadClosureOverlayTest {

    private val closureFeedJson = """
        {"jams":[
          {"uuid":"w-college-closure","street":"W College Ave","level":5,
           "line":[{"x":-76.7315,"y":39.9601},{"x":-76.7300,"y":39.9580}],
           "causeAlert":{"uuid":"cause-1","type":"ROAD_CLOSED","subtype":"ROAD_CLOSED_EVENT","street":"W College Ave"}}
        ]}
    """.trimIndent()

    @Test
    fun closureRecord_survivesParsingToggleFilteringAndLayerSourceMapping() {
        val parsed = WazeFeedParser.parse(closureFeedJson)
        val closure = parsed.alerts.single()
        assertEquals(RoadAlertCategory.CLOSURE, closure.category)
        assertEquals("W College Ave", closure.roadName)
        assertEquals(
            listOf(GeoPoint(39.9601, -76.7315), GeoPoint(39.9580, -76.7300)),
            closure.points,
        )
        assertTrue("the closure must not stay in the traffic jam lines", parsed.jams.isEmpty())

        val shown = parsed.copy(
            alerts = parsed.alerts.filter { AppSettings().isAlertCategoryVisible(it.category) },
        )
        assertEquals(listOf("w-college-closure"), shown.alerts.map { it.id })

        val closuresOff = AppSettings(alertClosures = false)
        assertTrue(
            "the Road closures switch must hide the closure",
            parsed.alerts.none { closuresOff.isAlertCategoryVisible(it.category) },
        )
        val trafficJamsOff = AppSettings(alertClosures = true, alertTrafficJams = false)
        assertTrue("closures stay visible when only traffic jams are off", trafficJamsOff.isAlertCategoryVisible(RoadAlertCategory.CLOSURE))
        assertFalse(trafficJamsOff.isAlertCategoryVisible(RoadAlertCategory.TRAFFIC_JAM))

        val lineFeatures = JSONObject(closureLineFeatureCollection(shown.alerts))
            .getJSONArray("features")
        assertEquals(1, closureLineCount(shown.alerts))
        assertEquals(1, lineFeatures.length())
        val lineFeature = lineFeatures.getJSONObject(0)
        val lineProps = lineFeature.getJSONObject("properties")
        assertEquals("CLOSURE", CLOSURE_FEATURE_TYPE)
        assertEquals(CLOSURE_FEATURE_TYPE, lineProps.getString(PROP_CATEGORY))
        assertEquals(RoadAlertCategory.CLOSURE.name, lineProps.getString(PROP_CATEGORY))
        assertEquals("w-college-closure", lineProps.getString(PROP_ID))
        val geometry = lineFeature.getJSONObject("geometry")
        assertEquals("LineString", geometry.getString("type"))
        val coordinates = geometry.getJSONArray("coordinates")
        assertEquals(2, coordinates.length())
        assertEquals(-76.7315, coordinates.getJSONArray(0).getDouble(0), 1e-9)
        assertEquals(39.9601, coordinates.getJSONArray(0).getDouble(1), 1e-9)
        assertEquals(-76.7300, coordinates.getJSONArray(1).getDouble(0), 1e-9)
        assertEquals(39.9580, coordinates.getJSONArray(1).getDouble(1), 1e-9)

        val pinFeatures = JSONObject(alertFeatureCollection(shown.alerts)).getJSONArray("features")
        assertEquals("a closure bar gets a barricade pin at both ends", 2, pinFeatures.length())
        for (index in 0 until pinFeatures.length()) {
            val props = pinFeatures.getJSONObject(index).getJSONObject("properties")
            assertEquals(RoadAlertCategory.CLOSURE.name, props.getString(PROP_CATEGORY))
            assertEquals("w-college-closure", props.getString(PROP_ID))
            assertEquals("razor-alert-icon-closure", props.getString(PROP_ALERT_ICON))
        }
        assertEquals(R.drawable.ic_road_closed, alertPinIconRes(RoadAlertCategory.CLOSURE))
        assertEquals("razor-alert-icon-closure", alertIconId(RoadAlertCategory.CLOSURE))
    }
}
