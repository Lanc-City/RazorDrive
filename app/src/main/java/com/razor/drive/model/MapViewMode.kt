package com.razor.drive.model

import androidx.annotation.StringRes
import com.razor.drive.R

/** Map camera view choice from the Map settings selector. */
enum class MapViewMode(@param:StringRes val labelRes: Int) {
    /** Tilted 3D perspective while following the driver, even when stopped. */
    THREE_D(R.string.map_view_3d),

    /** Tilted 3D perspective while driving or navigating, flat when stopped, browsing, or zoomed out. */
    AUTO(R.string.map_view_auto),

    /** Flat overhead map with zero pitch in free driving and active guidance. */
    TWO_D(R.string.map_view_2d),
}
