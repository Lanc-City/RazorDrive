package com.razor.drive.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.razor.drive.model.AppSettings
import com.razor.drive.ui.navigation.RazorDriveNavHost
import com.razor.drive.ui.navigation.RazorDriveRoutes

/**
 * Root of the Compose UI.
 *
 * Waits for the stored settings, then opens the map directly for returning users or the Welcome
 * screen on first launch. The start destination is fixed once per app start, so saving the
 * onboarding flag does not rebuild the back stack.
 *
 * @param settings Stored settings, or null while DataStore is still loading.
 */
@Composable
fun RazorDriveApp(settings: AppSettings?) {
    if (settings == null) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
        return
    }
    val startDestination = remember {
        if (settings.onboardingCompleted) RazorDriveRoutes.MAP else RazorDriveRoutes.WELCOME
    }
    RazorDriveNavHost(startDestination = startDestination)
}
