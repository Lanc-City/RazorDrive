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

    /**
     * Sends an anonymous thumbs-up for [alertId] to Waze. Returns true only when Waze accepts it.
     * Reports that cannot be confirmed this way keep the default false result.
     */
    suspend fun thumbsUp(alertId: String): Boolean = false

    /**
     * Tells Waze that the report [alertId] is not there. Returns true only when Waze accepts it.
     * Feed-only reports such as map closures keep the default false result.
     */
    suspend fun notThere(alertId: String): Boolean = false

    /** Drops the retained reports, anonymous session, and cached data. */
    fun clear()
}

/**
 * [RoadAlertRepository] backed by Waze live reports: driver reports and traffic jam lines from
 * Waze app servers plus the live-map feed for closures and extra jam lines. Reports stay in
 * memory for 45 minutes. The caller controls when and how often [refresh] runs.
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

            if (includeAlerts || includeTraffic) {
                val live = try {
                    driverReports.fetchAlertsAndTraffic(bounds)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (live != null) {
                    anySuccess = true
                    if (includeAlerts) live.alerts.forEach { mergedAlerts[it.id] = it }
                    if (includeTraffic) live.jams.forEach { mergedJams.putIfAbsent(it.id, it) }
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
                    if (includeAlerts) {
                        feedResult.alerts.forEach { feedAlert ->
                            val known = mergedAlerts[feedAlert.id]
                            mergedAlerts[feedAlert.id] = if (known == null) {
                                feedAlert
                            } else if (known.thumbsUpCount == 0 && feedAlert.thumbsUpCount > 0) {
                                known.copy(thumbsUpCount = feedAlert.thumbsUpCount)
                            } else {
                                known
                            }
                        }
                    }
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

    override suspend fun thumbsUp(alertId: String): Boolean = driverReports.thumbsUp(alertId)

    override suspend fun notThere(alertId: String): Boolean = driverReports.notThere(alertId)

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
