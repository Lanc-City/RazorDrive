package com.razor.drive.data.location

import android.content.Context
import com.razor.drive.model.GeoPoint

/**
 * Keeps the last accepted device fix between launches, so the map can open at the driver's area
 * before a fresh GPS fix arrives. Call [read] and [write] off the main thread when possible.
 */
interface LocationSeedStore {
    /** Returns the saved fix, or null when none is saved or the saved values are invalid. */
    fun read(): LocationFix?

    /** Saves [fix] as the location seed for the next app start. */
    fun write(fix: LocationFix)

    companion object {
        /** Does nothing. Used where no persistent seed is needed, for example in unit tests. */
        val None: LocationSeedStore = object : LocationSeedStore {
            override fun read(): LocationFix? = null

            override fun write(fix: LocationFix) = Unit
        }
    }
}

/**
 * [LocationSeedStore] backed by a small private SharedPreferences file. The speed is not saved:
 * a seed only places the camera, so the HUD never shows a stale speed before the first real fix.
 */
class SharedPreferencesLocationSeedStore(context: Context) : LocationSeedStore {

    private val appContext = context.applicationContext

    // Loaded on first use, which is off the main thread, so app start does no extra disk read.
    private val preferences by lazy {
        appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    }

    override fun read(): LocationFix? {
        val preferences = preferences
        if (!preferences.contains(KEY_LATITUDE) || !preferences.contains(KEY_LONGITUDE)) return null
        val latitude = Double.fromBits(preferences.getLong(KEY_LATITUDE, 0L))
        val longitude = Double.fromBits(preferences.getLong(KEY_LONGITUDE, 0L))
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val accuracy = preferences.getFloat(KEY_ACCURACY, 0f).takeIf { it.isFinite() && it > 0f } ?: 0f
        val heading = preferences.getFloat(KEY_HEADING, Float.NaN).takeIf { it.isFinite() }
        return LocationFix(
            coordinate = GeoPoint(latitude = latitude, longitude = longitude),
            accuracyMeters = accuracy,
            speedMph = 0f,
            headingDegrees = heading,
        )
    }

    override fun write(fix: LocationFix) {
        preferences.edit()
            .putLong(KEY_LATITUDE, fix.coordinate.latitude.toRawBits())
            .putLong(KEY_LONGITUDE, fix.coordinate.longitude.toRawBits())
            .putFloat(KEY_ACCURACY, fix.accuracyMeters)
            .putFloat(KEY_HEADING, fix.headingDegrees ?: Float.NaN)
            .apply()
    }

    private companion object {
        const val FILE_NAME = "razor_location_seed"
        const val KEY_LATITUDE = "latitude"
        const val KEY_LONGITUDE = "longitude"
        const val KEY_ACCURACY = "accuracy_meters"
        const val KEY_HEADING = "heading_degrees"
    }
}
