package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/** App color theme choice. */
enum class ThemeMode(@param:StringRes val labelRes: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
}

/** User preferences that persist across launches. */
data class AppSettings(
    val mapStyle: MapStyle = MapStyle.DAY,
    /** Chosen map view: tilted 3D, automatic tilt, or flat 2D. */
    val mapViewMode: MapViewMode = MapViewMode.THREE_D,
    /** True to change the driving zoom with speed. Independent of [mapViewMode]. */
    val autoZoom: Boolean = true,
    val buildings3D: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val searchFallback: Boolean = true,
    /** True to skip Google-background services: open-data search and routing only, and no Waze requests. */
    val useWithoutGoogle: Boolean = false,
    val onboardingCompleted: Boolean = false,
    /** Master switch for live road reports on the map. Off stops all alert requests. */
    val alertsEnabled: Boolean = true,
    /** Police cars and speed traps. Also covers speed cameras and red-light cameras. */
    val alertPolice: Boolean = true,
    val alertCrashes: Boolean = true,
    val alertHazards: Boolean = true,
    /** Stopped cars and cars on the shoulder. Also needs [alertHazards] on. */
    val alertStoppedCars: Boolean = true,
    val alertRoadworks: Boolean = true,
    val alertClosures: Boolean = true,
    /** Slow and stopped traffic, drawn as jam lines. */
    val alertTrafficJams: Boolean = true,
    /** DeFlock license plate readers from OpenStreetMap. Off hides them and stops camera requests. */
    val deFlockEnabled: Boolean = true,
    /** True to speak a short warning or play a chime near a Waze alert or a DeFlock camera. */
    val alertVoiceEnabled: Boolean = true,
    /** Distance at which an approaching Waze alert or DeFlock camera is announced. */
    val alertDistance: AlertDistance = AlertDistance.NORMAL,
    /** True to turn the MPH readout red while driving above the posted limit. The limit sign stays static. */
    val speedLimitWarning: Boolean = true,
) {
    /** True when live Waze reports may run. Off while [useWithoutGoogle] is on or [alertsEnabled] is off. */
    val liveWazeReportsActive: Boolean
        get() = alertsEnabled && !useWithoutGoogle

    /** True when reports of [category] may be drawn on the map with the current switches. */
    fun isAlertCategoryVisible(category: RoadAlertCategory): Boolean =
        liveWazeReportsActive && when (category) {
            RoadAlertCategory.POLICE, RoadAlertCategory.SPEED_CAMERA -> alertPolice
            RoadAlertCategory.CRASH -> alertCrashes
            RoadAlertCategory.HAZARD -> alertHazards
            RoadAlertCategory.ROADWORKS -> alertRoadworks
            RoadAlertCategory.CLOSURE -> alertClosures
            RoadAlertCategory.TRAFFIC_JAM -> alertTrafficJams
        }

    /** True when [alert] may be drawn with the current switches. Stopped cars also need [alertStoppedCars]. */
    fun isAlertVisible(alert: RoadAlert): Boolean =
        isAlertCategoryVisible(alert.category) &&
            (alert.subtype != RoadAlertSubtype.CAR_STOPPED || alertStoppedCars)

    /** Report categories that may be drawn now. Empty when the master switch is off. */
    val visibleAlertCategories: Set<RoadAlertCategory>
        get() = RoadAlertCategory.entries.filter(::isAlertCategoryVisible).toSet()
}
