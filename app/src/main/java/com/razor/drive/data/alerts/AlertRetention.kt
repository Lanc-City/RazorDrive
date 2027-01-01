package com.razor.drive.data.alerts

import com.razor.drive.model.AlertFeed
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam

/**
 * In-memory cache of recent live reports.
 *
 * Entries older than [maxReportAgeMillis] are removed using the report time when present, otherwise
 * the time the report was first kept. Road closures age from when they were last fetched instead,
 * because a closure can stay in place for days or weeks while its report time stays old. A null,
 * failed, or empty fetch never wipes existing entries; it only prunes expired ones.
 */
class AlertRetention(private val maxReportAgeMillis: Long = MAX_REPORT_AGE_MILLIS) {

    private data class KeptAlert(val alert: RoadAlert, val firstSeenAtMillis: Long)
    private data class KeptJam(val jam: TrafficJam, val firstSeenAtMillis: Long)

    private val alerts = LinkedHashMap<String, KeptAlert>()
    private val jams = LinkedHashMap<String, KeptJam>()

    /** Merges [feed] into the retained set and returns everything still valid at [nowMillis]. */
    @Synchronized
    fun ingest(feed: AlertFeed?, nowMillis: Long): AlertFeed {
        prune(nowMillis)
        if (feed != null && !feed.isEmpty) {
            feed.alerts.forEach { alerts[it.id] = KeptAlert(it, nowMillis) }
            feed.jams.forEach { jams[it.id] = KeptJam(it, nowMillis) }
            prune(nowMillis)
        }
        return snapshot()
    }

    /** Drops every retained report. */
    @Synchronized
    fun clear(): AlertFeed {
        alerts.clear()
        jams.clear()
        return AlertFeed.EMPTY
    }

    /** Everything retained right now. */
    @Synchronized
    fun snapshot(): AlertFeed = AlertFeed(
        alerts = alerts.values.map { it.alert },
        jams = jams.values.map { it.jam },
    )

    private fun prune(nowMillis: Long) {
        val alertIterator = alerts.values.iterator()
        while (alertIterator.hasNext()) {
            val kept = alertIterator.next()
            val base = if (kept.alert.category == RoadAlertCategory.CLOSURE) {
                kept.firstSeenAtMillis
            } else {
                kept.alert.reportedAtMillis?.takeIf { it > 0L } ?: kept.firstSeenAtMillis
            }
            if (nowMillis - base > maxReportAgeMillis) alertIterator.remove()
        }
        val jamIterator = jams.values.iterator()
        while (jamIterator.hasNext()) {
            val kept = jamIterator.next()
            val base = kept.jam.reportedAtMillis?.takeIf { it > 0L } ?: kept.firstSeenAtMillis
            if (nowMillis - base > maxReportAgeMillis) jamIterator.remove()
        }
    }

    companion object {
        const val MAX_REPORT_AGE_MILLIS = 45 * 60 * 1000L
    }
}
