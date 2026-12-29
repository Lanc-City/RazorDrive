package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.TrafficJam
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Live Waze road reports for the map. */
interface RoadAlertRepository {
    /**
     * Fetches live reports around [center] and merges them into the retained set.
     * [includeAlerts] fetches map markers; [includeTraffic] fetches traffic jam lines.
     * Failed sources keep their earlier reports. Throws only on cancellation.
     */
    suspend fun refresh(center: GeoPoint, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed

    /** Drops the retained reports, anonymous session, and cached data. */
    fun clear()
}

/**
 * [RoadAlertRepository] backed by Waze live reports: driver reports from Waze app servers and the
 * live-map feed for closures and traffic jam lines. Reports stay in memory for 45 minutes. The
 * caller controls when and how often [refresh] runs.
 */
class WazeRoadAlertRepository(
    private val driverReports: DriverReportSource,
    private val feed: AlertFeedSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : RoadAlertRepository {

    private val mutex = Mutex()
    private val retention = AlertRetention()
    private val generation = AtomicInteger(0)

    override suspend fun refresh(center: GeoPoint, includeAlerts: Boolean, includeTraffic: Boolean): AlertFeed =
        mutex.withLock {
            val startGeneration = generation.get()
            val bounds = AlertBounds.around(center, QUERY_RADIUS_METERS)
            val mergedAlerts = LinkedHashMap<String, RoadAlert>()
            val mergedJams = LinkedHashMap<String, TrafficJam>()
            var anySuccess = false

            if (includeAlerts) {
                val reports = try {
                    driverReports.fetchReports(bounds)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (reports != null) {
                    anySuccess = true
                    reports.forEach { mergedAlerts[it.id] = it }
                }
            }
            if (includeAlerts || includeTraffic) {
                val feedResult = try {
                    feed.fetchFeed(bounds, includeAlerts, includeTraffic)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (feedResult != null) {
                    anySuccess = true
                    if (includeAlerts) feedResult.alerts.forEach { mergedAlerts.putIfAbsent(it.id, it) }
                    if (includeTraffic) feedResult.jams.forEach { mergedJams.putIfAbsent(it.id, it) }
                }
            }

            // A clear() that ran while this refresh was in flight wins; do not keep stale reports.
            if (startGeneration != generation.get()) return@withLock AlertFeed.EMPTY
            val fetched = if (anySuccess) {
                AlertFeed(alerts = mergedAlerts.values.toList(), jams = mergedJams.values.toList())
            } else {
                null
            }
            retention.ingest(fetched, clock())
        }

    override fun clear() {
        generation.incrementAndGet()
        retention.clear()
        driverReports.clear()
    }

    companion object {
        /** Radius of the request window around the user or map center. */
        const val QUERY_RADIUS_METERS = 10_000.0
    }
}
