package com.razor.drive.ui.map

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.trimmedRouteGeometry
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

/**
 * Styling, casing, width, geometry, and layer ordering for the selected active-route polyline.
 * Alternatives and preview layers use the same insertion rule so the route always stays above
 * base roads and below 3D buildings, street labels, alert pins, and the puck.
 */
object PhoneRouteLineLayer {
    const val SOURCE_SELECTED = "razor-route-selected"
    const val SOURCE_SELECTED_TRAFFIC = "razor-route-selected-traffic"
    const val LAYER_SELECTED_CASING = "razor-route-selected-casing"
    const val LAYER_SELECTED_LINE = "razor-route-selected-line"
    const val LAYER_SELECTED_TRAFFIC = "razor-route-selected-traffic-line"

    const val PREVIEW_LINE_WIDTH_DP = 5f
    const val PREVIEW_CASING_WIDTH_DP = 7.5f

    // Active navigation gets a wide, saturated blue line with a crisp dark casing.
    const val ACTIVE_LINE_WIDTH_DP = 10f
    const val ACTIVE_CASING_WIDTH_DP = 14f
    const val ACTIVE_LINE_COLOR = 0xFF20A4EE.toInt()
    const val ACTIVE_CASING_COLOR = 0xFF0B1A26.toInt()

    // Base-map layers the route line must stay below, and overlay layers it is not anchored to.
    private const val LAYER_BUILDINGS_3D = "building-3d"
    private const val LAYER_BUILDINGS_2D = "building-2d"

    /** Line color for the selected route in preview or active navigation. */
    fun lineColor(isNavigating: Boolean, palette: RouteOverlayPalette): Int =
        if (isNavigating) ACTIVE_LINE_COLOR else palette.selectedRouteColor

    /** Casing color for the selected route in preview or active navigation. */
    fun casingColor(isNavigating: Boolean, palette: RouteOverlayPalette): Int =
        if (isNavigating) ACTIVE_CASING_COLOR else palette.casingColor

    /** Inner route line width in dp for preview or active navigation. */
    fun lineWidthDp(isNavigating: Boolean): Float =
        if (isNavigating) ACTIVE_LINE_WIDTH_DP else PREVIEW_LINE_WIDTH_DP

    /** Casing width in dp for preview or active navigation. */
    fun casingWidthDp(isNavigating: Boolean): Float =
        if (isNavigating) ACTIVE_CASING_WIDTH_DP else PREVIEW_CASING_WIDTH_DP

    /**
     * Full unclipped route coordinates for the active route. Every shape point ahead stays in
     * the line, so corners and curved roads are never simplified into straight chords that cut
     * across blocks or yards. When [trimFromMeters] is null the whole route geometry is used.
     */
    fun activeGeometry(route: DrivingRoute, trimFromMeters: Double?): List<GeoPoint> {
        val geometry = route.geometry
        if (geometry.size < 2) return emptyList()
        if (trimFromMeters == null) return geometry
        return trimmedRouteGeometry(route, trimFromMeters)
    }

    /** Adds the selected route casing and line layers in the proper bottom-to-top order. */
    fun addSelectedLayers(
        style: Style,
        color: Int,
        casingColor: Int,
        lineWidthDp: Float,
        casingWidthDp: Float,
        overlayLayerIds: Set<String>,
    ) {
        addLineLayer(
            style = style,
            layerId = LAYER_SELECTED_CASING,
            sourceId = SOURCE_SELECTED,
            color = casingColor,
            widthDp = casingWidthDp,
            opacity = 0.95f,
            overlayLayerIds = overlayLayerIds,
            insertBelowBuildings = true,
        )
        addLineLayer(
            style = style,
            layerId = LAYER_SELECTED_LINE,
            sourceId = SOURCE_SELECTED,
            color = color,
            widthDp = lineWidthDp,
            opacity = 1f,
            overlayLayerIds = overlayLayerIds,
            insertBelowBuildings = false,
        )
    }

    /** Adds a round-capped line layer, optionally placed below the base map's 3D buildings. */
    fun addLineLayer(
        style: Style,
        layerId: String,
        sourceId: String,
        color: Int,
        widthDp: Float,
        opacity: Float,
        overlayLayerIds: Set<String>,
        insertBelowBuildings: Boolean = true,
    ) {
        val layer = LineLayer(layerId, sourceId)
        layer.setProperties(
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(widthDp),
            PropertyFactory.lineOpacity(opacity),
        )
        if (insertBelowBuildings) {
            insertRouteLayer(style, layer, overlayLayerIds)
        } else {
            style.addLayer(layer)
        }
    }

    /** Adds the slow-traffic line layer with the flow color stored on each feature. */
    fun addTrafficLayer(
        style: Style,
        layerId: String,
        sourceId: String,
        widthDp: Float,
        opacity: Float,
        overlayLayerIds: Set<String>,
        trafficColorProperty: String = "trafficColor",
    ) {
        val layer = LineLayer(layerId, sourceId)
        layer.setProperties(
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(Expression.toColor(Expression.get(trafficColorProperty))),
            PropertyFactory.lineWidth(widthDp),
            PropertyFactory.lineOpacity(opacity),
        )
        insertRouteLayer(style, layer, overlayLayerIds)
    }

    /**
     * Inserts a route line above the base map's roads but below its buildings and street labels,
     * so it stays on the ground and a building in front hides the line instead of the line
     * painting over the building. Overlay layers such as the puck and alert pins are excluded
     * from the anchor search.
     */
    fun insertRouteLayer(style: Style, layer: Layer, overlayLayerIds: Set<String>) {
        val anchor = style.layers.firstOrNull { existing ->
            existing.id !in overlayLayerIds && (
                existing.id == LAYER_BUILDINGS_2D ||
                    existing.id == LAYER_BUILDINGS_3D ||
                    existing is SymbolLayer
                )
        }?.id
        if (anchor != null) {
            style.addLayerBelow(layer, anchor)
        } else {
            style.addLayer(layer)
        }
    }
}
