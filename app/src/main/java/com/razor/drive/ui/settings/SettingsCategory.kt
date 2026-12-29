package com.razor.drive.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.razor.drive.R
import com.razor.drive.ui.navigation.RazorDriveRoutes

/** Categories on the main Settings screen. Each card opens its own sub-screen. */
enum class SettingsCategory(
    @param:StringRes val titleRes: Int,
    @param:DrawableRes val iconRes: Int,
    val route: String,
) {
    APPEARANCE(R.string.section_appearance, R.drawable.ic_settings_appearance, RazorDriveRoutes.SETTINGS_APPEARANCE),
    MAP(R.string.section_map, R.drawable.ic_category_place, RazorDriveRoutes.SETTINGS_MAP),
    WAZE_ALERTS(R.string.section_alerts, R.drawable.ic_hazard, RazorDriveRoutes.SETTINGS_ALERTS),
    DEFLOCK_CAMERAS(R.string.section_cameras, R.drawable.ic_deflock_camera, RazorDriveRoutes.SETTINGS_CAMERAS),
    SEARCH_PRIVACY(R.string.section_search, R.drawable.ic_settings_search, RazorDriveRoutes.SETTINGS_SEARCH),
}
