package com.razor.drive.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.razor.drive.data.SettingsRepository
import com.razor.drive.model.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Saves the Welcome screen choices: the onboarding-completed flag and the privacy switches
 * ("Use without Google" and "Live Waze reports").
 */
class WelcomeViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    /** Stored settings, or null until DataStore has loaded them for the first time. */
    val settings: StateFlow<AppSettings?> = settingsRepository.settings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null,
        )

    /** Saves "Use without Google". */
    fun setUseWithoutGoogle(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseWithoutGoogle(enabled) }
    }

    /** Saves "Live Waze reports", the same flag as the alert master switch in Settings. */
    fun setAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAlertsEnabled(enabled) }
    }

    /**
     * Persists the onboarding-completed flag, then calls [onComplete] so the user always reaches
     * the map. If saving fails, onboarding shows again on the next launch.
     */
    fun completeOnboarding(onComplete: () -> Unit) {
        viewModelScope.launch {
            try {
                settingsRepository.setOnboardingCompleted(true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Let the user continue to the map even when the write fails.
            }
            onComplete()
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
