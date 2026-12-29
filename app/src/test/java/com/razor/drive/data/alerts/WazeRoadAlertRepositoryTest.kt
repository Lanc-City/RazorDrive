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

    private fun alert(id: String, category: RoadAlertCategory, reportedAtMillis: Long? = null) =
        RoadAlert(id = id, category = category, location = center, reportedAtMillis = reportedAtMillis)

    private fun jam(id: String) =
        TrafficJam(id = id, level = 2, points = listOf(center, GeoPoint(37.78, -122.41)))

    @Test
    fun refresh_mergesDriverReportsFeedAlertsAndJamsAroundCenter() = runTest {
        driverReports.reports = listOf(alert("driver-1", RoadAlertCategory.POLICE), alert("shared", RoadAlertCategory.CRASH))
        feed.feed = AlertFeed(
            alerts = listOf(alert("shared", RoadAlertCategory.HAZARD), alert("feed-1", RoadAlertCategory.CLOSURE)),
            jams = listOf(jam("jam-1")),
        )

        val result = repository.refresh(center, includeAlerts = true, includeTraffic = true)

        assertEquals(listOf("driver-1", "shared", "feed-1"), result.alerts.map { it.id })
        assertEquals(RoadAlertCategory.CRASH, result.alerts.first { it.id == "shared" }.category)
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
    fun refresh_trafficOnly_skipsDriverReportsAndAsksFeedForTrafficOnly() = runTest {
        feed.feed = AlertFeed(alerts = listOf(alert("feed-1", RoadAlertCategory.CLOSURE)), jams = listOf(jam("jam-1")))

        val result = repository.refresh(center, includeAlerts = false, includeTraffic = true)

        assertTrue(driverReports.centers.isEmpty())
        assertEquals(listOf(false to true), feed.requests)
        assertTrue(result.alerts.isEmpty())
        assertEquals(listOf("jam-1"), result.jams.map { it.id })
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
        var error: Exception? = null
        val requestedBounds = mutableListOf<AlertBounds>()
        val centers = mutableListOf<GeoPoint>()
        var clearCount: Int = 0
            private set

        override suspend fun fetchReports(bounds: AlertBounds): List<RoadAlert>? {
            requestedBounds += bounds
            centers += bounds.center
            error?.let { throw it }
            return reports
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
