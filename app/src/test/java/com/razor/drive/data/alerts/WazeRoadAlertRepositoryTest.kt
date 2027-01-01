package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeRoadAlertRepositoryTest {

    private val center = GeoPoint(37.7749, -122.4194)
    private var now = 1_700_000_000_000L
    private val driverReports = FakeDriverReportSource()
    private val feed = FakeAlertFeedSource()
    private val repository = WazeRoadAlertRepository(driverReports, feed) { now }

    private fun alert(
        id: String,
        category: RoadAlertCategory,
        reportedAtMillis: Long? = null,
        thumbsUpCount: Int = 0,
    ) = RoadAlert(
        id = id,
        category = category,
        location = center,
        reportedAtMillis = reportedAtMillis,
        thumbsUpCount = thumbsUpCount,
    )

    private fun jam(id: String) =
        TrafficJam(id = id, level = 2, points = listOf(center, GeoPoint(37.78, -122.41)))

    @Test
    fun refresh_mergesDriverReportsFeedAlertsAndJamsAroundCenter() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE), alert("shared", RoadAlertCategory.CRASH))
        feed.feed = AlertFeed(
            alerts = listOf(
                alert("shared", RoadAlertCategory.HAZARD, thumbsUpCount = 14),
                alert("feed-1", RoadAlertCategory.CLOSURE, thumbsUpCount = 3),
            ),
            jams = listOf(jam("jam-1")),
        )

        val result = repository.refresh(center, includeAlerts = true, includeTraffic = true)

        assertEquals(listOf("driver-1", "shared", "feed-1"), result.alerts.map { it.id })
        assertEquals(RoadAlertCategory.CRASH, result.alerts.first { it.id == "shared" }.category)
        assertEquals(
            "the feed thumbs-up count fills in for the same driver report",
            14,
            result.alerts.first { it.id == "shared" }.thumbsUpCount,
        )
        assertEquals(3, result.alerts.first { it.id == "feed-1" }.thumbsUpCount)
        assertEquals(listOf("jam-1"), result.jams.map { it.id })
        val expectedBounds = AlertBounds.around(center, WazeRoadAlertRepository.QUERY_RADIUS_METERS)
        assertEquals(expectedBounds, driverReports.requestedBounds.single())
        assertEquals(expectedBounds, feed.requestedBounds.single())
        assertEquals(listOf(true to true), feed.requests)
        val requestedCenter = driverReports.centers.single()
        assertEquals(center.latitude, requestedCenter.latitude, 1e-9)
        assertEquals(center.longitude, requestedCenter.longitude, 1e-9)
    }

    @Test
    fun refresh_keepsEarlierReportsWhenSourcesFail() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE))
        feed.feed = AlertFeed(jams = listOf(jam("jam-1")))
        repository.refresh(center, includeAlerts = true, includeTraffic = true)

        driverReports.error = IllegalStateException("offline")
        feed.error = IllegalStateException("blocked")
        now += 15_000
        val result = repository.refresh(center, includeAlerts = true, includeTraffic = true)

        assertEquals(listOf("driver-1"), result.alerts.map { it.id })
        assertEquals(listOf("jam-1"), result.jams.map { it.id })
    }

    @Test
    fun refresh_trafficOnly_usesDriverTrafficWithoutAlertsAndAsksFeedForTrafficOnly() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE))
        driverReports.jams = listOf(jam("rtjam-1"))
        feed.feed = AlertFeed(alerts = listOf(alert("feed-1", RoadAlertCategory.CLOSURE)), jams = listOf(jam("jam-1")))

        val result = repository.refresh(center, includeAlerts = false, includeTraffic = true)

        assertEquals(1, driverReports.centers.size)
        assertEquals(listOf(false to true), feed.requests)
        assertTrue("driver alerts are left out when alerts are off", result.alerts.isEmpty())
        assertEquals(listOf("rtjam-1", "jam-1"), result.jams.map { it.id })
    }

    @Test
    fun refresh_usesDriverTrafficJamsWhenFeedIsUnavailable() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE))
        driverReports.jams = listOf(jam("rtjam-1"))
        feed.error = IllegalStateException("HTTP 403")

        val result = repository.refresh(center, includeAlerts = true, includeTraffic = true)

        assertEquals(listOf("driver-1"), result.alerts.map { it.id })
        assertEquals(listOf("rtjam-1"), result.jams.map { it.id })
    }

    @Test
    fun refresh_omitsJamsWhenTrafficIsOff() = runTest {
        feed.feed = AlertFeed(alerts = listOf(alert("feed-1", RoadAlertCategory.CLOSURE)), jams = listOf(jam("jam-1")))

        val result = repository.refresh(center, includeAlerts = true, includeTraffic = false)

        assertEquals(listOf("feed-1"), result.alerts.map { it.id })
        assertTrue(result.jams.isEmpty())
        assertEquals(listOf(true to false), feed.requests)
    }

    @Test
    fun alertsOlderThanRetentionWindowDropOut() = runTest {
        driverReports.reports = listOf(alert("published", RoadAlertCategory.POLICE, reportedAtMillis = now))
        repository.refresh(center, includeAlerts = true, includeTraffic = false)
        driverReports.reports = emptyList()

        now += AlertRetention.MAX_REPORT_AGE_MILLIS + 1
        val result = repository.refresh(center, includeAlerts = true, includeTraffic = false)

        assertTrue(result.alerts.isEmpty())
    }

    @Test
    fun thumbsUp_delegatesToDriverReportsAndReportsAcceptance() = runTest {
        driverReports.thumbsUpAccepted = true
        assertTrue(repository.thumbsUp("driver-1"))
        assertEquals(listOf("driver-1"), driverReports.thumbsUpIds)

        driverReports.thumbsUpAccepted = false
        assertFalse(repository.thumbsUp("feed-only"))
        assertEquals(listOf("driver-1", "feed-only"), driverReports.thumbsUpIds)
    }

    @Test
    fun notThere_delegatesToDriverReportsAndReportsAcceptance() = runTest {
        driverReports.notThereAccepted = true
        assertTrue(repository.notThere("driver-1"))
        assertEquals(listOf("driver-1"), driverReports.notThereIds)

        driverReports.notThereAccepted = false
        assertFalse(repository.notThere("feed-only"))
        assertEquals(listOf("driver-1", "feed-only"), driverReports.notThereIds)
    }

    @Test
    fun clear_dropsRetainedReportsAndDriverSession() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE))
        repository.refresh(center, includeAlerts = true, includeTraffic = false)

        repository.clear()

        assertEquals(1, driverReports.clearCount)
        driverReports.reports = emptyList()
        val result = repository.refresh(center, includeAlerts = true, includeTraffic = false)
        assertTrue(result.alerts.isEmpty())
    }

    @Test
    fun refresh_rethrowsCancellation() = runTest {
        driverReports.error = CancellationException("stopped")

        var caught = false
        try {
            repository.refresh(center, includeAlerts = true, includeTraffic = false)
        } catch (_: CancellationException) {
            caught = true
        }

        assertTrue(caught)
        assertFalse(driverReports.centers.isEmpty())
    }

    private class FakeDriverReportSource : DriverReportSource {
        var reports: List<RoadAlert>? = null
        var jams: List<TrafficJam>? = null
        var error: Exception? = null
        var thumbsUpAccepted: Boolean = false
        val thumbsUpIds = mutableListOf<String>()
        var notThereAccepted: Boolean = false
        val notThereIds = mutableListOf<String>()
        val requestedBounds = mutableListOf<AlertBounds>()
        val centers = mutableListOf<GeoPoint>()
        var clearCount: Int = 0
            private set

        override suspend fun fetchReports(bounds: AlertBounds): List<RoadAlert>? =
            fetchAlertsAndTraffic(bounds)?.alerts

        override suspend fun fetchAlertsAndTraffic(bounds: AlertBounds): AlertFeed? {
            requestedBounds += bounds
            centers += bounds.center
            error?.let { throw it }
            val alerts = reports
            val jamLines = jams
            if (alerts == null && jamLines == null) return null
            return AlertFeed(alerts = alerts.orEmpty(), jams = jamLines.orEmpty())
        }

        override suspend fun thumbsUp(alertId: String): Boolean {
            thumbsUpIds += alertId
            return thumbsUpAccepted
        }

        override suspend fun notThere(alertId: String): Boolean {
            notThereIds += alertId
            return notThereAccepted
        }

        override fun clear() {
            clearCount++
        }
    }

    private class FakeAlertFeedSource : AlertFeedSource {
        var feed: AlertFeed? = null
        var error: Exception? = null
        val requestedBounds = mutableListOf<AlertBounds>()
        val requests = mutableListOf<Pair<Boolean, Boolean>>()

        override suspend fun fetchFeed(bounds: AlertBounds, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed? {
            requestedBounds += bounds
            requests += includeAlerts to includeTraffic
            error?.let { throw it }
            return feed
        }
    }
}
