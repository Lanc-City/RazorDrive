package com.razor.drive.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.razor.drive.model.AppSettings
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.MapStyle
import com.razor.drive.model.MapViewMode
import com.razor.drive.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Persistent app settings. */
interface SettingsRepository {
    val settings: Flow<AppSettings>

    /** Ids of alerts the driver marked "Not there" on this device. */
    val dismissedAlertIds: Flow<Set<String>>

    suspend fun setMapStyle(style: MapStyle)

    suspend fun setMapViewMode(mode: MapViewMode)

    suspend fun setAutoZoom(enabled: Boolean)

    suspend fun setBuildings3D(enabled: Boolean)

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setDynamicColor(enabled: Boolean)

    suspend fun setSearchFallback(enabled: Boolean)

    suspend fun setUseWithoutGoogle(enabled: Boolean)

    suspend fun setOnboardingCompleted(completed: Boolean)

    suspend fun setAlertsEnabled(enabled: Boolean)

    suspend fun setAlertPolice(enabled: Boolean)

    suspend fun setAlertCrashes(enabled: Boolean)

    suspend fun setAlertHazards(enabled: Boolean)

    suspend fun setAlertStoppedCars(enabled: Boolean)

    suspend fun setAlertRoadworks(enabled: Boolean)

    suspend fun setAlertClosures(enabled: Boolean)

    suspend fun setAlertTrafficJams(enabled: Boolean)

    suspend fun setDeFlockEnabled(enabled: Boolean)

    suspend fun setAlertVoiceEnabled(enabled: Boolean)

    suspend fun setAlertDistance(distance: AlertDistance)

    suspend fun setSpeedLimitWarning(enabled: Boolean)

    /** Saves one alert id as locally dismissed, so its card and map mark stay hidden. */
    suspend fun dismissAlert(alertId: String)
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "razor_settings")

/** [SettingsRepository] backed by Jetpack DataStore. */
class DataStoreSettingsRepository(context: Context) : SettingsRepository {

    private val dataStore = context.applicationContext.settingsDataStore

    override val settings: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences ->
            val defaults = AppSettings()
            AppSettings(
                mapStyle = preferences[Keys.MAP_STYLE]
                    ?.let { name -> MapStyle.entries.firstOrNull { it.name == name } }
                    ?: defaults.mapStyle,
                mapViewMode = preferences[Keys.MAP_VIEW_MODE]
                    ?.let { name -> MapViewMode.entries.firstOrNull { it.name == name } }
                    ?: defaults.mapViewMode,
                autoZoom = preferences[Keys.AUTO_ZOOM] ?: defaults.autoZoom,
                buildings3D = preferences[Keys.BUILDINGS_3D] ?: defaults.buildings3D,
                themeMode = preferences[Keys.THEME_MODE]
                    ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                    ?: defaults.themeMode,
                dynamicColor = preferences[Keys.DYNAMIC_COLOR] ?: defaults.dynamicColor,
                searchFallback = preferences[Keys.SEARCH_FALLBACK] ?: defaults.searchFallback,
                useWithoutGoogle = preferences[Keys.USE_WITHOUT_GOOGLE] ?: defaults.useWithoutGoogle,
                onboardingCompleted = preferences[Keys.ONBOARDING_COMPLETED] ?: defaults.onboardingCompleted,
                alertsEnabled = preferences[Keys.ALERTS_ENABLED] ?: defaults.alertsEnabled,
                alertPolice = preferences[Keys.ALERT_POLICE] ?: defaults.alertPolice,
                alertCrashes = preferences[Keys.ALERT_CRASHES] ?: defaults.alertCrashes,
                alertHazards = preferences[Keys.ALERT_HAZARDS] ?: defaults.alertHazards,
                alertStoppedCars = preferences[Keys.ALERT_STOPPED_CARS] ?: defaults.alertStoppedCars,
                alertRoadworks = preferences[Keys.ALERT_ROADWORKS] ?: defaults.alertRoadworks,
                alertClosures = preferences[Keys.ALERT_CLOSURES] ?: defaults.alertClosures,
                alertTrafficJams = preferences[Keys.ALERT_TRAFFIC_JAMS] ?: defaults.alertTrafficJams,
                deFlockEnabled = preferences[Keys.DEFLOCK_ENABLED] ?: defaults.deFlockEnabled,
                alertVoiceEnabled = preferences[Keys.ALERT_VOICE_ENABLED] ?: defaults.alertVoiceEnabled,
                alertDistance = preferences[Keys.ALERT_DISTANCE]
                    ?.let { name -> AlertDistance.entries.firstOrNull { it.name == name } }
                    ?: defaults.alertDistance,
                speedLimitWarning = preferences[Keys.SPEED_LIMIT_WARNING] ?: defaults.speedLimitWarning,
            )
        }

    override val dismissedAlertIds: Flow<Set<String>> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { preferences -> preferences[Keys.DISMISSED_ALERT_IDS] ?: emptySet() }

    override suspend fun setMapStyle(style: MapStyle) {
        dataStore.edit { it[Keys.MAP_STYLE] = style.name }
    }

    override suspend fun setMapViewMode(mode: MapViewMode) {
        dataStore.edit { it[Keys.MAP_VIEW_MODE] = mode.name }
    }

    override suspend fun setAutoZoom(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_ZOOM] = enabled }
    }

    override suspend fun setBuildings3D(enabled: Boolean) {
        dataStore.edit { it[Keys.BUILDINGS_3D] = enabled }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    override suspend fun setSearchFallback(enabled: Boolean) {
        dataStore.edit { it[Keys.SEARCH_FALLBACK] = enabled }
    }

    override suspend fun setUseWithoutGoogle(enabled: Boolean) {
        dataStore.edit { it[Keys.USE_WITHOUT_GOOGLE] = enabled }
    }

    override suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    override suspend fun setAlertsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERTS_ENABLED] = enabled }
    }

    override suspend fun setAlertPolice(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_POLICE] = enabled }
    }

    override suspend fun setAlertCrashes(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_CRASHES] = enabled }
    }

    override suspend fun setAlertHazards(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_HAZARDS] = enabled }
    }

    override suspend fun setAlertStoppedCars(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_STOPPED_CARS] = enabled }
    }

    override suspend fun setAlertRoadworks(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_ROADWORKS] = enabled }
    }

    override suspend fun setAlertClosures(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_CLOSURES] = enabled }
    }

    override suspend fun setAlertTrafficJams(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_TRAFFIC_JAMS] = enabled }
    }

    override suspend fun setDeFlockEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.DEFLOCK_ENABLED] = enabled }
    }

    override suspend fun setAlertVoiceEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.ALERT_VOICE_ENABLED] = enabled }
    }

    override suspend fun setAlertDistance(distance: AlertDistance) {
        dataStore.edit { it[Keys.ALERT_DISTANCE] = distance.name }
    }

    override suspend fun setSpeedLimitWarning(enabled: Boolean) {
        dataStore.edit { it[Keys.SPEED_LIMIT_WARNING] = enabled }
    }

    override suspend fun dismissAlert(alertId: String) {
        val id = alertId.trim()
        if (id.isEmpty()) return
        dataStore.edit { preferences ->
            val current = preferences[Keys.DISMISSED_ALERT_IDS] ?: emptySet()
            preferences[Keys.DISMISSED_ALERT_IDS] = current + id
        }
    }

    private object Keys {
        val MAP_STYLE = stringPreferencesKey("map_style")
        val MAP_VIEW_MODE = stringPreferencesKey("map_view_mode")
        val AUTO_ZOOM = booleanPreferencesKey("auto_zoom")
        val BUILDINGS_3D = booleanPreferencesKey("buildings_3d")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val SEARCH_FALLBACK = booleanPreferencesKey("search_fallback")
        val USE_WITHOUT_GOOGLE = booleanPreferencesKey("use_without_google")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ALERTS_ENABLED = booleanPreferencesKey("alerts_enabled")
        val ALERT_POLICE = booleanPreferencesKey("alert_police")
        val ALERT_CRASHES = booleanPreferencesKey("alert_crashes")
        val ALERT_HAZARDS = booleanPreferencesKey("alert_hazards")
        val ALERT_STOPPED_CARS = booleanPreferencesKey("alert_stopped_cars")
        val ALERT_ROADWORKS = booleanPreferencesKey("alert_roadworks")
        val ALERT_CLOSURES = booleanPreferencesKey("alert_closures")
        val ALERT_TRAFFIC_JAMS = booleanPreferencesKey("alert_traffic_jams")
        val DEFLOCK_ENABLED = booleanPreferencesKey("deflock_enabled")

        // Keys keep their earlier "camera" names, so stored choices survive the wider alert voice scope.
        val ALERT_VOICE_ENABLED = booleanPreferencesKey("camera_voice_enabled")
        val ALERT_DISTANCE = stringPreferencesKey("camera_alert_distance")
        val SPEED_LIMIT_WARNING = booleanPreferencesKey("speed_limit_warning")
        val DISMISSED_ALERT_IDS = stringSetPreferencesKey("dismissed_alert_ids")
    }
}
