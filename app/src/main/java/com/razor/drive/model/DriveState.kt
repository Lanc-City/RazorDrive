package com.razor.drive.model

/**
 * A snapshot of driving inputs that affect the camera.
 *
 * @property fix Current location, or null when no location fix is available yet.
 * @property speedMph Current speed in miles per hour.
 * @property headingDegrees Direction of travel as a compass heading in degrees (0 = north).
 * @property isNavigating True while a route is active.
 */
data class DriveState(
    val fix: GeoPoint? = null,
    val speedMph: Float = 0f,
    val headingDegrees: Float = 0f,
    val isNavigating: Boolean = false,
)
