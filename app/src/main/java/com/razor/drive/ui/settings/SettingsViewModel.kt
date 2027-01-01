package com.razor.drive.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.SettingsRepository
import com.razor.drive.model.AppSettings
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.MapStyle
import com.razor.drive.model.MapViewMode
import com.razor.drive.model.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Exposes [AppSettings] to the Settings screen and to the app start-up check, and writes changes
 * back to [SettingsRepository].
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** Stored settings, or null until DataStore has loaded them for the first time. */
    val settings: StateFlow<AppSettings?> = settingsRepository.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColor(enabled) }
    }

    fun setMapStyle(style: MapStyle) {
        viewModelScope.launch { settingsRepository.setMapStyle(style) }
    }

    fun setMapViewMode(mode: MapViewMode) {
        viewModelScope.launch { settingsRepository.setMapViewMode(mode) }
    }

    fun setAutoZoom(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoZoom(enabled) }
    }

    fun setBuildings3D(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBuildings3D(enabled) }
    }

    fun setSearchFallback(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSearchFallback(enabled) }
    }

    fun setUseWithoutGoogle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseWithoutGoogle(enabled) }
    }

    fun setAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertsEnabled(enabled) }
    }

    fun setAlertPolice(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertPolice(enabled) }
    }

    fun setAlertCrashes(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertCrashes(enabled) }
    }

    fun setAlertHazards(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertHazards(enabled) }
    }

    fun setAlertStoppedCars(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertStoppedCars(enabled) }
    }

    fun setAlertRoadworks(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertRoadworks(enabled) }
    }

    fun setAlertClosures(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertClosures(enabled) }
    }

    fun setAlertTrafficJams(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertTrafficJams(enabled) }
    }

    fun setDeFlockEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDeFlockEnabled(enabled) }
    }

    fun setAlertVoiceEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertVoiceEnabled(enabled) }
    }

    fun setAlertDistance(distance: AlertDistance) {
        viewModelScope.launch { settingsRepository.setAlertDistance(distance) }
    }

    fun setSpeedLimitWarning(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSpeedLimitWarning(enabled) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
