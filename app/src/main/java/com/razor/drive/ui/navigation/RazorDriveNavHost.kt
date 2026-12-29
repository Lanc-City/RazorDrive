package com.razor.drive.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.razor.drive.ui.map.MapScreen
import com.razor.drive.ui.onboarding.WelcomeScreen
import com.razor.drive.ui.settings.AppearanceSettingsScreen
import com.razor.drive.ui.settings.DeFlockCamerasSettingsScreen
import com.razor.drive.ui.settings.MapSettingsScreen
import com.razor.drive.ui.settings.SearchPrivacySettingsScreen
import com.razor.drive.ui.settings.SettingsScreen
import com.razor.drive.ui.settings.WazeAlertsSettingsScreen

/** Routes of the phone UI. */
object RazorDriveRoutes {
    const val WELCOME = "welcome"
    const val MAP = "map"
    const val SETTINGS = "settings"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_MAP = "settings/map"
    const val SETTINGS_ALERTS = "settings/alerts"
    const val SETTINGS_CAMERAS = "settings/cameras"
    const val SETTINGS_SEARCH = "settings/search"
}

/**
 * Top-level navigation between the Welcome screen, the map and Settings.
 *
 * @param startDestination [RazorDriveRoutes.WELCOME] on first launch, [RazorDriveRoutes.MAP] after that.
 */
@Composable
fun RazorDriveNavHost(
    startDestination: String,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
    ) {
        composable(RazorDriveRoutes.WELCOME) {
            WelcomeScreen(
                onFinished = {
                    navController.navigate(RazorDriveRoutes.MAP) {
                        popUpTo(RazorDriveRoutes.WELCOME) { inclusive = true }
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(RazorDriveRoutes.MAP) {
            MapScreen(
                onOpenSettings = {
                    navController.navigate(RazorDriveRoutes.SETTINGS) { launchSingleTop = true }
                },
            )
        }
        composable(RazorDriveRoutes.SETTINGS) {
            SettingsScreen(
                onNavigateUp = { navController.popBackStack() },
                onOpenCategory = { category ->
                    navController.navigate(category.route) { launchSingleTop = true }
                },
            )
        }
        composable(RazorDriveRoutes.SETTINGS_APPEARANCE) {
            AppearanceSettingsScreen(onNavigateUp = { navController.popBackStack() })
        }
        composable(RazorDriveRoutes.SETTINGS_MAP) {
            MapSettingsScreen(onNavigateUp = { navController.popBackStack() })
        }
        composable(RazorDriveRoutes.SETTINGS_ALERTS) {
            WazeAlertsSettingsScreen(onNavigateUp = { navController.popBackStack() })
        }
        composable(RazorDriveRoutes.SETTINGS_CAMERAS) {
            DeFlockCamerasSettingsScreen(onNavigateUp = { navController.popBackStack() })
        }
        composable(RazorDriveRoutes.SETTINGS_SEARCH) {
            SearchPrivacySettingsScreen(onNavigateUp = { navController.popBackStack() })
        }
    }
}
