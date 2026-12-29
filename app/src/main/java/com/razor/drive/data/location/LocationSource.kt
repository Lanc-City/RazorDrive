package com.razor.drive.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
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
}

/** True when the app may read location through fine or coarse permission. */
fun Context.hasLocationPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private const val UPDATE_INTERVAL_MILLIS = 1_000L
private const val MAX_UPDATE_DELAY_MILLIS = 2_000L
private const val METERS_PER_SECOND_TO_MPH = 2.2369363

/**
 * Builds a [LocationFix] from raw platform values. Returns null for coordinates outside the valid range.
 *
 * @param accuracyMeters Horizontal accuracy in meters, or null when the device has none.
 * @param speedMetersPerSecond Speed in meters per second, or null when the device has none.
 * @param bearingDegrees Travel direction in degrees, or null when the device has none.
 */
fun locationFixOf(
    latitude: Double,
    longitude: Double,
    accuracyMeters: Float?,
    speedMetersPerSecond: Float?,
    bearingDegrees: Float?,
): LocationFix? {
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    val speedMph = speedMetersPerSecond
        ?.takeIf { it.isFinite() && it > 0f }
        ?.let { (it * METERS_PER_SECOND_TO_MPH).toFloat() }
        ?: 0f
    val heading = bearingDegrees
        ?.takeIf { it.isFinite() }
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
 * immediately, then requests high-accuracy updates from the GPS and network providers. All update
 * requests are removed when the collection ends.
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
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                location.toFix()?.let { fix -> trySend(fix) }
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

    private fun enabledUpdateProviders(): List<String> {
        val enabled = try {
            locationManager.getProviders(true)
        } catch (_: SecurityException) {
            emptyList()
        }
        return PROVIDERS.filter { provider -> enabled.contains(provider) }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnownFix(): LocationFix? {
        val providers = try {
            locationManager.getProviders(true)
        } catch (_: SecurityException) {
            return null
        } + PROVIDERS
        var newest: Location? = null
        for (provider in providers.distinct()) {
            val location = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } ?: continue
            if (location.toFix() == null) continue
            val current = newest
            if (current == null || location.elapsedRealtimeNanos > current.elapsedRealtimeNanos) {
                newest = location
            }
        }
        return newest?.toFix()
    }

    private fun Location.toFix(): LocationFix? = locationFixOf(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else null,
        speedMetersPerSecond = if (hasSpeed()) speed else null,
        bearingDegrees = if (hasBearing()) bearing else null,
    )

    private companion object {
        val PROVIDERS = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    }
}
