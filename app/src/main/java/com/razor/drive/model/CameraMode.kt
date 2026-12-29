package com.razor.drive.model

/** How the map camera presents the map. */
enum class CameraMode {
    /** Flat, north-up 2D view before the first location fix and for route overviews. */
    BROWSING,

    /** Tilted, heading-up 3D close-up view for free driving and navigation whenever a fix is known. */
    DRIVING,
}
