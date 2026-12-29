package com.razor.drive.model

/** How the map camera presents the map. */
enum class CameraMode {
    /** Flat, north-up 2D view for browsing while stationary. */
    BROWSING,

    /** Tilted, heading-up 3D view for driving or navigating. */
    DRIVING,
}
