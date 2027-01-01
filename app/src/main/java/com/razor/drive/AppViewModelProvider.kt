package com.razor.drive

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.razor.drive.ui.map.MapViewModel
import com.razor.drive.ui.map.SavedPlacesViewModel
import com.razor.drive.ui.onboarding.WelcomeViewModel
import com.razor.drive.ui.search.SearchViewModel
import com.razor.drive.ui.settings.SettingsViewModel

/** Builds ViewModels and injects dependencies from [AppContainer]. */
object AppViewModelProvider {

    val Factory: ViewModelProvider.Factory = viewModelFactory {
        initializer {
            SettingsViewModel(razorDriveApplication().container.settingsRepository)
        }
        initializer {
            WelcomeViewModel(razorDriveApplication().container.settingsRepository)
        }
        initializer {
            val container = razorDriveApplication().container
            MapViewModel(
                settingsRepository = container.settingsRepository,
                styleAssetSource = container.mapStyleAssetSource,
                locationSource = container.locationSource,
                locationSeedStore = container.locationSeedStore,
                alertRepository = container.roadAlertRepository,
                deFlockRepository = container.deFlockCameraRepository,
                speedLimitRepository = container.speedLimitRepository,
                alertVoice = container.alertVoice,
                roadNameRepository = container.roadNameRepository,
            )
        }
        initializer {
            SavedPlacesViewModel(razorDriveApplication().container.savedPlacesRepository)
        }
        initializer {
            val container = razorDriveApplication().container
            SearchViewModel(
                placeSearchRepository = container.placeSearchRepository,
                routingService = container.routingService,
                settingsRepository = container.settingsRepository,
                placeDetailsRepository = container.placeDetailsRepository,
                navigationVoice = container.navigationVoice,
            )
        }
    }
}

private fun CreationExtras.razorDriveApplication(): RazorDriveApplication =
    this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as RazorDriveApplication
