package com.razor.drive.ui.map

import androidx.compose.runtime.Immutable
import com.razor.drive.model.UserLocation

/** Colors for the user-location puck, taken from the active Appearance theme. */
@Immutable
data class LocationPuckPalette(
    val dotColor: Int,
    val strokeColor: Int,
    val headingColor: Int,
    val accuracyColor: Int,
)

/**
 * Everything the map needs to draw the user-location puck.
 *
 * @property location Latest real device location.
 * @property palette Colors that follow the active theme.
 * @property forceHeading True during active guidance: the heading arrow stays visible from the
 *   route direction even at low glide speed, so it does not blink off at stops or every fix.
 * @property isActiveRoute True during active-route navigation: draws the larger route puck with
 *   a crisp directional arrow and thin outer ring. Free driving and stationary free-drive markers
 *   keep the existing small dot and heading beam.
 */
@Immutable
data class LocationPuckState(
    val location: UserLocation,
    val palette: LocationPuckPalette,
    val forceHeading: Boolean = false,
    val isActiveRoute: Boolean = false,
)
