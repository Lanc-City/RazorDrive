package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/**
 * How far ahead of the current speed an approaching Waze alert or DeFlock camera starts to warn.
 *
 * [leadSeconds] is multiplied by the current speed and clamped to the shared tight lead bounds in
 * [com.razor.drive.ui.map.AlertApproachPolicy], so alerts never fire blocks away.
 */
enum class AlertDistance(val leadSeconds: Double, @param:StringRes val labelRes: Int) {
    NEAR(6.0, R.string.camera_distance_near),
    NORMAL(8.0, R.string.camera_distance_normal),
    EARLY(10.0, R.string.camera_distance_early),
}
