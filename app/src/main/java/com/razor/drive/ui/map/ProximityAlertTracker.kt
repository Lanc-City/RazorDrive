package com.razor.drive.ui.map

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.distanceMiles

/**
 * Decides when an approaching map item (a Waze alert or a DeFlock camera) earns a voice alert.
 *
 * Every item that was announced is remembered by its id with the time of the alert. A remembered
 * item is skipped on later location updates, so one approach never repeats the warning. The memory
 * of an item is dropped when the driver is farther than the leave-behind distance from it, when the
 * item is no longer among the candidates, or when [COOLDOWN_MILLIS] has passed since the alert, so
 * a later approach can warn again.
 */
class ProximityAlertTracker(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val notifiedAtMillis = mutableMapOf<String, Long>()

    /**
     * Checks [candidates] against the driver at [position]. Returns the nearest candidate within
     * [thresholdMeters] that was not announced yet and records its [idOf] id, or null when none
     * qualifies. [candidates] must already be filtered by the matching map switches.
     */
    fun <T> nextAlert(
        position: GeoPoint,
        candidates: List<T>,
        thresholdMeters: Double,
        idOf: (T) -> String,
        locationOf: (T) -> GeoPoint,
        nowMillis: Long = clock(),
    ): T? {
        notifiedAtMillis.entries.removeAll { (_, notifiedAt) -> nowMillis - notifiedAt >= COOLDOWN_MILLIS }
        val leaveBehindMeters = maxOf(LEAVE_BEHIND_MIN_METERS, thresholdMeters * LEAVE_BEHIND_FACTOR)
        val nearby = candidates
            .map { candidate -> candidate to distanceMeters(position, locationOf(candidate)) }
            .filter { (_, meters) -> meters <= leaveBehindMeters }
        val nearbyIds = nearby.mapTo(HashSet()) { (candidate, _) -> idOf(candidate) }
        // Forget items the driver has passed, left far behind, or that are no longer shown.
        notifiedAtMillis.keys.retainAll(nearbyIds)
        val target = nearby
            .filter { (candidate, meters) -> meters <= thresholdMeters && idOf(candidate) !in notifiedAtMillis }
            .minByOrNull { (_, meters) -> meters }
            ?.first
            ?: return null
        notifiedAtMillis[idOf(target)] = nowMillis
        return target
    }

    /** Forgets every announced item. */
    fun clear() {
        notifiedAtMillis.clear()
    }

    private fun distanceMeters(from: GeoPoint, to: GeoPoint): Double =
        distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

    companion object {
        /** How long an announced item stays in the notified set at most. */
        const val COOLDOWN_MILLIS = 15 * 60_000L
        private const val LEAVE_BEHIND_MIN_METERS = 2_000.0
        private const val LEAVE_BEHIND_FACTOR = 2.5
    }
}
