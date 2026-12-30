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
        context = "Near Champ de Mars",
        description = "Speed trap",
        reporter = "wazer_1",
        reportedAtMillis = 1_700_000_000_000L,
        thumbsUpCount = 14,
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
        assertEquals("Near Champ de Mars", resolved.context)
        assertEquals("Speed trap", resolved.description)
        assertEquals("wazer_1", resolved.reporter)
        assertEquals(1_700_000_000_000L, resolved.reportedAtMillis)
        assertEquals(14, resolved.thumbsUpCount)
        assertNull(resolved.jamLevel)

        val resolvedJam = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
        assertEquals("jam-1", resolvedJam.id)
        assertEquals(RoadAlertCategory.TRAFFIC_JAM, resolvedJam.category)
        assertEquals("Quai Branly", resolvedJam.roadName)
        assertEquals(4, resolvedJam.jamLevel)
        assertEquals(jam.points, resolvedJam.jamPoints)
        assertEquals(jam.points.first(), resolvedJam.location)
        assertEquals(1_699_999_700_000L, resolvedJam.reportedAtMillis)
        assertEquals(0, resolvedJam.thumbsUpCount)
        assertEquals(0, AlertTap("crash-1", RoadAlertCategory.CRASH).resolveIn(feed)!!.thumbsUpCount)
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
    fun formatReportAttribution_addsOptionalReporterToAge() {
        val now = 1_700_000_000_000L
        val reportedAt = now - 27 * 60_000L

        assertEquals("27 min ago by usa_yvpoibml", formatReportAttribution(reportedAt, "usa_yvpoibml", now))
        assertEquals("27 min ago", formatReportAttribution(reportedAt, null, now))
        assertEquals("27 min ago", formatReportAttribution(reportedAt, "   ", now))
        assertEquals("Reported by usa_yvpoibml", formatReportAttribution(null, " usa_yvpoibml ", now))
        assertNull(formatReportAttribution(null, null, now))
        assertNull(formatReportAttribution(null, "  ", now))
    }

    @Test
    fun contextLine_joinsRoadAndContextAndFallsBackToDescription() {
        val base = AlertDetails(
            id = "a1",
            category = RoadAlertCategory.POLICE,
            location = police.location,
        )

        assertEquals(
            "SR-74 · Carlisle Ave Near West Manchester",
            base.copy(roadName = "SR-74", context = "Carlisle Ave Near West Manchester").contextLine(),
        )
        assertEquals(
            "Market Street · Speed trap",
            base.copy(roadName = "Market Street", description = "Speed trap").contextLine(),
        )
        assertEquals(
            "Market Street · Speed trap",
            base.copy(roadName = "Market Street", context = "Market Street", description = "Speed trap").contextLine(),
        )
        assertEquals("Market Street", base.copy(roadName = "Market Street", context = " ", description = "").contextLine())
        assertEquals("Near 2nd Street", base.copy(roadName = null, context = "Near 2nd Street").contextLine())
        assertNull(base.contextLine())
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
