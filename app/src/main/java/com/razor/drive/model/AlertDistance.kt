package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/** Proximity distance at which an approaching Waze alert or DeFlock camera is announced. */
enum class AlertDistance(val meters: Int, @param:StringRes val labelRes: Int) {
    NEAR(400, R.string.camera_distance_near),
    NORMAL(650, R.string.camera_distance_normal),
    EARLY(800, R.string.camera_distance_early),
}
