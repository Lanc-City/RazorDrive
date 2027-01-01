package com.razor.drive.data.location

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.distanceMiles
import kotlin.math.min

/**
 * Throws away GPS fixes that jump somewhere the device cannot have reached.
 *
 * Under a bridge, at a tunnel mouth, or between tall buildings a phone can report a position a
 * few hundred meters away on another road for one fix. If believed, the puck teleports, the
 * forward-only route progress skips ahead for good, and a reroute is worked out for nothing.
 *
 * A fix is kept when the distance from the last kept fix, minus how unsure both fixes are, could
 * be covered at a believable speed in the time between them. Kept fixes keep the jump protection
 * going for only [giveUpMillis]: after that much time with nothing kept, the next fix is taken
 * whatever it says, because the device really is somewhere else (a long tunnel, a ferry, or a
 * fresh cold start).
 *
 * Pure Kotlin with no Android dependency. The location source feeds it fixes with the running
 * clock time they were taken, in milliseconds.
 */
class LocationJumpFilter(
    private val giveUpMillis: Long = GIVE_UP_MILLIS,
) {
    private class Kept(
        val at: GeoPoint,
        val accuracyMeters: Double,
        val speedMetersPerSecond: Double?,
        val elapsedMillis: Long,
        val fromGps: Boolean,
    )

    private var kept: Kept? = null

    /** How many fixes were thrown away since the last kept fix. */
    var dropped: Int = 0
        private set

    /** Forgets the last kept fix, for example when location updates stop and start again. */
    fun reset() {
        kept = null
        dropped = 0
    }

    /**
     * True when the fix at [coordinate] is believable and should be used.
     *
     * @param accuracyMeters Horizontal accuracy radius in meters. Missing or invalid counts as 0.
     * @param speedMetersPerSecond Device speed in meters per second, or null when it is unknown.
     * @param elapsedMillis When the fix was taken, on the running clock, in milliseconds.
     * @param fromGps True when the fix came from the GPS provider. A usable GPS fix replaces a
     *   network fix at once, because a phone-mast or Wi-Fi guess can sit far off even when its
     *   accuracy circle is large.
     */
    fun accept(
        coordinate: GeoPoint,
        accuracyMeters: Double,
        speedMetersPerSecond: Double?,
        elapsedMillis: Long,
        fromGps: Boolean = true,
    ): Boolean {
        val last = kept
        if (last == null || elapsedMillis - last.elapsedMillis >= giveUpMillis || elapsedMillis < last.elapsedMillis) {
            return keep(coordinate, accuracyMeters, speedMetersPerSecond, elapsedMillis, fromGps)
        }
        val seconds = maxOf((elapsedMillis - last.elapsedMillis) / 1000.0, MIN_SECONDS)
        val accuracy = if (accuracyMeters.isFinite() && accuracyMeters > 0.0) accuracyMeters else 0.0
        // A rough fix's own circle cannot excuse a jump of a kilometer: each fix counts for at most
        // [ACCURACY_SLACK_CAP_METERS].
        val slack = min(accuracy, ACCURACY_SLACK_CAP_METERS) + min(last.accuracyMeters, ACCURACY_SLACK_CAP_METERS)
        val distance = distanceMiles(last.at, coordinate) * DrivingRoute.METERS_PER_MILE
        val beyond = distance - slack
        if (beyond <= 0.0 || beyond / seconds <= fastest(last.speedMetersPerSecond, speedMetersPerSecond)) {
            return keep(coordinate, accuracyMeters, speedMetersPerSecond, elapsedMillis, fromGps)
        }
        // A network fix is only a phone-mast or Wi-Fi guess. A usable GPS fix replaces it at once,
        // even when the guess was far off, so a wrong network anchor at start-up cannot hold the
        // first real GPS fix back until the give-up time.
        if (fromGps && !last.fromGps && accuracy <= ROUGH_FIX_METERS) {
            return keep(coordinate, accuracyMeters, speedMetersPerSecond, elapsedMillis, fromGps)
        }
        // The last kept fix was a rough one (a phone mast's guess at start-up or out of a tunnel)
        // and this sharper fix lands inside its circle: that is the GPS settling, not a jump.
        if (accuracy < last.accuracyMeters && last.accuracyMeters > ROUGH_FIX_METERS &&
            distance <= last.accuracyMeters + accuracy
        ) {
            return keep(coordinate, accuracyMeters, speedMetersPerSecond, elapsedMillis, fromGps)
        }
        dropped++
        return false
    }

    private fun keep(
        coordinate: GeoPoint,
        accuracyMeters: Double,
        speedMetersPerSecond: Double?,
        elapsedMillis: Long,
        fromGps: Boolean,
    ): Boolean {
        val accuracy = if (accuracyMeters.isFinite() && accuracyMeters > 0.0) accuracyMeters else 0.0
        val speed = speedMetersPerSecond?.takeIf { it.isFinite() }
        kept = Kept(coordinate, accuracy, speed, elapsedMillis, fromGps)
        dropped = 0
        return true
    }

    companion object {
        /** Time with nothing kept after which the next fix is accepted whatever it says. */
        const val GIVE_UP_MILLIS = 5_000L

        private const val MIN_SECONDS = 0.5
        private const val ACCURACY_SLACK_CAP_METERS = 100.0
        private const val ROUGH_FIX_METERS = 100.0

        /** The most speed believable when the device speed is unknown, in m/s (about 155 mph). */
        private const val MAX_BELIEVABLE_SPEED_MPS = 70.0

        /**
         * The highest speed believed between two fixes, in meters per second: well over what the
         * device reports, capped at [MAX_BELIEVABLE_SPEED_MPS]. An unknown speed falls back to the
         * cap, so a device that does not report speed is never filtered for moving fast.
         */
        fun fastest(beforeMetersPerSecond: Double?, nowMetersPerSecond: Double?): Double {
            val known = listOfNotNull(beforeMetersPerSecond, nowMetersPerSecond)
                .filter { it.isFinite() }
                .maxOrNull() ?: return MAX_BELIEVABLE_SPEED_MPS
            return min(MAX_BELIEVABLE_SPEED_MPS, maxOf(known, 0.0) * 1.3 + 20.0)
        }
    }
}
