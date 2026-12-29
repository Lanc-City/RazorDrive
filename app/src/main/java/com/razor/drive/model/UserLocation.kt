package com.razor.drive.model

/**
 * A real device location fix. It drives the map puck, the camera, the search bias, and the route origin.
 *
 * @property coordinate Real device coordinates.
 * @property accuracyMeters Horizontal accuracy radius in meters. 0 when unknown.
 * @property speedMph Speed over ground in miles per hour. 0 when the device has no speed.
 * @property headingDegrees Travel direction in degrees clockwise from north, or null when the device has no bearing.
 */
data class UserLocation(
    val coordinate: GeoPoint,
    val accuracyMeters: Float = 0f,
    val speedMph: Float = 0f,
    val headingDegrees: Float? = null,
) {
    /** True when the puck should show a heading arrow: the device has a bearing and the user is moving. */
    val showsHeading: Boolean
        get() = headingDegrees != null && speedMph >= HEADING_MIN_SPEED_MPH

    companion object {
        /** Speed above which the device bearing is trusted for the puck heading arrow. */
        const val HEADING_MIN_SPEED_MPH = 3f
    }
}
