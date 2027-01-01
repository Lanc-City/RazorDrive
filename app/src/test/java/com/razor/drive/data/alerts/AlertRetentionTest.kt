package com.razor.drive.data.alerts

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertRetentionTest {

    private val now = 1_700_000_000_000L
    private val age = AlertRetention.MAX_REPORT_AGE_MILLIS

    private fun alert(
        id: String,
        reportedAtMillis: Long? = null,
        category: RoadAlertCategory = RoadAlertCategory.POLICE,
    ) = RoadAlert(
        id = id,
        category = category,
        location = GeoPoint(37.7749, -122.4194),
        reportedAtMillis = reportedAtMillis,
    )

    private fun jam(id: String, reportedAtMillis: Long? = null) = TrafficJam(
        id = id,
        level = 2,
        points = listOf(GeoPoint(37.7749, -122.4194), GeoPoint(37.78, -122.41)),
        reportedAtMillis = reportedAtMillis,
    )

    @Test
    fun ingest_mergesReportsAndReplacesSameId() {
        val retention = AlertRetention()

        retention.ingest(AlertFeed(alerts = listOf(alert("a1"), alert("a2")), jams = listOf(jam("j1"))), now)
        val updated = retention.ingest(
            AlertFeed(alerts = listOf(alert("a2", category = RoadAlertCategory.CRASH), alert("a3"))),
            now + 1000,
        )

        assertEquals(listOf("a1", "a2", "a3"), updated.alerts.map { it.id })
        assertEquals(RoadAlertCategory.CRASH, updated.alerts.first { it.id == "a2" }.category)
        assertEquals(listOf("j1"), updated.jams.map { it.id })
    }

    @Test
    fun failedOrEmptyFetch_keepsEarlierReportsButStillPrunes() {
        val retention = AlertRetention()
        retention.ingest(
            AlertFeed(
                alerts = listOf(alert("fresh", reportedAtMillis = now)),
                jams = listOf(jam("jam-fresh", reportedAtMillis = now)),
            ),
            now,
        )

        val afterFailure = retention.ingest(null, now + 5_000)
        assertEquals(listOf("fresh"), afterFailure.alerts.map { it.id })
        assertEquals(listOf("jam-fresh"), afterFailure.jams.map { it.id })

        val afterEmpty = retention.ingest(AlertFeed.EMPTY, now + 5_000)
        assertEquals(1, afterEmpty.alerts.size)

        val afterAging = retention.ingest(null, now + age + 1)
        assertTrue(afterAging.isEmpty)
    }

    @Test
    fun oldReports_arePrunedByPublishTime() {
        val retention = AlertRetention()
        retention.ingest(
            AlertFeed(alerts = listOf(alert("old", reportedAtMillis = now - age - 1), alert("new", reportedAtMillis = now))),
            now,
        )

        val snapshot = retention.snapshot()

        assertEquals(listOf("new"), snapshot.alerts.map { it.id })
    }

    @Test
    fun longLivedClosure_staysWhileItKeepsArrivingEvenWhenItsReportTimeIsOld() {
        val retention = AlertRetention()
        val oldClosure = alert(
            "closure-1",
            reportedAtMillis = now - 18L * 24 * 60 * 60 * 1000L,
            category = RoadAlertCategory.CLOSURE,
        )

        val first = retention.ingest(AlertFeed(alerts = listOf(oldClosure)), now)
        assertEquals("an old closure report from Waze must still show", listOf("closure-1"), first.alerts.map { it.id })

        // The feed keeps reporting the closure, so it stays past the normal report age.
        val later = retention.ingest(AlertFeed(alerts = listOf(oldClosure)), now + age + 1)
        assertEquals(listOf("closure-1"), later.alerts.map { it.id })

        // Once the closure stops arriving, it expires like any other report.
        assertTrue(retention.ingest(null, now + 2 * age + 2).alerts.isEmpty())
    }

    @Test
    fun reportsWithoutPublishTime_expireFromWhenTheyWereFirstSeen() {
        val retention = AlertRetention()
        retention.ingest(AlertFeed(alerts = listOf(alert("no-time"))), now)

        assertEquals(1, retention.ingest(null, now + age).alerts.size)
        assertTrue(retention.ingest(null, now + age + 1).alerts.isEmpty())
    }

    @Test
    fun clear_dropsEverything() {
        val retention = AlertRetention()
        retention.ingest(AlertFeed(alerts = listOf(alert("a1")), jams = listOf(jam("j1"))), now)

        val cleared = retention.clear()

        assertTrue(cleared.isEmpty)
        assertTrue(retention.snapshot().isEmpty)
    }
}
