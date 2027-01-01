package com.razor.drive.ui.map

import androidx.compose.runtime.Immutable
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.RoutePreview

/** Colors for route lines, endpoint markers, and route bubbles, taken from the active theme. */
@Immutable
data class RouteOverlayPalette(
    val selectedRouteColor: Int,
    val alternativeRouteColor: Int,
    val casingColor: Int,
    val originColor: Int,
    val destinationColor: Int,
    val markerStrokeColor: Int,
    val badgeTextColor: Int,
    val alternativeBadgeColor: Int,
    val alternativeBadgeTextColor: Int,
    val moderateTrafficColor: Int,
    val slowTrafficColor: Int,
    val heavyTrafficColor: Int,
    val stoppedTrafficColor: Int,
)

/**
 * Everything the map needs to draw a route preview or the active route.
 *
 * @property preview Routes, endpoints, and the selected route.
 * @property palette Colors that follow the active theme.
 * @property showOrigin False during navigation: the live location puck already marks the current
 *   position, so the start dot where the route was built is not drawn next to it.
 * @property showBadges True in the route preview to draw a duration and distance bubble on each
 *   route. False during navigation, where only the active route line is drawn.
 * @property isNavigating True during active turn-by-turn navigation. The selected route line then
 *   uses the wider, brighter navigation style; the route preview keeps a smaller selected line.
 * @property trimFromMeters During navigation, the distance along the selected route line that
 *   the driver has already covered, in meters, or null to draw the whole line. The map cuts the
 *   selected route line (and its traffic colors) at this distance. It comes from the same
 *   monotonic snapped progress that drives the puck and the turn banner, so passed road is not
 *   left highlighted.
 * @property showSelectedRoute False while the driver is off the route and a reroute is in
 *   progress: the old route line no longer leads where the driver is, so the map hides that line
 *   and its traffic colors until the new route arrives with its own trimmed line.
 * @property showDestinationMarker True to draw the destination marker. In preview it always shows;
 *   during active navigation the intentional open ring marker shows only on the final approach
 *   while still on the route, so no stray open circle appears earlier or while rerouting.
 */
@Immutable
data class RouteOverlayState(
    val preview: RoutePreview,
    val palette: RouteOverlayPalette,
    val showOrigin: Boolean = true,
    val showBadges: Boolean = true,
    val isNavigating: Boolean = false,
    val trimFromMeters: Double? = null,
    val showSelectedRoute: Boolean = true,
    val showDestinationMarker: Boolean = true,
)

/**
 * Destination pin shown on the map while the place details sheet is open, before routes are
 * requested.
 *
 * @property place Selected place; its coordinate is where the pin tip points.
 * @property palette Colors that follow the active theme.
 */
@Immutable
data class PlacePinState(
    val place: PlaceResult,
    val palette: RouteOverlayPalette,
)
