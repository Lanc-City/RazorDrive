package com.razor.drive.ui.map

import androidx.compose.runtime.Immutable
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
 */
@Immutable
data class RouteOverlayState(
    val preview: RoutePreview,
    val palette: RouteOverlayPalette,
    val showOrigin: Boolean = true,
    val showBadges: Boolean = true,
)
