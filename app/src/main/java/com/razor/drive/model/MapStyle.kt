package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/**
 * Map styles bundled in the APK under `assets/styles`.
 *
 * @property assetPath Path inside the APK assets folder.
 * @property labelRes Short style name shown in Settings.
 * @property descriptionRes One-line description shown in Settings.
 * @property isDark True for styles that use a dark background.
 */
enum class MapStyle(
    val assetPath: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descriptionRes: Int,
    val isDark: Boolean,
) {
    DAY(
        assetPath = "styles/razornav_day.json",
        labelRes = R.string.map_style_day,
        descriptionRes = R.string.map_style_day_description,
        isDark = false,
    ),
    DUSK(
        assetPath = "styles/razornav_dusk.json",
        labelRes = R.string.map_style_dusk,
        descriptionRes = R.string.map_style_dusk_description,
        isDark = true,
    ),
    GOOGLE(
        assetPath = "styles/razornav_google.json",
        labelRes = R.string.map_style_google,
        descriptionRes = R.string.map_style_google_description,
        isDark = true,
    ),
    NIGHT(
        assetPath = "styles/razornav_night.json",
        labelRes = R.string.map_style_night,
        descriptionRes = R.string.map_style_night_description,
        isDark = true,
    ),
}
