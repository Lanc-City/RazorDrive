package com.razor.drive.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.normalizeBearing
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * A position fix from the device.
 *
 * @property coordinate Real device coordinates.
 * @property accuracyMeters Horizontal accuracy radius in meters. 0 when unknown.
 * @property speedMph Speed over ground in miles per hour. 0 when the device has no speed.
 * @property headingDegrees Travel direction in degrees clockwise from north, or null when the device has no bearing.
 */
data class LocationFix(
    val coordinate: GeoPoint,
    val accuracyMeters: Float,
    val speedMph: Float,
    val headingDegrees: Float?,
)

/** Supplies real device position fixes. */
interface LocationSource {
    /**
     * Returns a flow that first emits the best last known location, then continuous updates from the
     * enabled GPS and network providers while collected.
     *
     * Emits nothing and completes when location permission is missing or no provider is enabled.
     */
    fun locationUpdates(): Flow<LocationFix>

    /**
     * Returns the best cached platform location for the initial map camera, even when it is too
     * old to show as the live puck. Returns null when no usable last known location exists.
     * Call off the main thread.
     */
    fun lastKnownSeed(): LocationFix? = null
}

/** True when the app may read location through fine or coarse permission. */
fun Context.hasLocationPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private const val UPDATE_INTERVAL_MILLIS = 1_000L
private const val MAX_UPDATE_DELAY_MILLIS = 2_000L
private const val METERS_PER_SECOND_TO_MPH = 2.2369363

/** Bearings the phone itself rates as rougher than this, in degrees, are not trusted. */
private const val MAX_BEARING_ERROR_DEGREES = 45f

/** Fixes older than this, on the running clock, are too old to show, navigate with, or reroute from. */
private const val MAX_FIX_AGE_MILLIS = 120_000L

/** A network fix is dropped while a GPS fix this recent is at least as accurate. */
private const val GPS_PREFERENCE_WINDOW_MILLIS = 10_000L

/** Fixes rougher than this are too vague to show as the puck or keep as the last known position. */
private const val MAX_USABLE_ACCURACY_METERS = 100f

/** A platform last known location older than this is not used as the initial map camera seed. */
private const val MAX_SEED_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000

/** A platform last known location rougher than this is too vague to seed the map camera. */
private const val MAX_SEED_ACCURACY_METERS = 500f

/**
 * Builds a [LocationFix] from raw platform values. Returns null for coordinates outside the valid range.
 *
 * @param accuracyMeters Horizontal accuracy in meters, or null when the device has none.
 * @param speedMetersPerSecond Speed in meters per second, or null when the device has none.
 * @param bearingDegrees Travel direction in degrees, or null when the device has none.
 * @param bearingAccuracyDegrees Estimated error of [bearingDegrees] in degrees, or null when the
 *   device does not say. A bearing rated at [MAX_BEARING_ERROR_DEGREES] or worse, for example
 *   between tall buildings, is dropped: it can look like driving the wrong way and trip the
 *   off-route checks.
 */
fun locationFixOf(
    latitude: Double,
    longitude: Double,
    accuracyMeters: Float?,
    speedMetersPerSecond: Float?,
    bearingDegrees: Float?,
    bearingAccuracyDegrees: Float? = null,
): LocationFix? {
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    val speedMph = speedMetersPerSecond
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { (it * METERS_PER_SECOND_TO_MPH).toFloat() }
        ?: 0f
    val bearingTrusted = bearingAccuracyDegrees == null ||
        !bearingAccuracyDegrees.isFinite() ||
        bearingAccuracyDegrees < MAX_BEARING_ERROR_DEGREES
    val heading = bearingDegrees
        ?.takeIf { it.isFinite() && bearingTrusted }
        ?.let { normalizeBearing(it.toDouble()).toFloat() }
    return LocationFix(
        coordinate = GeoPoint(latitude = latitude, longitude = longitude),
        accuracyMeters = accuracyMeters?.takeIf { it.isFinite() && it > 0f } ?: 0f,
        speedMph = speedMph,
        headingDegrees = heading,
    )
}

/**
 * [LocationSource] backed by the Android [LocationManager]. No Play Services are needed.
 *
 * Each collection checks the location permission again, sends the most recent last known fix
 * when it is fresh, then requests high-accuracy updates from the GPS and network providers. All
 * update requests are removed when the collection ends.
 *
 * Fixes are filtered before they leave the source:
 * - Fixes older than [MAX_FIX_AGE_MILLIS] are dropped, including a stale last known fix.
 * - A network fix is dropped while a recent GPS fix is at least as accurate.
 * - [LocationJumpFilter] drops fixes that jump farther than the device can have moved, so one
 *   bad fix cannot teleport the puck, skip route progress, or start a reroute for nothing. A
 *   usable GPS fix replaces a network guess at once, so a rough phone-mast fix at start-up does
 *   not hold the puck back until the filter gives up.
 * - A bearing the phone rates as rough is dropped by [locationFixOf].
 * - A last known fix rougher than [MAX_USABLE_ACCURACY_METERS] is not sent as the first position.
 */
class AndroidLocationSource(context: Context) : LocationSource {

    private val appContext = context.applicationContext
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission")
    override fun locationUpdates(): Flow<LocationFix> = callbackFlow {
        if (!appContext.hasLocationPermission()) {
            close()
            return@callbackFlow
        }
        val jumpFilter = LocationJumpFilter()
        var lastGpsFixAtMillis: Long? = null
        var lastGpsAccuracyMeters: Float = Float.MAX_VALUE
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                val now = SystemClock.elapsedRealtime()
                val takenAt = locationTakenAtMillis(location, now)
                if (now - takenAt > MAX_FIX_AGE_MILLIS) return
                val fix = location.toFix() ?: return
                val fromGps = location.provider == LocationManager.GPS_PROVIDER
                // A network fix is only used while GPS has not given a better recent fix.
                val gpsAt = lastGpsFixAtMillis
                if (!fromGps && gpsAt != null && now - gpsAt < GPS_PREFERENCE_WINDOW_MILLIS &&
                    lastGpsAccuracyMeters < fix.accuracyMeters
                ) {
                    return
                }
                val speedMetersPerSecond = if (location.hasSpeed()) location.speed.toDouble() else null
                if (!jumpFilter.accept(
                        fix.coordinate,
                        fix.accuracyMeters.toDouble(),
                        speedMetersPerSecond,
                        takenAt,
                        fromGps = fromGps,
                    )
                ) {
                    return
                }
                if (fromGps) {
                    lastGpsFixAtMillis = now
                    lastGpsAccuracyMeters = fix.accuracyMeters
                }
                trySend(fix)
            }
        }

        // Send the last known location right away so the map can open on the user's real position.
        lastKnownFix()?.let { fix -> trySend(fix) }

        val request = LocationRequestCompat.Builder(UPDATE_INTERVAL_MILLIS)
            .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
            .setMinUpdateDistanceMeters(0f)
            .setMaxUpdateDelayMillis(MAX_UPDATE_DELAY_MILLIS)
            .build()
        val executor = ContextCompat.getMainExecutor(appContext)
        var registered = 0
        for (provider in enabledUpdateProviders()) {
            try {
                LocationManagerCompat.requestLocationUpdates(
                    locationManager,
                    provider,
                    request,
                    executor,
                    listener,
                )
                registered++
            } catch (_: SecurityException) {
                // Permission was revoked between the check and the request.
            } catch (_: IllegalArgumentException) {
                // This provider does not exist on this device.
            }
        }
        if (registered == 0) {
            close()
            return@callbackFlow
        }
        awaitClose { LocationManagerCompat.removeUpdates(locationManager, listener) }
    }

    /**
     * The newest last known location with usable accuracy. Unlike [lastKnownFix], this accepts an
     * older fix, because it only places the map camera at start-up until a fresh fix arrives.
     */
    @SuppressLint("MissingPermission")
    override fun lastKnownSeed(): LocationFix? {
        if (!appContext.hasLocationPermission()) return null
        val nowWallMillis = System.currentTimeMillis()
        val providers = try {
            locationManager.getProviders(true)
        } catch (_: SecurityException) {
            emptyList()
        } + PROVIDERS
        var bestFix: LocationFix? = null
        var bestTakenAt = Long.MIN_VALUE
        var bestAccuracy = Float.MAX_VALUE
        for (provider in providers.distinct()) {
            val location = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } ?: continue
            val takenAt = location.time
            if (takenAt > 0L && nowWallMillis - takenAt > MAX_SEED_AGE_MILLIS) continue
            val fix = location.toFix() ?: continue
            if (fix.accuracyMeters > MAX_SEED_ACCURACY_METERS) continue
            if (bestFix == null || takenAt > bestTakenAt ||
                (takenAt == bestTakenAt && fix.accuracyMeters < bestAccuracy)
            ) {
                bestFix = fix
                bestTakenAt = takenAt
                bestAccuracy = fix.accuracyMeters
            }
        }
        return bestFix?.copy(speedMph = 0f)
    }

    private fun enabledUpdateProviders(): List<String> {
        val enabled = try {
            locationManager.getProviders(true)
        } catch (_: SecurityException) {
            emptyList()
        }
        return PROVIDERS.filter { provider -> enabled.contains(provider) }
    }

    /**
     * The newest last known fix that is still fresh enough to be where the user is now. A fresh,
     * sharper GPS fix wins over a slightly newer network guess. Returns null when no provider has
     * a recent fix.
     */
    @SuppressLint("MissingPermission")
    private fun lastKnownFix(): LocationFix? {
        val now = SystemClock.elapsedRealtime()
        val providers = try {
            locationManager.getProviders(true)
        } catch (_: SecurityException) {
            return null
        } + PROVIDERS
        var newest: KnownFix? = null
        var newestGps: KnownFix? = null
        for (provider in providers.distinct()) {
            val location = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } ?: continue
            val takenAt = locationTakenAtMillis(location, now)
            if (now - takenAt > MAX_FIX_AGE_MILLIS) continue
            val fix = location.toFix() ?: continue
            if (fix.accuracyMeters > MAX_USABLE_ACCURACY_METERS) continue
            val known = KnownFix(location.provider == LocationManager.GPS_PROVIDER, fix, takenAt)
            if (newest == null || takenAt > newest.takenAt) newest = known
            if (known.fromGps && (newestGps == null || takenAt > newestGps.takenAt)) newestGps = known
        }
        val best = newest ?: return null
        val gps = newestGps
        return if (gps != null && gps !== best &&
            best.takenAt - gps.takenAt < GPS_PREFERENCE_WINDOW_MILLIS &&
            gps.fix.accuracyMeters < best.fix.accuracyMeters
        ) {
            gps.fix
        } else {
            best.fix
        }
    }

    /**
     * When [location] was taken, on the running clock, in milliseconds. Falls back to the wall
     * clock difference when the running-clock stamp is missing.
     */
    private fun locationTakenAtMillis(location: Location, nowElapsedMillis: Long): Long = when {
        location.elapsedRealtimeNanos > 0L -> location.elapsedRealtimeNanos / 1_000_000L
        location.time > 0L -> nowElapsedMillis - (System.currentTimeMillis() - location.time)
        else -> nowElapsedMillis
    }

    private fun Location.toFix(): LocationFix? = locationFixOf(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else null,
        speedMetersPerSecond = if (hasSpeed()) speed else null,
        bearingDegrees = if (hasBearing()) bearing else null,
        bearingAccuracyDegrees = if (hasBearingAccuracy()) bearingAccuracyDegrees else null,
    )

    private data class KnownFix(
        val fromGps: Boolean,
        val fix: LocationFix,
        val takenAt: Long,
    )

    private companion object {
        val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    }
}
