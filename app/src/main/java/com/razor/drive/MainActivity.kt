package com.razor.drive

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.razor.drive.model.AppSettings
import com.razor.drive.model.ThemeMode
import com.razor.drive.ui.RazorDriveApp
import com.razor.drive.ui.settings.SettingsViewModel
import com.razor.drive.ui.theme.RazorDriveTheme

class MainActivity : ComponentActivity() {

    private val settingsViewModel: SettingsViewModel by viewModels { AppViewModelProvider.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val storedSettings by settingsViewModel.settings.collectAsStateWithLifecycle()
            val settings = storedSettings ?: AppSettings()
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            RazorDriveTheme(darkTheme = darkTheme, dynamicColor = settings.dynamicColor) {
                val view = LocalView.current
                if (!view.isInEditMode) {
                    SideEffect {
                        val window = (view.context as Activity).window
                        WindowCompat.getInsetsController(window, view).apply {
                            isAppearanceLightStatusBars = !darkTheme
                            isAppearanceLightNavigationBars = !darkTheme
                        }
                    }
                }
                // Null until DataStore has loaded, so the first screen is chosen from stored values only.
                RazorDriveApp(settings = storedSettings)
            }
        }
    }
}
