package com.razor.drive.ui.map

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.distanceMiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertSelectionTest {

    private val here = GeoPoint(48.8584, 2.2945)
    private val police = RoadAlert(
        id = "police-1",
        category = RoadAlertCategory.POLICE,
        location = GeoPoint(48.8580, 2.2940),
        roadName = "Avenue Anatole France",
        description = "Speed trap",
        reportedAtMillis = 1_700_000_000_000L,
    )
    private val crash = RoadAlert(
        id = "crash-1",
        category = RoadAlertCategory.CRASH,
        location = GeoPoint(48.8600, 2.3000),
    )
    private val jam = TrafficJam(
        id = "jam-1",
        level = 4,
        points = listOf(GeoPoint(48.8600, 2.3000), GeoPoint(48.8650, 2.3100)),
        street = "Quai Branly",
        reportedAtMillis = 1_699_999_700_000L,
    )
    private val feed = AlertFeed(alerts = listOf(police, crash), jams = listOf(jam))

    @Test
    fun alertTapFromProperties_readsIdAndCategory() {
        assertEquals(AlertTap("police-1", RoadAlertCategory.POLICE), alertTapFromProperties("police-1", "POLICE"))
        assertEquals(AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM), alertTapFromProperties("jam-1", "TRAFFIC_JAM"))
        assertEquals(AlertTap("custom-1", null), alertTapFromProperties("custom-1", null))
        assertNull(alertTapFromProperties(null, "POLICE"))
        assertNull(alertTapFromProperties("  ", "POLICE"))
        assertNull(alertTapFromProperties("police-1", "NOT_A_CATEGORY"))
    }

    @Test
    fun resolveIn_findsAlertByCategoryAndJamLine() {
        val resolved = AlertTap("police-1", RoadAlertCategory.POLICE).resolveIn(feed)!!
        assertEquals("police-1", resolved.id)
        assertEquals(RoadAlertCategory.POLICE, resolved.category)
        assertEquals(police.location, resolved.location)
        assertEquals("Avenue Anatole France", resolved.roadName)
        assertEquals("Speed trap", resolved.description)
        assertEquals(1_700_000_000_000L, resolved.reportedAtMillis)
        assertNull(resolved.jamLevel)

        val resolvedJam = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
        assertEquals("jam-1", resolvedJam.id)
        assertEquals(RoadAlertCategory.TRAFFIC_JAM, resolvedJam.category)
        assertEquals("Quai Branly", resolvedJam.roadName)
        assertEquals(4, resolvedJam.jamLevel)
        assertEquals(jam.points, resolvedJam.jamPoints)
        assertEquals(jam.points.first(), resolvedJam.location)
        assertEquals(1_699_999_700_000L, resolvedJam.reportedAtMillis)
    }

    @Test
    fun resolveIn_matchesCategoryAndIgnoresUnknownReports() {
        assertEquals("police-1", AlertTap("police-1", null).resolveIn(feed)?.id)
        assertEquals("jam-1", AlertTap("jam-1", null).resolveIn(feed)?.id)
        assertNull(AlertTap("police-1", RoadAlertCategory.CRASH).resolveIn(feed))
        assertNull(AlertTap("crash-1", RoadAlertCategory.POLICE).resolveIn(feed))
        assertNull(AlertTap("police-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed))
        assertNull(AlertTap("missing", RoadAlertCategory.POLICE).resolveIn(feed))
        assertNull(AlertTap("missing", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed))
    }

    @Test
    fun distanceMilesFrom_usesPinOrNearestJamPoint() {
        val pinDetails = AlertTap("police-1", RoadAlertCategory.POLICE).resolveIn(feed)!!
        assertEquals(distanceMiles(here, police.location), pinDetails.distanceMilesFrom(here), 1e-9)

        val jamDetails = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
        val firstPoint = distanceMiles(here, jam.points[0])
        val secondPoint = distanceMiles(here, jam.points[1])
        assertTrue(firstPoint < secondPoint)
        assertEquals(firstPoint, jamDetails.distanceMilesFrom(here), 1e-9)
    }

    @Test
    fun formatReportAge_showsJustNowMinutesAndHours() {
        val now = 1_700_000_000_000L

        assertEquals("Just now", formatReportAge(now - 30_000L, now))
        assertEquals("Just now", formatReportAge(now + 5_000L, now))
        assertEquals("1 min ago", formatReportAge(now - 60_000L, now))
        assertEquals("10 min ago", formatReportAge(now - 10 * 60_000L, now))
        assertEquals("59 min ago", formatReportAge(now - 59 * 60_000L, now))
        assertEquals("1 h ago", formatReportAge(now - 60 * 60_000L, now))
        assertEquals("2 h ago", formatReportAge(now - 125 * 60_000L, now))
    }

    @Test
    fun alertCategoryTitleRes_hasATitleForEveryCategory() {
        val titles = RoadAlertCategory.entries.map(::alertCategoryTitleRes)
        assertEquals(RoadAlertCategory.entries.size, titles.toSet().size)
    }

    @Test
    fun jamColors_matchHexAndArgb() {
        assertEquals("#991B1B", jamColorHex(5))
        assertEquals("#DC2626", jamColorHex(4))
        assertEquals("#EF4444", jamColorHex(3))
        assertEquals("#F97316", jamColorHex(2))
        assertEquals("#F59E0B", jamColorHex(0))
        assertEquals(0xFFEF4444.toInt(), jamColorArgb(3))
    }
}
