package com.razor.drive.model

/**
 * A DeFlock license-plate-reader (ALPR) camera mapped in OpenStreetMap.
 *
 * @property id Stable id built from the OpenStreetMap node id.
 * @property location Camera coordinates.
 * @property operatorName Camera operator or maker when OpenStreetMap lists one.
 */
data class DeFlockCamera(
    val id: String,
    val location: GeoPoint,
    val operatorName: String? = null,
)
