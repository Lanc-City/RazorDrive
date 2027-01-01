package com.razor.drive.ui.onboarding

import com.razor.drive.FakeSettingsRepository
import com.razor.drive.data.SettingsRepository
import com.razor.drive.model.AppSettings
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.MapStyle
import com.razor.drive.model.ThemeMode
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WelcomeViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun completeOnboarding_savesFlagAndContinuesToMap() = runTest(dispatcher) {
        val repository = FakeSettingsRepository()
        val viewModel = WelcomeViewModel(repository)
        var finished = false

        viewModel.completeOnboarding { finished = true }
        runCurrent()

        assertTrue(finished)
        assertTrue(repository.settings.value.onboardingCompleted)
    }

    @Test
    fun privacySwitches_saveToTheSharedSettings() = runTest(dispatcher) {
        val repository = FakeSettingsRepository()
        val viewModel = WelcomeViewModel(repository)

        viewModel.setUseWithoutGoogle(true)
        viewModel.setAlertsEnabled(false)
        runCurrent()

        val saved = repository.settings.value
        assertTrue(saved.useWithoutGoogle)
        assertFalse("Live Waze reports share the alert master flag in Settings", saved.alertsEnabled)
        assertFalse(saved.liveWazeReportsActive)

        viewModel.setUseWithoutGoogle(false)
        viewModel.setAlertsEnabled(true)
        runCurrent()

        val restored = repository.settings.value
        assertFalse(restored.useWithoutGoogle)
        assertTrue(restored.liveWazeReportsActive)
    }

    @Test
    fun completeOnboarding_stillContinuesWhenSavingFails() = runTest(dispatcher) {
        val viewModel = WelcomeViewModel(FailingSettingsRepository())
        var finished = false

        viewModel.completeOnboarding { finished = true }
        runCurrent()

        assertTrue(finished)
    }

    /** Fails every write, to check that onboarding never traps the user. */
    private class FailingSettingsRepository : SettingsRepository {
        override val settings: Flow<AppSettings> = flowOf(AppSettings())

        override val dismissedAlertIds: Flow<Set<String>> = flowOf(emptySet())

        override suspend fun setMapStyle(style: MapStyle) = throw IOException("disk full")

        override suspend fun setMapViewMode(mode: com.razor.drive.model.MapViewMode) = throw IOException("disk full")

        override suspend fun setAutoZoom(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setBuildings3D(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setThemeMode(mode: ThemeMode) = throw IOException("disk full")

        override suspend fun setDynamicColor(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setSearchFallback(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setUseWithoutGoogle(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setOnboardingCompleted(completed: Boolean) = throw IOException("disk full")

        override suspend fun setAlertsEnabled(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertPolice(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertCrashes(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertHazards(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertStoppedCars(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertRoadworks(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertClosures(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertTrafficJams(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setDeFlockEnabled(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertVoiceEnabled(enabled: Boolean) = throw IOException("disk full")

        override suspend fun setAlertDistance(distance: AlertDistance) = throw IOException("disk full")

        override suspend fun setSpeedLimitWarning(enabled: Boolean) = throw IOException("disk full")

        override suspend fun dismissAlert(alertId: String) = throw IOException("disk full")
    }
}
