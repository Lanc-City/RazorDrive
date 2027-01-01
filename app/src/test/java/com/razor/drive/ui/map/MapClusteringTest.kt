package com.razor.drive.ui.map

import com.razor.drive.model.RoadAlertCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapClusteringTest {

    @Test
    fun clusterSettings_keepCamerasAndAlertsInSeparateModestGroups() {
        assertTrue("cluster radius stays modest, was $CLUSTER_RADIUS", CLUSTER_RADIUS in 40..50)
        assertTrue("clusters expand by street zoom, was $CLUSTER_MAX_ZOOM", CLUSTER_MAX_ZOOM in 13..14)
        assertEquals("two nearby markers make a cluster", 2, CLUSTER_MIN_POINTS)
        assertEquals("camera clusters use the green camera pin color", deFlockPinColor, deFlockClusterColor)
        assertNotEquals(
            "alert clusters stay visually separate from camera clusters",
            deFlockClusterColor,
            alertClusterColor(RoadAlertCategory.POLICE),
        )
    }

    @Test
    fun alertClusterColors_matchEachCategoryPinAndStayDistinct() {
        val colors = markerAlertCategories.map { alertClusterColor(it) }
        assertEquals("each marker category has its own cluster color", colors.size, colors.toSet().size)
        markerAlertCategories.forEach { category ->
            assertEquals(
                "the cluster color matches the pin color for $category",
                alertPinColor(category),
                alertClusterColor(category),
            )
        }
        assertEquals(0xFFB91C1C.toInt(), alertClusterColor(RoadAlertCategory.CLOSURE))
        assertEquals(0xFFD97706.toInt(), alertClusterColor(RoadAlertCategory.HAZARD))
        assertEquals(0xFF2563EB.toInt(), alertClusterColor(RoadAlertCategory.POLICE))
    }

    @Test
    fun alertClusterPriority_putsClosuresAndCrashesAboveOtherAlerts() {
        val priorities = markerAlertCategories.map { alertClusterPriority(it) }
        assertEquals("each marker category has a distinct priority", priorities.size, priorities.toSet().size)
        assertTrue(alertClusterPriority(RoadAlertCategory.CLOSURE) > alertClusterPriority(RoadAlertCategory.CRASH))
        assertTrue(alertClusterPriority(RoadAlertCategory.CRASH) > alertClusterPriority(RoadAlertCategory.HAZARD))
        assertTrue(alertClusterPriority(RoadAlertCategory.HAZARD) > alertClusterPriority(RoadAlertCategory.ROADWORKS))
        assertTrue(alertClusterPriority(RoadAlertCategory.ROADWORKS) > alertClusterPriority(RoadAlertCategory.POLICE))
        assertTrue(alertClusterPriority(RoadAlertCategory.POLICE) > alertClusterPriority(RoadAlertCategory.SPEED_CAMERA))
    }

    @Test
    fun clusterTargetZoom_expandsPastCurrentZoomAndCapsAtMaxZoom() {
        assertEquals("a tapped cluster zooms to its expansion zoom", 15.0, clusterTargetZoom(10.0, 15, 20.0), 0.0)
        assertEquals("a known expansion always zooms in", 15.0, clusterTargetZoom(14.0, 14, 20.0), 0.0)
        assertEquals("without an expansion zoom it still zooms in", 12.0, clusterTargetZoom(10.0, null, 20.0), 0.0)
        assertEquals("the zoom never passes the map maximum", 20.0, clusterTargetZoom(19.5, null, 20.0), 0.0)
    }
}
