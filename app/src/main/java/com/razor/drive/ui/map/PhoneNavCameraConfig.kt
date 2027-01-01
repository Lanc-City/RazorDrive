package com.razor.drive.ui.map

/**
 * Active-navigation camera, puck sizing, and framing constants for the phone map. Keeping them
 * together makes the navigation view easy to tune without touching the camera controller or the
 * puck renderer.
 */
object PhoneNavCameraConfig {
    // Active-navigation camera zoom: slightly closer than free driving.
    const val NAVIGATION_ZOOM_BOOST = 0.7
    const val DRIVING_ZOOM_SLOW = 18.2
    const val DRIVING_ZOOM_FAST = 17.0
    const val DRIVING_ZOOM_SPEED_MPH = 65f
    const val MIN_DRIVING_ZOOM = 16.5

    // Camera tilt/pitch and puck framing.
    const val DRIVING_TILT_DEGREES = 55.0
    const val DRIVING_ANCHOR_FRACTION = 0.72
    const val DRIVING_LATERAL_ANCHOR_FRACTION = 0.46
    const val AUTO_TILT_MIN_ZOOM = 16.5

    // Active-route puck sizing and proportions.
    const val PUCK_ICON_SIZE_DP = 46f
    const val PUCK_OUTER_RADIUS_DP = 18.2f
    const val PUCK_RING_RADIUS_DP = 16.4f
    const val PUCK_DISC_RADIUS_DP = 13.2f
    const val PUCK_ARROW_TIP_DP = 10.2f
    const val PUCK_ARROW_SIDE_DP = 7.4f
    const val PUCK_ARROW_BASE_DP = 7.8f
    const val PUCK_ARROW_NOTCH_DP = 3.8f
    const val PUCK_SHADOW_OFFSET_DP = 1.2f
    const val PUCK_SHADOW_BLUR_DP = 1.8f

    // Active-route puck colors, matching the saturated route line.
    const val PUCK_DISC_COLOR = 0xFF0E1720.toInt()
    const val PUCK_RIM_COLOR = 0xFF0A141C.toInt()
    const val PUCK_RING_COLOR = 0xFF2FA8E8.toInt()
    const val PUCK_ARROW_COLOR = 0xFFFFFFFF.toInt()
}
