package com.razor.drive.ui.map

import androidx.compose.runtime.Immutable
import com.razor.drive.model.RoutePreview

/** Colors for route lines and endpoint markers, taken from the active Appearance theme. */
@Immutable
data class RouteOverlayPalette(
    val selectedRouteColor: Int,
    val alternativeRouteColor: Int,
    val casingColor: Int,
    val originColor: Int,
    val destinationColor: Int,
    val markerStrokeColor: Int,
)

/**
 * Everything the map needs to draw a route preview.
 *
 * @property preview Routes, endpoints, and the selected route.
 * @property palette Colors that follow the active theme.
 */
@Immutable
data class RouteOverlayState(
    val preview: RoutePreview,
    val palette: RouteOverlayPalette,
)
