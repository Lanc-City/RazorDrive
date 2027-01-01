package com.razor.drive.ui.map

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import com.razor.drive.R
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.TrafficFlow
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.destinationPoint
import com.razor.drive.model.normalizeBearing
import com.razor.drive.model.slowTrafficSegments
import java.util.Locale
import kotlin.math.roundToInt
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/**
 * Owns the MapLibre map configuration for the map screen: UI settings, local style JSON loading,
 * the 3D building layer toggle, the route preview overlay, the live road-report overlay, and the
 * user-location puck.
 *
 * Overlay layers are drawn on top of the loaded style and are added again after every style
 * change (day, dusk, google, night). Alert pins, jam lines, and DeFlock camera pins sit above the
 * route overlay (jam lines stay below the route lines), and the location puck stays above everything.
 *
 * In the route preview the selected route is drawn thick in the route color and the other routes
 * are drawn thin and quiet. Corridor traffic samples with slower-than-free flow are drawn on top
 * of the route line in amber, orange, red, or dark red, so slow stretches stand out from free
 * flow. Each route carries a duration callout, and a tap on an alternative route line or callout
 * reports that route through [onRouteTapped] so it can be selected.
 */
class MapController(private val map: MapLibreMap, private val context: Context) {

    private var loadedStyle: Style? = null
    private var requestedStyleJson: String? = null
    private var styleRequestId: Long = 0L
    private var buildings3D: Boolean = true
    private var routeOverlay: RouteOverlayState? = null
    private var placePin: PlacePinState? = null
    private var savedPins: List<SavedPlacePin> = emptyList()
    private var alertOverlay: AlertOverlayState? = null
    private var locationPuck: LocationPuckState? = null
    private var upcomingCallouts: List<UpcomingStreetCallout> = emptyList()

    private val mapClickListener = MapLibreMap.OnMapClickListener { latLng -> onMapClick(latLng) }

    /** Called on the main thread when the user taps an alert pin or a jam line. */
    var onAlertTapped: ((AlertTap) -> Unit)? = null

    /** Called on the main thread when the user taps the map away from any pin, line, or route. */
    var onMapTapped: (() -> Unit)? = null

    /** Called on the main thread with the camera id when the user taps a DeFlock camera pin. */
    var onCameraTapped: ((String) -> Unit)? = null

    /** Called on the main thread with the target and zoom when a cluster is tapped. */
    var onClusterTapped: ((GeoPoint, Double) -> Unit)? = null

    /** Called on the main thread with the route id when the user taps a route line or route bubble. */
    var onRouteTapped: ((String) -> Unit)? = null

    /** Badge images added to the current style by the route overlay. */
    private val badgeImageIds = HashSet<String>()

    /** Applies RazorDrive defaults to the MapLibre UI and zoom limits. Call once, right after map creation. */
    fun configureUi() {
        map.uiSettings.apply {
            setCompassEnabled(true)
            setCompassFadeFacingNorth(true)
            setAttributionEnabled(true)
            setLogoEnabled(true)
            setRotateGesturesEnabled(true)
            setTiltGesturesEnabled(true)
            setZoomGesturesEnabled(true)
            setScrollGesturesEnabled(true)
        }
        map.setMinZoomPreference(MIN_ZOOM)
        map.setMaxZoomPreference(MAX_ZOOM)
        map.addOnMapClickListener(mapClickListener)
    }

    /**
     * Loads [styleJson], a bundled MapLibre style asset, and applies the 3D building setting, the
     * route overlay, and the location puck once the style is ready. A newer call supersedes an older
     * one whose style has not loaded yet.
     */
    fun applyStyle(styleJson: String, showBuildings3D: Boolean) {
        this.buildings3D = showBuildings3D
        // Start-up can call this twice with the same asset: once as soon as the map is ready and
        // again when the style state reaches the map. Keep the style that is already loading.
        if (styleJson == requestedStyleJson) {
            loadedStyle?.let { applyBuildings3D(it, buildings3D) }
            return
        }
        requestedStyleJson = styleJson
        val requestId = ++styleRequestId
        loadedStyle = null
        map.setStyle(
            Style.Builder().fromJson(styleJson),
            Style.OnStyleLoaded { style ->
                if (requestId != styleRequestId) return@OnStyleLoaded
                loadedStyle = style
                applyBuildings3D(style, buildings3D)
                renderRouteOverlay(style, routeOverlay)
                renderAlertOverlay(style, alertOverlay)
                renderPlacePin(style, placePin)
                renderLocationPuck(style)
            },
        )
    }

    /**
     * Shows or hides the fill-extrusion building layer. When hidden, the flat 2D building outlines are
     * shown instead. Has no effect until the style has finished loading.
     */
    fun setBuildings3D(enabled: Boolean) {
        buildings3D = enabled
        val style = loadedStyle ?: return
        applyBuildings3D(style, enabled)
    }

    /**
     * Draws [overlay] above the base map layers, replacing the previous route overlay.
     * Pass null to clear it. The overlay is drawn again whenever the style reloads.
     *
     * While navigating, only [RouteOverlayState.trimFromMeters] moves as the driver progresses.
     * That update rewrites the selected route sources in place, without removing and re-adding
     * layers, so the route line never churns the overlay stack on each fix. Hiding the selected
     * route while off-route ([RouteOverlayState.showSelectedRoute]) is a rare change and takes the
     * normal full redraw.
     */
    fun setRouteOverlay(overlay: RouteOverlayState?) {
        val previous = routeOverlay
        routeOverlay = overlay
        val style = loadedStyle ?: return
        if (overlay != null && previous != null && stylesSameOverlay(previous, overlay) &&
            style.getLayer(LAYER_SELECTED_LINE) != null
        ) {
            updateSelectedRouteSources(style, overlay)
            return
        }
        renderRouteOverlay(style, overlay)
    }

    /** True when [next] draws the same overlay as [previous] apart from the trim distance. */
    private fun stylesSameOverlay(previous: RouteOverlayState, next: RouteOverlayState): Boolean =
        previous.copy(trimFromMeters = next.trimFromMeters) == next

    /**
     * Shows or updates the compact street callout bubbles for the upcoming cross-streets or
     * maneuvers. They use MapLibre GeoJSON sources and SymbolLayers and stay above the route line
     * and below alert pins, saved pins, and the puck.
     */
    fun setUpcomingStreetCallouts(callouts: List<UpcomingStreetCallout>) {
        if (callouts == upcomingCallouts) return
        upcomingCallouts = callouts
        val style = loadedStyle ?: return
        renderUpcomingCallouts(style)
    }

    private fun renderUpcomingCallouts(style: Style) {
        val layerAdded = UpcomingStreetCalloutLayer.render(style, context, upcomingCallouts)
        if (layerAdded) raisePuck(style)
    }

    /**
     * Draws the destination [pin] above the route overlay, or clears it when null. Shown while the
     * place details sheet is open; the pin is drawn again whenever the style reloads.
     */
    fun setPlacePin(pin: PlacePinState?) {
        placePin = pin
        val style = loadedStyle ?: return
        renderPlacePin(style, pin)
    }

    /**
     * Draws the saved Home and Work pins at their saved coordinates. Passing an empty list clears
     * them; moving a saved place only rewrites the pin source so the marker moves in place. The
     * pins sit above the route overlay and below alert pins, the destination pin, and the puck.
     * They are drawn again whenever the style reloads.
     */
    fun setSavedPins(pins: List<SavedPlacePin>) {
        savedPins = pins
        val style = loadedStyle ?: return
        val layerAdded = renderSavedPins(style, pins)
        if (layerAdded) {
            raiseAlertLayers(style)
            renderPlacePin(style, placePin)
            raisePuck(style)
        }
    }

    /**
     * Draws [overlay] live road reports: traffic jam lines, alert pins, and camera pins, with the
     * overlay switches applied at once. Jam lines stay below alert pins and route lines, and the
     * puck stays on top. The jam source and layer are reused across polls and switch changes; pass
     * null to clear everything. Pin images are registered again on every style load so markers keep
     * showing after a style switch.
     */
    fun setAlertOverlay(overlay: AlertOverlayState?) {
        alertOverlay = overlay
        val style = loadedStyle ?: return
        renderAlertOverlay(style, overlay)
    }

    /**
     * Shows or updates the user-location puck: accuracy circle, free-drive heading beam and dot,
     * or the larger active-route puck with its arrow and outer ring. Pass null to hide it. Puck
     * layers stay above the route overlay and are restored on style reload.
     */
    fun setLocationPuck(puck: LocationPuckState?) {
        val paletteChanged = locationPuck?.palette != puck?.palette
        locationPuck = puck
        val style = loadedStyle ?: return
        if (puck == null) {
            removeLocationPuck(style)
            return
        }
        if (style.getLayer(LAYER_PUCK_DOT) == null) {
            addLocationPuck(style, puck)
            return
        }
        if (paletteChanged) {
            removePuckLayers(style)
            addPuckLayers(style, puck.palette)
        }
        updatePuckSources(style, puck)
    }

    /**
     * Moves the puck between fixes without rebuilding the accuracy circle. The accuracy circle and
     * the palette are refreshed by [setLocationPuck] whenever a new fix or palette arrives.
     */
    fun setLocationPuckPosition(puck: LocationPuckState) {
        locationPuck = puck
        val style = loadedStyle ?: return
        if (style.getLayer(LAYER_PUCK_DOT) == null) {
            addLocationPuck(style, puck)
            return
        }
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_HEADING)?.setGeoJson(headingCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_DOT)?.setGeoJson(dotCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_ROUTE)?.setGeoJson(routePuckCollection(puck))
    }

    /**
     * Camera pose that fits all [routes] inside the part of the screen left free by [paddingPx]
     * (left, top, right, bottom in pixels). The pose is flat and north-up.
     * Returns null when the bounds cannot be computed.
     */
    fun overviewPose(routes: List<DrivingRoute>, paddingPx: IntArray): CameraPose? {
        val points = routes.flatMap { it.geometry }
        if (points.isEmpty()) return null
        return fitBoundsPose(
            points = points,
            widthPx = map.width.roundToInt(),
            heightPx = map.height.roundToInt(),
            paddingPx = paddingPx,
            density = context.resources.displayMetrics.density,
        )
    }

    /**
     * Screen position of [point] in pixels relative to the map view, or null when the style is not
     * ready or the projection is not usable yet. Used to center the alert spotlight.
     */
    fun projectToScreen(point: GeoPoint): PointF? {
        return try {
            map.projection.toScreenLocation(LatLng(point.latitude, point.longitude))
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun applyBuildings3D(style: Style, enabled: Boolean) {
        // Buildings are solid so the route line below them stays hidden behind a building instead
        // of showing through it and looking like it crosses the building. Street labels still
        // draw above the buildings.
        style.getLayer(LAYER_BUILDINGS_3D)?.setProperties(
            PropertyFactory.visibility(if (enabled) Property.VISIBLE else Property.NONE),
            PropertyFactory.fillExtrusionOpacity(1f),
        )
        style.getLayer(LAYER_BUILDINGS_2D)?.setProperties(
            PropertyFactory.visibility(if (enabled) Property.NONE else Property.VISIBLE),
            PropertyFactory.fillOpacity(1f),
        )
    }

    // --- Route overlay ---

    private fun renderRouteOverlay(style: Style, overlay: RouteOverlayState?) {
        removeRouteOverlay(style)
        badgeImageIds.clear()
        if (overlay != null) addRouteOverlay(style, overlay)
        renderSavedPins(style, savedPins)
        // Route layers were just added on top; bring saved pins, alerts, the place pin, and the puck back above.
        raiseAlertLayers(style)
        renderPlacePin(style, placePin)
        raisePuck(style)
        renderUpcomingCallouts(style)
    }

    /**
     * Creates or updates the saved Home and Work pin source and layer. The source is reused when
     * saved places change, so a moved shortcut moves its pin without rebuilding the layer. Returns
     * true when the layer was added to the style.
     */
    private fun renderSavedPins(style: Style, pins: List<SavedPlacePin>): Boolean {
        ensureSavedPinImages(style)
        val features = pins.map { pin ->
            Feature.fromGeometry(
                Point.fromLngLat(pin.place.coordinate.longitude, pin.place.coordinate.latitude),
            ).apply {
                addStringProperty(PROP_PIN_IMAGE, SavedPlacePinRenderer.imageId(pin.shortcut))
            }
        }
        val geoJson = if (features.isEmpty()) {
            EMPTY_COLLECTION
        } else {
            FeatureCollection.fromFeatures(features).toJson()
        }
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_SAVED_PINS)
        if (source == null) {
            style.addSource(GeoJsonSource(SOURCE_SAVED_PINS, geoJson))
        } else {
            source.setGeoJson(geoJson)
        }
        val visible = if (features.isEmpty()) Property.NONE else Property.VISIBLE
        val existing = style.getLayer(LAYER_SAVED_PINS)
        if (existing != null) {
            existing.setProperties(PropertyFactory.visibility(visible))
            return false
        }
        val symbols = SymbolLayer(LAYER_SAVED_PINS, SOURCE_SAVED_PINS).withProperties(
            PropertyFactory.iconImage(Expression.get(PROP_PIN_IMAGE)),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.visibility(visible),
        )
        style.addLayer(symbols)
        return true
    }

    /** Registers the house and briefcase pin bitmaps on [style] once per style load. */
    private fun ensureSavedPinImages(style: Style) {
        for (shortcut in PlaceShortcut.entries) {
            val imageId = SavedPlacePinRenderer.imageId(shortcut)
            if (style.getImage(imageId) == null) {
                style.addImage(imageId, SavedPlacePinRenderer.createPin(context, shortcut), false)
            }
        }
    }

    /** Removes and redraws the destination pin above the current route overlay. */
    private fun renderPlacePin(style: Style, pin: PlacePinState?) {
        if (style.getLayer(LAYER_PLACE_PIN) != null) style.removeLayer(LAYER_PLACE_PIN)
        if (style.getSource(SOURCE_PLACE_PIN) != null) style.removeSource(SOURCE_PLACE_PIN)
        if (pin == null) return
        val coordinate = pin.place.coordinate
        style.addSource(
            GeoJsonSource(SOURCE_PLACE_PIN, pointFeature(coordinate)),
        )
        val imageId = PlacePinRenderer.imageId(pin)
        if (style.getImage(imageId) == null) {
            style.addImage(imageId, PlacePinRenderer.createPin(context, pin), false)
        }
        style.addLayer(
            SymbolLayer(LAYER_PLACE_PIN, SOURCE_PLACE_PIN).withProperties(
                PropertyFactory.iconImage(imageId),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }

    private fun addRouteOverlay(style: Style, overlay: RouteOverlayState) {
        val preview = overlay.preview
        val palette = overlay.palette
        val selected = preview.selectedRoute
        val alternatives = preview.routes.filter { it.id != selected.id }
        val trim = overlay.trimFromMeters ?: 0.0
        val selectedGeometry = if (overlay.showSelectedRoute) {
            PhoneRouteLineLayer.activeGeometry(selected, overlay.trimFromMeters)
        } else {
            emptyList()
        }

        style.addSource(
            GeoJsonSource(SOURCE_SELECTED, lineFeatureCollection(selected.id, selectedGeometry)),
        )
        if (alternatives.isNotEmpty()) {
            style.addSource(GeoJsonSource(SOURCE_ALTERNATIVES, linesFeatureCollection(alternatives)))
        }
        val selectedTraffic = if (overlay.showSelectedRoute) {
            trafficFeatureCollection(listOf(selected), palette, trim)
        } else {
            null
        }
        if (selectedTraffic != null) {
            style.addSource(GeoJsonSource(SOURCE_SELECTED_TRAFFIC, selectedTraffic))
        }
        val alternativeTraffic = if (alternatives.isNotEmpty()) {
            trafficFeatureCollection(alternatives, palette)
        } else {
            null
        }
        if (alternativeTraffic != null) {
            style.addSource(GeoJsonSource(SOURCE_ALTERNATIVE_TRAFFIC, alternativeTraffic))
        }
        // The origin dot is left out while navigating, where the puck already marks the position.
        if (overlay.showOrigin) {
            style.addSource(GeoJsonSource(SOURCE_ORIGIN, pointFeature(preview.origin)))
        }
        if (overlay.showDestinationMarker) {
            style.addSource(GeoJsonSource(SOURCE_DESTINATION, pointFeature(preview.destination.coordinate)))
        }

        // Draw alternatives first, then the selected route on top, then the endpoint markers.
        // Slow traffic sits directly on its route line so free flow keeps the normal route color.
        val routeLineColor = PhoneRouteLineLayer.lineColor(overlay.isNavigating, palette)
        val routeCasingColor = PhoneRouteLineLayer.casingColor(overlay.isNavigating, palette)
        val routeLineWidth = PhoneRouteLineLayer.lineWidthDp(overlay.isNavigating)
        val routeCasingWidth = PhoneRouteLineLayer.casingWidthDp(overlay.isNavigating)
        if (alternatives.isNotEmpty()) {
            addLineLayer(style, LAYER_ALTERNATIVE_CASING, SOURCE_ALTERNATIVES, palette.casingColor, width = ALTERNATIVE_CASING_WIDTH_DP, opacity = 0.85f)
            addLineLayer(style, LAYER_ALTERNATIVE_LINE, SOURCE_ALTERNATIVES, palette.alternativeRouteColor, width = ALTERNATIVE_LINE_WIDTH_DP, opacity = 0.85f)
        }
        if (alternativeTraffic != null) {
            addTrafficLayer(style, LAYER_ALTERNATIVE_TRAFFIC, SOURCE_ALTERNATIVE_TRAFFIC, width = ALTERNATIVE_TRAFFIC_WIDTH_DP, opacity = 0.9f)
        }
        PhoneRouteLineLayer.addSelectedLayers(
            style = style,
            color = routeLineColor,
            casingColor = routeCasingColor,
            lineWidthDp = routeLineWidth,
            casingWidthDp = routeCasingWidth,
            overlayLayerIds = ROUTE_LINE_OVERLAY_LAYERS,
        )
        if (selectedTraffic != null) {
            addTrafficLayer(style, LAYER_SELECTED_TRAFFIC, SOURCE_SELECTED_TRAFFIC, width = routeLineWidth, opacity = 1f)
        }

        // Destination marker: a filled dot in preview, and an intentional open ring during active
        // navigation. MapScreen enables the marker only on the final approach while on route, so
        // the open ring never appears elsewhere by accident.
        if (overlay.showDestinationMarker) {
            style.addLayer(
                CircleLayer(LAYER_DESTINATION, SOURCE_DESTINATION).apply {
                    setProperties(
                        PropertyFactory.circleRadius(if (overlay.isNavigating) 9.5f else 8.5f),
                        PropertyFactory.circleColor(if (overlay.isNavigating) 0x00000000 else palette.destinationColor),
                        PropertyFactory.circleStrokeColor(
                            if (overlay.isNavigating) palette.destinationColor else palette.markerStrokeColor,
                        ),
                        PropertyFactory.circleStrokeWidth(if (overlay.isNavigating) 3.5f else 3f),
                    )
                },
            )
        }
        if (overlay.showOrigin) {
            style.addLayer(
                CircleLayer(LAYER_ORIGIN, SOURCE_ORIGIN).apply {
                    setProperties(
                        PropertyFactory.circleRadius(6.5f),
                        PropertyFactory.circleColor(palette.originColor),
                        PropertyFactory.circleStrokeColor(palette.markerStrokeColor),
                        PropertyFactory.circleStrokeWidth(2.5f),
                    )
                },
            )
        }
        if (overlay.showBadges) addRouteBadges(style, overlay)
    }

    /** Draws one duration and distance bubble on every route of the preview. */
    private fun addRouteBadges(style: Style, overlay: RouteOverlayState) {
        val badges = routeBadges(overlay.preview)
        if (badges.isEmpty()) return
        val palette = overlay.palette
        val bestLabel = context.getString(R.string.route_best_tag)
        val features = badges.map { badge ->
            val imageId = RouteBadgeRenderer.imageId(badge, palette)
            if (style.getImage(imageId) == null) {
                style.addImage(imageId, RouteBadgeRenderer.createBadge(context, badge, palette, bestLabel), false)
            }
            badgeImageIds += imageId
            Feature.fromGeometry(Point.fromLngLat(badge.coordinate.longitude, badge.coordinate.latitude)).apply {
                addStringProperty(PROP_BADGE_IMAGE, imageId)
                addStringProperty(PROP_ROUTE_ID, badge.routeId)
            }
        }
        style.addSource(GeoJsonSource(SOURCE_ROUTE_BADGES, FeatureCollection.fromFeatures(features).toJson()))
        val badgesLayer = SymbolLayer(LAYER_ROUTE_BADGES, SOURCE_ROUTE_BADGES).withProperties(
            PropertyFactory.iconImage(Expression.get(PROP_BADGE_IMAGE)),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
        style.addLayer(badgesLayer)
    }

    /**
     * Builds one GeoJSON line feature for every slow traffic stretch of [routes]. Each feature
     * carries its stretch color, so one layer draws amber, orange, red, and dark red pieces.
     * Returns null when no route has slow traffic to draw.
     */
    private fun trafficFeatureCollection(
        routes: List<DrivingRoute>,
        palette: RouteOverlayPalette,
        fromGeometryMeters: Double = 0.0,
    ): String? {
        val features = routes.flatMap { route ->
            slowTrafficSegments(route, fromGeometryMeters).map { segment ->
                Feature.fromGeometry(
                    LineString.fromLngLats(
                        segment.points.map { point -> Point.fromLngLat(point.longitude, point.latitude) },
                    ),
                ).apply {
                    addStringProperty(PROP_ROUTE_ID, route.id)
                    addStringProperty(PROP_TRAFFIC_COLOR, trafficColorHex(segment.flow, palette))
                }
            }
        }
        if (features.isEmpty()) return null
        return FeatureCollection.fromFeatures(features).toJson()
    }

    /** Draws slow traffic stretches with the flow color stored on each feature. */
    private fun addTrafficLayer(
        style: Style,
        layerId: String,
        sourceId: String,
        width: Float,
        opacity: Float,
    ) {
        val layer = LineLayer(layerId, sourceId)
        layer.setProperties(
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(Expression.toColor(Expression.get(PROP_TRAFFIC_COLOR))),
            PropertyFactory.lineWidth(width),
            PropertyFactory.lineOpacity(opacity),
        )
        addRouteLayer(style, layer)
    }

    private fun trafficColorHex(flow: TrafficFlow, palette: RouteOverlayPalette): String {
        val color = when (flow) {
            TrafficFlow.MODERATE -> palette.moderateTrafficColor
            TrafficFlow.SLOW -> palette.slowTrafficColor
            TrafficFlow.HEAVY -> palette.heavyTrafficColor
            TrafficFlow.STOPPED -> palette.stoppedTrafficColor
            TrafficFlow.FREE_FLOW, TrafficFlow.UNKNOWN -> palette.slowTrafficColor
        }
        return String.format(Locale.US, "#%06X", color and 0xFFFFFF)
    }

    private fun addLineLayer(
        style: Style,
        layerId: String,
        sourceId: String,
        color: Int,
        width: Float,
        opacity: Float,
    ) {
        val layer = LineLayer(layerId, sourceId)
        layer.setProperties(
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(width),
            PropertyFactory.lineOpacity(opacity),
        )
        addRouteLayer(style, layer)
    }

    /**
     * Adds a route line above the base map's roads but below its buildings and labels. The road
     * stays on the ground: in the tilted 3D view a building in front of the route then hides the
     * line instead of the line painting over the building. Street names stay readable above it.
     * Falls back to the top of the layer stack when the style has no building or symbol layer.
     */
    private fun addRouteLayer(style: Style, layer: Layer) {
        PhoneRouteLineLayer.insertRouteLayer(style, layer, ROUTE_LINE_OVERLAY_LAYERS)
    }

    private fun removeRouteOverlay(style: Style) {
        ROUTE_LAYERS.forEach { layerId -> if (style.getLayer(layerId) != null) style.removeLayer(layerId) }
        ROUTE_SOURCES.forEach { sourceId -> if (style.getSource(sourceId) != null) style.removeSource(sourceId) }
    }

    /**
     * Rewrites the selected route line and its slow-traffic colors at the current trim distance.
     * Only GeoJSON sources change; the route, alert, and puck layers are left untouched.
     */
    private fun updateSelectedRouteSources(style: Style, overlay: RouteOverlayState) {
        val selected = overlay.preview.selectedRoute
        val trim = overlay.trimFromMeters ?: 0.0
        val geometry = if (overlay.showSelectedRoute) {
            PhoneRouteLineLayer.activeGeometry(selected, overlay.trimFromMeters)
        } else {
            emptyList()
        }
        style.getSourceAs<GeoJsonSource>(SOURCE_SELECTED)?.setGeoJson(
            lineFeatureCollection(selected.id, geometry),
        )
        val trafficSource = style.getSourceAs<GeoJsonSource>(SOURCE_SELECTED_TRAFFIC)
        if (trafficSource != null) {
            val traffic = if (overlay.showSelectedRoute) {
                trafficFeatureCollection(listOf(selected), overlay.palette, trim)
            } else {
                null
            }
            trafficSource.setGeoJson(traffic ?: EMPTY_COLLECTION)
        }
    }

    private fun linesFeatureCollection(routes: List<DrivingRoute>): String =
        FeatureCollection.fromFeatures(
            routes.mapNotNull { route ->
                val points = route.geometry
                if (points.size < 2) return@mapNotNull null
                Feature.fromGeometry(
                    LineString.fromLngLats(points.map { Point.fromLngLat(it.longitude, it.latitude) }),
                ).apply { addStringProperty(PROP_ROUTE_ID, route.id) }
            },
        ).toJson()

    /** One route line feature for [geometry], or an empty collection when no line is left. */
    private fun lineFeatureCollection(routeId: String, geometry: List<GeoPoint>): String {
        if (geometry.size < 2) return EMPTY_COLLECTION
        return FeatureCollection.fromFeature(
            Feature.fromGeometry(
                LineString.fromLngLats(geometry.map { Point.fromLngLat(it.longitude, it.latitude) }),
            ).apply { addStringProperty(PROP_ROUTE_ID, routeId) },
        ).toJson()
    }

    private fun pointFeature(point: GeoPoint): String =
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude)),
        ).toJson()

    // --- Live road reports ---

    /**
     * Resolves a tap on the live report overlay. Alert clusters and pins sit on top, then closure
     * bars, then camera clusters and pins, then jam lines. A cluster tap zooms in to expand it and
     * dismisses any open card. Returns true when a marker, cluster, or jam line was hit, so the
     * same tap does not start any other map action.
     */
    private fun onMapClick(latLng: LatLng): Boolean {
        if (loadedStyle == null) return false
        val point = map.projection.toScreenLocation(latLng)
        queryClusterFeature(point, LAYER_ALERT_CLUSTERS)?.let { cluster ->
            onMapTapped?.invoke()
            zoomToCluster(SOURCE_ALERTS, cluster)
            return true
        }
        val alertCallback = onAlertTapped
        if (alertCallback != null) {
            val alertPin = queryAlertTap(point, LAYER_ALERTS, PIN_TAP_PADDING_DP)
            if (alertPin != null) {
                alertCallback(alertPin)
                return true
            }
            val closure = queryAlertTap(point, LAYER_CLOSURE_BAR, JAM_TAP_PADDING_DP)
            if (closure != null) {
                alertCallback(closure)
                return true
            }
        }
        queryClusterFeature(point, LAYER_DEFLOCK_CLUSTERS)?.let { cluster ->
            onMapTapped?.invoke()
            zoomToCluster(SOURCE_DEFLOCK_CAMERAS, cluster)
            return true
        }
        val cameraCallback = onCameraTapped
        if (cameraCallback != null) {
            val cameraId = queryCameraTap(point)
            if (cameraId != null) {
                cameraCallback(cameraId)
                return true
            }
        }
        if (alertCallback != null) {
            val jam = queryAlertTap(point, LAYER_JAM_LINES, JAM_TAP_PADDING_DP)
            if (jam != null) {
                alertCallback(jam)
                return true
            }
        }
        val routeCallback = onRouteTapped
        if (routeCallback != null) {
            val routeId = queryRouteTap(point)
            if (routeId != null) {
                routeCallback(routeId)
                return true
            }
        }
        // An empty map tap dismisses an open alert card without blocking the map's own handling.
        onMapTapped?.invoke()
        return false
    }

    /** Finds a cluster feature around [point] in [layerId], or null when no cluster is there. */
    private fun queryClusterFeature(point: PointF, layerId: String): Feature? {
        val padding = PIN_TAP_PADDING_DP * context.resources.displayMetrics.density
        val area = RectF(point.x - padding, point.y - padding, point.x + padding, point.y + padding)
        val features = try {
            map.queryRenderedFeatures(area, layerId)
        } catch (_: RuntimeException) {
            // The style can still be settling right after a style switch.
            emptyList()
        }
        return features.firstOrNull()
    }

    /** Zooms smoothly to expand [feature] from the clustered source [sourceId]. */
    private fun zoomToCluster(sourceId: String, feature: Feature) {
        val point = feature.geometry() as? Point ?: return
        val expansionZoom = try {
            loadedStyle?.getSourceAs<GeoJsonSource>(sourceId)?.getClusterExpansionZoom(feature)
        } catch (_: RuntimeException) {
            null
        }
        val targetZoom = clusterTargetZoom(map.cameraPosition.zoom, expansionZoom, MAX_ZOOM)
        val target = GeoPoint(latitude = point.latitude(), longitude = point.longitude())
        val callback = onClusterTapped
        if (callback != null) {
            callback(target, targetZoom)
            return
        }
        try {
            map.animateCamera(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(target.latitude, target.longitude),
                    targetZoom,
                ),
                CLUSTER_ZOOM_DURATION_MILLIS,
            )
        } catch (_: RuntimeException) {
            // The map can be busy during a style switch; leave the camera as is.
        }
    }

    /** Finds the id of a route line or route bubble around [point] in the preview, or null. */
    private fun queryRouteTap(point: PointF): String? {
        if (routeOverlay == null) return null
        val padding = JAM_TAP_PADDING_DP * context.resources.displayMetrics.density
        val area = RectF(point.x - padding, point.y - padding, point.x + padding, point.y + padding)
        val layerIds = listOf(
            LAYER_ROUTE_BADGES,
            LAYER_ALTERNATIVE_TRAFFIC,
            LAYER_ALTERNATIVE_LINE,
            LAYER_ALTERNATIVE_CASING,
        )
        for (layerId in layerIds) {
            val features = try {
                map.queryRenderedFeatures(area, layerId)
            } catch (_: RuntimeException) {
                // The style can still be settling right after a style switch.
                emptyList()
            }
            val routeId = features.firstNotNullOfOrNull { feature ->
                feature.getStringProperty(PROP_ROUTE_ID)?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (routeId != null) return routeId
        }
        return null
    }

    /** Finds the id of a DeFlock camera pin around [point], or null when no pin is there. */
    private fun queryCameraTap(point: PointF): String? {
        val padding = PIN_TAP_PADDING_DP * context.resources.displayMetrics.density
        val area = RectF(point.x - padding, point.y - padding, point.x + padding, point.y + padding)
        val features = try {
            map.queryRenderedFeatures(area, LAYER_DEFLOCK_CAMERAS)
        } catch (_: RuntimeException) {
            // The style can still be settling right after a style switch.
            emptyList()
        }
        return features.firstNotNullOfOrNull { feature ->
            feature.getStringProperty(PROP_ID)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    /** Finds a report feature around [point] in [layerId], within [paddingDp] of the tap. */
    private fun queryAlertTap(point: PointF, layerId: String, paddingDp: Float): AlertTap? {
        val padding = paddingDp * context.resources.displayMetrics.density
        val area = RectF(point.x - padding, point.y - padding, point.x + padding, point.y + padding)
        val features = try {
            map.queryRenderedFeatures(area, layerId)
        } catch (_: RuntimeException) {
            // The style can still be settling right after a style switch.
            emptyList()
        }
        return features.firstNotNullOfOrNull { feature ->
            alertTapFromProperties(
                id = feature.getStringProperty(PROP_ID),
                category = feature.getStringProperty(PROP_CATEGORY),
            )
        }
    }

    /**
     * Updates the alert overlay: registers pin images, updates each GeoJSON source, and creates the
     * jam, alert pin, and camera layers only when they are missing. Later polls reuse the sources
     * and layers through setGeoJson and visibility changes. Pass null to clear everything.
     */
    private fun renderAlertOverlay(style: Style, overlay: AlertOverlayState?) {
        if (overlay == null) {
            removeAlertOverlay(style)
            Log.d(TAG, "Traffic jam line features rendered: 0")
            Log.d(TAG, "Closure line features rendered: 0")
            return
        }
        val wazeVisible = overlay.liveWazeReportsEnabled
        val markers = if (wazeVisible) overlay.alerts.filter { it.category in markerAlertCategories } else emptyList()
        val closures = markers.filter { it.category == RoadAlertCategory.CLOSURE }
        val showJams = wazeVisible && overlay.trafficJamsEnabled
        val jams = if (showJams) overlay.trafficJams else emptyList()
        // Register every pin bitmap, including the road-closed icon, on the active style. MapLibre
        // drops images on every style reload, including day/night and Google style switches.
        ensureAlertIcons(style)

        var layerAdded = updateClosureLayer(style, closures, visible = wazeVisible)
        if (updateJamLayer(style, jams, visible = showJams)) layerAdded = true
        // Camera clusters and pins sit below closure bars and Waze markers, so a camera never
        // covers a road closure or alert pin.
        if (updateCameraMarkerLayer(style, overlay.cameras)) layerAdded = true
        if (updateAlertMarkerLayer(style, markers)) layerAdded = true
        // Newly added layers can land above the puck; put the puck back on top when that happens.
        if (layerAdded) raisePuck(style)
    }

    /** Registers every category and subtype pin bitmap on [style]. MapLibre drops images on style changes. */
    private fun ensureAlertIcons(style: Style) {
        for (category in RoadAlertCategory.entries) {
            ensureAlertIcon(style, category, RoadAlertSubtype.NONE)
        }
        for (subtype in RoadAlertSubtype.entries) {
            val category = alertCategoryForSubtype(subtype) ?: continue
            ensureAlertIcon(style, category, subtype)
        }
        if (style.getImage(DEFLOCK_ICON_ID) == null) {
            val bitmap = AlertPinRenderer.createPin(context, deFlockPinIconRes(), deFlockPinColor)
            style.addImage(DEFLOCK_ICON_ID, bitmap, false)
        }
    }

    /** Registers one alert pin bitmap on [style] if it is not registered yet. */
    private fun ensureAlertIcon(style: Style, category: RoadAlertCategory, subtype: RoadAlertSubtype) {
        val iconId = alertIconId(category, subtype)
        if (style.getImage(iconId) != null) return
        val bitmap = AlertPinRenderer.createPin(context, alertPinIconRes(category, subtype), alertPinColor(category))
        style.addImage(iconId, bitmap, false)
    }

    /**
     * Creates or updates the road-closure bar: a red dashed stripe over a white casing line, with
     * one LineString feature per closed stretch. Both line layers filter on the closure category
     * string and sit above the base map roads and buildings, below alert pins and the puck. The
     * source and layers are reused across polls and switch changes. Returns true when layers were
     * added.
     */
    private fun updateClosureLayer(style: Style, closures: List<RoadAlert>, visible: Boolean): Boolean {
        val rendered = if (visible) closureLineCount(closures) else 0
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_CLOSURE_LINES)
        val casingExisting = style.getLayer(LAYER_CLOSURE_CASING)
        val barExisting = style.getLayer(LAYER_CLOSURE_BAR)
        if (source == null) {
            if (rendered == 0) {
                Log.d(TAG, "Closure line features rendered: 0")
                return false
            }
            style.addSource(
                GeoJsonSource(SOURCE_CLOSURE_LINES, closureLineFeatureCollection(closures)),
            )
        } else {
            source.setGeoJson(
                if (rendered == 0) EMPTY_COLLECTION else closureLineFeatureCollection(closures),
            )
        }

        val visibility = if (rendered > 0) Property.VISIBLE else Property.NONE
        casingExisting?.setProperties(PropertyFactory.visibility(visibility))
        barExisting?.setProperties(PropertyFactory.visibility(visibility))
        if (rendered == 0) {
            Log.d(TAG, "Closure line features rendered: 0")
            return false
        }

        var layerAdded = false
        if (casingExisting == null) {
            val casing = LineLayer(LAYER_CLOSURE_CASING, SOURCE_CLOSURE_LINES).apply {
                setFilter(Expression.eq(Expression.get(PROP_CATEGORY), CLOSURE_FEATURE_TYPE))
                setProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor(CLOSURE_CASING_COLOR),
                    PropertyFactory.lineWidth(CLOSURE_CASING_WIDTH_DP),
                    PropertyFactory.lineOpacity(1f),
                )
            }
            addClosureLayer(style, casing)
            layerAdded = true
        }
        if (barExisting == null) {
            val bar = LineLayer(LAYER_CLOSURE_BAR, SOURCE_CLOSURE_LINES).apply {
                setFilter(Expression.eq(Expression.get(PROP_CATEGORY), CLOSURE_FEATURE_TYPE))
                setProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor(CLOSURE_BAR_COLOR),
                    PropertyFactory.lineWidth(CLOSURE_BAR_WIDTH_DP),
                    PropertyFactory.lineDasharray(arrayOf(1f, 1f)),
                    PropertyFactory.lineOpacity(1f),
                )
            }
            addClosureLayer(style, bar)
            layerAdded = true
        }
        Log.d(TAG, "Closure line features rendered: $rendered")
        return layerAdded
    }

    /**
     * Adds a closure layer above the base map roads, camera markers, and jam lines, and directly
     * below the Waze alert markers, so barricade pins and alert clusters stay on top.
     */
    private fun addClosureLayer(style: Style, layer: Layer) {
        val anchor = CLOSURE_BELOW_ANCHORS.firstOrNull { style.getLayer(it) != null }
        if (anchor != null) {
            style.addLayerBelow(layer, anchor)
        } else {
            style.addLayer(layer)
        }
    }

    /**
     * Creates or updates the dedicated traffic jam source and LineLayer. The source and layer stay
     * on the style across polls and switch changes; only the GeoJSON data and visibility change.
     * The layer is inserted below existing layers that must stay above jam lines, such as route
     * lines and alert pins. Returns true when the layer was added to the style.
     */
    private fun updateJamLayer(style: Style, jams: List<TrafficJam>, visible: Boolean): Boolean {
        val rendered = if (visible) trafficJamLineCount(jams) else 0
        val geoJson = if (visible) trafficJamFeatureCollection(jams) else EMPTY_COLLECTION
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_JAM_LINES)
        if (source == null) {
            style.addSource(GeoJsonSource(SOURCE_JAM_LINES, geoJson))
        } else {
            source.setGeoJson(geoJson)
        }

        var layerAdded = false
        val existingLayer = style.getLayer(LAYER_JAM_LINES)
        if (existingLayer == null) {
            val jamLayer = LineLayer(LAYER_JAM_LINES, SOURCE_JAM_LINES).apply {
                setProperties(
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineColor(Expression.toColor(Expression.get(PROP_JAM_COLOR))),
                    PropertyFactory.lineWidth(8f),
                    PropertyFactory.lineOpacity(0.9f),
                    PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE),
                )
            }
            val anchor = JAM_BELOW_ANCHORS.firstOrNull { style.getLayer(it) != null }
            if (anchor != null) {
                style.addLayerBelow(jamLayer, anchor)
            } else {
                style.addLayer(jamLayer)
            }
            layerAdded = true
        } else {
            existingLayer.setProperties(PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE))
        }
        Log.d(TAG, "Traffic jam line features rendered: $rendered")
        return layerAdded
    }

    /** Creates or updates the clustered alert source and its cluster, count, and pin layers. */
    private fun updateAlertMarkerLayer(style: Style, markers: List<RoadAlert>): Boolean {
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_ALERTS)
        if (source == null) {
            if (markers.isEmpty()) return false
            style.addSource(
                GeoJsonSource(
                    SOURCE_ALERTS,
                    alertFeatureCollection(markers),
                    clusterSourceOptions(withAlertPriority = true),
                ),
            )
        } else {
            source.setGeoJson(if (markers.isEmpty()) EMPTY_COLLECTION else alertFeatureCollection(markers))
        }
        return syncClusteredMarkerLayers(
            style = style,
            circleLayerId = LAYER_ALERT_CLUSTERS,
            countLayerId = LAYER_ALERT_CLUSTER_COUNT,
            pinLayerId = LAYER_ALERTS,
            sourceId = SOURCE_ALERTS,
            circleColor = alertClusterColorExpression(),
            show = markers.isNotEmpty(),
            addLayer = { layer -> style.addLayer(layer) },
        ) {
            SymbolLayer(LAYER_ALERTS, SOURCE_ALERTS).apply {
                setFilter(Expression.not(Expression.has(PROP_POINT_COUNT)))
                setProperties(
                    PropertyFactory.iconImage(Expression.get(PROP_ALERT_ICON)),
                    PropertyFactory.iconSize(1f),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
            }
        }
    }

    /** Creates or updates the clustered DeFlock camera source and its cluster, count, and pin layers. */
    private fun updateCameraMarkerLayer(style: Style, cameras: List<DeFlockCamera>): Boolean {
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_DEFLOCK_CAMERAS)
        if (source == null) {
            if (cameras.isEmpty()) return false
            style.addSource(
                GeoJsonSource(
                    SOURCE_DEFLOCK_CAMERAS,
                    cameraFeatureCollection(cameras),
                    clusterSourceOptions(),
                ),
            )
        } else {
            source.setGeoJson(if (cameras.isEmpty()) EMPTY_COLLECTION else cameraFeatureCollection(cameras))
        }
        return syncClusteredMarkerLayers(
            style = style,
            circleLayerId = LAYER_DEFLOCK_CLUSTERS,
            countLayerId = LAYER_DEFLOCK_CLUSTER_COUNT,
            pinLayerId = LAYER_DEFLOCK_CAMERAS,
            sourceId = SOURCE_DEFLOCK_CAMERAS,
            circleColor = Expression.color(deFlockClusterColor),
            show = cameras.isNotEmpty(),
            addLayer = { layer -> insertCameraLayer(style, layer) },
        ) {
            SymbolLayer(LAYER_DEFLOCK_CAMERAS, SOURCE_DEFLOCK_CAMERAS).apply {
                setFilter(Expression.not(Expression.has(PROP_POINT_COUNT)))
                setProperties(
                    PropertyFactory.iconImage(DEFLOCK_ICON_ID),
                    // Keep camera pins small at city and overview zoom so they do not crowd the
                    // map, size them close to Waze alert pins at street zoom, and grow them a
                    // little when zoomed in. The base badge bitmap is 34 dp, the same as a Waze
                    // alert pin.
                    PropertyFactory.iconSize(
                        Expression.interpolate(
                            Expression.linear(),
                            Expression.zoom(),
                            Expression.stop(10f, 0.55f),
                            Expression.stop(13f, 0.70f),
                            Expression.stop(16f, 0.92f),
                            Expression.stop(19f, 1.06f),
                        ),
                    ),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
            }
        }
    }

    /** Cluster options shared by the live marker sources. */
    private fun clusterSourceOptions(withAlertPriority: Boolean = false): GeoJsonOptions {
        val options = GeoJsonOptions()
            .withCluster(true)
            .withClusterRadius(CLUSTER_RADIUS)
            .withClusterMaxZoom(CLUSTER_MAX_ZOOM)
            .withClusterMinPoints(CLUSTER_MIN_POINTS)
        if (withAlertPriority) {
            options.withClusterProperty(
                PROP_CLUSTER_PRIORITY,
                Expression.max(Expression.accumulated(), Expression.get(PROP_CLUSTER_PRIORITY)),
                alertClusterPriorityExpression(),
            )
        }
        return options
    }

    /** Maps each alert marker's category to its cluster priority for mixed cluster aggregation. */
    private fun alertClusterPriorityExpression(): Expression {
        val cases = ArrayList<Expression>()
        for (category in markerAlertCategories) {
            cases += Expression.eq(Expression.get(PROP_CATEGORY), category.name)
            cases += Expression.literal(alertClusterPriority(category))
        }
        cases += Expression.literal(0)
        return Expression.switchCase(*cases.toTypedArray())
    }

    /** Picks the cluster badge color from the highest priority category in the cluster. */
    private fun alertClusterColorExpression(): Expression {
        val cases = ArrayList<Expression>()
        for (category in markerAlertCategories) {
            cases += Expression.eq(
                Expression.get(PROP_CLUSTER_PRIORITY),
                Expression.literal(alertClusterPriority(category)),
            )
            cases += Expression.color(alertClusterColor(category))
        }
        cases += Expression.color(alertClusterColor(RoadAlertCategory.POLICE))
        return Expression.switchCase(*cases.toTypedArray())
    }

    /**
     * Creates or updates the three layers of one clustered marker source: the count circle, the
     * count text, and the individual marker pins. Cluster layers filter on the MapLibre
     * "point_count" property; the pin layer shows the remaining unclustered points. Existing
     * layers only change visibility so later polls reuse them. Returns true when a layer was added.
     */
    private fun syncClusteredMarkerLayers(
        style: Style,
        circleLayerId: String,
        countLayerId: String,
        pinLayerId: String,
        sourceId: String,
        circleColor: Expression,
        show: Boolean,
        addLayer: (Layer) -> Unit,
        createPinLayer: () -> SymbolLayer,
    ): Boolean {
        val visibility = PropertyFactory.visibility(if (show) Property.VISIBLE else Property.NONE)
        style.getLayer(circleLayerId)?.setProperties(visibility)
        style.getLayer(countLayerId)?.setProperties(visibility)
        style.getLayer(pinLayerId)?.setProperties(visibility)
        if (!show) return false
        var layerAdded = false
        if (style.getLayer(circleLayerId) == null) {
            addLayer(createClusterCircleLayer(circleLayerId, sourceId, circleColor))
            layerAdded = true
        }
        if (style.getLayer(countLayerId) == null) {
            addLayer(createClusterCountLayer(countLayerId, sourceId))
            layerAdded = true
        }
        if (style.getLayer(pinLayerId) == null) {
            addLayer(createPinLayer())
            layerAdded = true
        }
        return layerAdded
    }

    /** Circle layer for cluster badges: colored disc, white ring, and radius that grows with count. */
    private fun createClusterCircleLayer(layerId: String, sourceId: String, color: Expression): CircleLayer =
        CircleLayer(layerId, sourceId).apply {
            setFilter(Expression.has(PROP_POINT_COUNT))
            setProperties(
                PropertyFactory.circleColor(color),
                PropertyFactory.circleOpacity(1f),
                PropertyFactory.circleStrokeColor(CLUSTER_STROKE_COLOR),
                PropertyFactory.circleStrokeWidth(CLUSTER_STROKE_WIDTH_DP),
                PropertyFactory.circleRadius(
                    Expression.step(
                        Expression.get(PROP_POINT_COUNT),
                        CLUSTER_RADIUS_BASE_DP,
                        Expression.stop(CLUSTER_MEDIUM_MIN_COUNT, CLUSTER_RADIUS_MEDIUM_DP),
                        Expression.stop(CLUSTER_LARGE_MIN_COUNT, CLUSTER_RADIUS_LARGE_DP),
                    ),
                ),
            )
        }

    /** Symbol layer for the white bold count centered inside each cluster circle. */
    private fun createClusterCountLayer(layerId: String, sourceId: String): SymbolLayer =
        SymbolLayer(layerId, sourceId).apply {
            setFilter(Expression.has(PROP_POINT_COUNT))
            setProperties(
                PropertyFactory.textField(Expression.toString(Expression.get(PROP_POINT_COUNT))),
                PropertyFactory.textSize(CLUSTER_TEXT_SIZE_DP),
                PropertyFactory.textColor(CLUSTER_TEXT_COLOR),
                PropertyFactory.textFont(arrayOf(CLUSTER_FONT)),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_CENTER),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
            )
        }

    /** Inserts a camera marker layer above jam lines and below closure bars and Waze markers. */
    private fun insertCameraLayer(style: Style, layer: Layer) {
        val anchor = CAMERA_BELOW_ANCHORS.firstOrNull { style.getLayer(it) != null }
        if (anchor != null) {
            style.addLayerBelow(layer, anchor)
        } else {
            style.addLayer(layer)
        }
    }

    /**
     * Removes the alert layers and adds them again above the current route overlay using the
     * existing sources: jam lines below the route lines, alert pins and camera pins above them.
     * Called when the route overlay changes, not on every poll.
     */
    private fun raiseAlertLayers(style: Style) {
        val overlay = alertOverlay ?: return
        if (ALERT_LAYERS.none { style.getLayer(it) != null }) return
        removeAlertLayers(style)
        renderAlertOverlay(style, overlay)
    }

    /** Brings the location puck back above every other overlay layer. */
    private fun raisePuck(style: Style) {
        val puck = locationPuck
        if (puck != null && style.getLayer(LAYER_PUCK_DOT) != null) {
            removePuckLayers(style)
            addPuckLayers(style, puck.palette)
        }
    }

    private fun removeAlertLayers(style: Style) {
        ALERT_LAYERS.forEach { layerId -> if (style.getLayer(layerId) != null) style.removeLayer(layerId) }
    }

    private fun removeAlertOverlay(style: Style) {
        removeAlertLayers(style)
        ALERT_SOURCES.forEach { sourceId -> if (style.getSource(sourceId) != null) style.removeSource(sourceId) }
    }

    private fun cameraFeatureCollection(cameras: List<DeFlockCamera>): String =
        FeatureCollection.fromFeatures(
            cameras.map { camera ->
                Feature.fromGeometry(Point.fromLngLat(camera.location.longitude, camera.location.latitude)).apply {
                    addStringProperty(PROP_ID, camera.id)
                }
            },
        ).toJson()

    // --- User-location puck ---

    /** Draws the puck on top of every other layer, or refreshes it in place when it is already drawn. */
    private fun renderLocationPuck(style: Style) {
        val puck = locationPuck
        if (puck == null) {
            removeLocationPuck(style)
            return
        }
        if (style.getLayer(LAYER_PUCK_DOT) == null) {
            addLocationPuck(style, puck)
        } else {
            updatePuckSources(style, puck)
        }
    }

    private fun addLocationPuck(style: Style, puck: LocationPuckState) {
        style.addSource(GeoJsonSource(SOURCE_PUCK_ACCURACY, accuracyCollection(puck)))
        style.addSource(GeoJsonSource(SOURCE_PUCK_HEADING, headingCollection(puck)))
        style.addSource(GeoJsonSource(SOURCE_PUCK_DOT, dotCollection(puck)))
        style.addSource(GeoJsonSource(SOURCE_PUCK_ROUTE, routePuckCollection(puck)))
        addPuckLayers(style, puck.palette)
    }

    private fun addPuckLayers(style: Style, palette: LocationPuckPalette) {
        val accuracy = FillLayer(LAYER_PUCK_ACCURACY, SOURCE_PUCK_ACCURACY)
        accuracy.setProperties(
            PropertyFactory.fillColor(palette.accuracyColor),
            PropertyFactory.fillOpacity(0.14f),
        )
        style.addLayer(accuracy)

        val heading = FillLayer(LAYER_PUCK_HEADING, SOURCE_PUCK_HEADING)
        heading.setProperties(
            PropertyFactory.fillColor(palette.headingColor),
            PropertyFactory.fillOpacity(0.32f),
        )
        style.addLayer(heading)

        val dot = CircleLayer(LAYER_PUCK_DOT, SOURCE_PUCK_DOT)
        dot.setProperties(
            PropertyFactory.circleRadius(7.5f),
            PropertyFactory.circleColor(palette.dotColor),
            PropertyFactory.circleStrokeColor(palette.strokeColor),
            PropertyFactory.circleStrokeWidth(3.5f),
        )
        style.addLayer(dot)

        // Active-route navigation replaces the free-drive dot and beam with a larger, crisper
        // arrow puck. The source is empty outside navigation, so the free-drive look is unchanged.
        val routeIconId = ActiveRoutePuckRenderer.imageId()
        if (style.getImage(routeIconId) == null) {
            style.addImage(
                routeIconId,
                ActiveRoutePuckRenderer.createPuck(context),
                false,
            )
        }
        val routePuck = SymbolLayer(LAYER_PUCK_ROUTE, SOURCE_PUCK_ROUTE).withProperties(
            PropertyFactory.iconImage(routeIconId),
            PropertyFactory.iconSize(1f),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
            PropertyFactory.iconRotate(Expression.get(PROP_PUCK_HEADING)),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
        style.addLayer(routePuck)
    }

    private fun updatePuckSources(style: Style, puck: LocationPuckState) {
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_ACCURACY)?.setGeoJson(accuracyCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_HEADING)?.setGeoJson(headingCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_DOT)?.setGeoJson(dotCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_ROUTE)?.setGeoJson(routePuckCollection(puck))
    }

    private fun removePuckLayers(style: Style) {
        PUCK_LAYERS.forEach { layerId -> if (style.getLayer(layerId) != null) style.removeLayer(layerId) }
    }

    private fun removeLocationPuck(style: Style) {
        removePuckLayers(style)
        PUCK_SOURCES.forEach { sourceId -> if (style.getSource(sourceId) != null) style.removeSource(sourceId) }
    }

    private fun dotCollection(puck: LocationPuckState): String {
        // During active guidance the route puck icon replaces the free-drive dot.
        if (puck.isActiveRoute) return EMPTY_COLLECTION
        val coordinate = puck.location.coordinate
        return FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(coordinate.longitude, coordinate.latitude)),
        ).toJson()
    }

    private fun accuracyCollection(puck: LocationPuckState): String {
        val accuracy = puck.location.accuracyMeters
        if (accuracy <= 0f) return EMPTY_COLLECTION
        val center = puck.location.coordinate
        val points = (0 until ACCURACY_SEGMENTS).map { index ->
            destinationPoint(center, 360.0 * index / ACCURACY_SEGMENTS, accuracy.toDouble())
        }
        return FeatureCollection.fromFeature(
            Feature.fromGeometry(polygonOf(points + points.first())),
        ).toJson()
    }

    private fun headingCollection(puck: LocationPuckState): String {
        // The route puck has its own directional arrow, so the broad free-drive beam is omitted.
        if (puck.isActiveRoute) return EMPTY_COLLECTION
        val location = puck.location
        val heading = location.headingDegrees
        if (heading == null || (!location.showsHeading && !puck.forceHeading)) return EMPTY_COLLECTION
        val center = location.coordinate
        val baseHeading = heading.toDouble()
        val ring = ArrayList<GeoPoint>(HEADING_ARC_STEPS + 3)
        ring += center
        for (index in 0..HEADING_ARC_STEPS) {
            val angle = baseHeading - HEADING_HALF_ANGLE_DEGREES +
                2 * HEADING_HALF_ANGLE_DEGREES * index / HEADING_ARC_STEPS
            ring += destinationPoint(center, angle, HEADING_LENGTH_METERS)
        }
        ring += center
        return FeatureCollection.fromFeature(Feature.fromGeometry(polygonOf(ring))).toJson()
    }

    /** Point and smoothed heading for the active-route arrow puck; empty outside navigation. */
    private fun routePuckCollection(puck: LocationPuckState): String {
        if (!puck.isActiveRoute) return EMPTY_COLLECTION
        val location = puck.location
        val coordinate = location.coordinate
        val heading = location.headingDegrees
            ?.takeIf { it.isFinite() }
            ?.let { normalizeBearing(it.toDouble()).toFloat() }
            ?: 0f
        return FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(coordinate.longitude, coordinate.latitude)).apply {
                addNumberProperty(PROP_PUCK_HEADING, heading)
            },
        ).toJson()
    }

    private fun polygonOf(ring: List<GeoPoint>): Polygon =
        Polygon.fromLngLats(listOf(ring.map { point -> Point.fromLngLat(point.longitude, point.latitude) }))

    companion object {
        /** Fill-extrusion building layer present in every bundled style. */
        const val LAYER_BUILDINGS_3D = "building-3d"

        /** Flat building layer present in every bundled style. */
        const val LAYER_BUILDINGS_2D = "building-2d"

        private const val MIN_ZOOM = 2.0
        private const val MAX_ZOOM = 20.0

        // Preview lines stay slim; active navigation gets a wide, saturated blue line with a
        // crisp dark casing that fills more of the lane. Selected-route styling and geometry live
        // in PhoneRouteLineLayer.
        private const val ALTERNATIVE_LINE_WIDTH_DP = 4f
        private const val ALTERNATIVE_CASING_WIDTH_DP = 6.5f
        private const val ALTERNATIVE_TRAFFIC_WIDTH_DP = 3.8f

        // Route overlay sources and layers. Layers are listed bottom to top.
        private const val SOURCE_ALTERNATIVES = "razor-route-alternatives"
        private const val SOURCE_SELECTED = PhoneRouteLineLayer.SOURCE_SELECTED
        private const val SOURCE_ORIGIN = "razor-route-origin"
        private const val SOURCE_DESTINATION = "razor-route-destination"
        private const val SOURCE_ROUTE_BADGES = "razor-route-badges"
        private const val SOURCE_SELECTED_TRAFFIC = PhoneRouteLineLayer.SOURCE_SELECTED_TRAFFIC
        private const val SOURCE_ALTERNATIVE_TRAFFIC = "razor-route-alternative-traffic"
        private const val LAYER_ALTERNATIVE_CASING = "razor-route-alternative-casing"
        private const val LAYER_ALTERNATIVE_LINE = "razor-route-alternative-line"
        private const val LAYER_ALTERNATIVE_TRAFFIC = "razor-route-alternative-traffic-line"
        private const val LAYER_SELECTED_CASING = PhoneRouteLineLayer.LAYER_SELECTED_CASING
        private const val LAYER_SELECTED_LINE = PhoneRouteLineLayer.LAYER_SELECTED_LINE
        private const val LAYER_SELECTED_TRAFFIC = PhoneRouteLineLayer.LAYER_SELECTED_TRAFFIC
        private const val LAYER_ORIGIN = "razor-route-origin-marker"
        private const val LAYER_DESTINATION = "razor-route-destination-marker"
        private const val LAYER_ROUTE_BADGES = "razor-route-badges-layer"
        private const val SOURCE_PLACE_PIN = "razor-place-pin-source"
        private const val LAYER_PLACE_PIN = "razor-place-pin-layer"
        private const val SOURCE_SAVED_PINS = "razor-saved-pins-source"
        private const val LAYER_SAVED_PINS = "razor-saved-pins-layer"
        private const val PROP_PIN_IMAGE = "pinImage"
        private const val PROP_ROUTE_ID = "routeId"
        private const val PROP_BADGE_IMAGE = "badgeImage"
        private const val PROP_TRAFFIC_COLOR = "trafficColor"

        private val ROUTE_LAYERS = listOf(
            LAYER_ALTERNATIVE_CASING,
            LAYER_ALTERNATIVE_LINE,
            LAYER_ALTERNATIVE_TRAFFIC,
            LAYER_SELECTED_CASING,
            LAYER_SELECTED_LINE,
            LAYER_SELECTED_TRAFFIC,
            LAYER_ORIGIN,
            LAYER_DESTINATION,
            LAYER_ROUTE_BADGES,
        )
        private val ROUTE_SOURCES = listOf(
            SOURCE_ALTERNATIVES,
            SOURCE_SELECTED,
            SOURCE_SELECTED_TRAFFIC,
            SOURCE_ALTERNATIVE_TRAFFIC,
            SOURCE_ORIGIN,
            SOURCE_DESTINATION,
            SOURCE_ROUTE_BADGES,
        )

        // Live road report sources and layers. Layers are listed bottom to top.
        private const val SOURCE_CLOSURE_LINES = "razor-alert-closures"
        private const val SOURCE_JAM_LINES = "razor-alert-jams"
        private const val SOURCE_ALERTS = "razor-alerts"
        private const val LAYER_CLOSURE_CASING = "razor-alert-closure-casing"
        private const val LAYER_CLOSURE_BAR = "razor-alert-closure-bar"
        private const val LAYER_JAM_LINES = "razor-alert-jam-lines"
        private const val LAYER_ALERTS = "razor-alert-markers"
        private const val LAYER_ALERT_CLUSTERS = "razor-alert-clusters"
        private const val LAYER_ALERT_CLUSTER_COUNT = "razor-alert-cluster-count"
        private const val SOURCE_DEFLOCK_CAMERAS = "razor-deflock-cameras"
        private const val LAYER_DEFLOCK_CAMERAS = "razor-deflock-camera-markers"
        private const val LAYER_DEFLOCK_CLUSTERS = "razor-deflock-camera-clusters"
        private const val LAYER_DEFLOCK_CLUSTER_COUNT = "razor-deflock-camera-cluster-count"
        private const val DEFLOCK_ICON_ID = "razor-deflock-pin"
        private const val TAG = "MapController"
        private const val CLOSURE_CASING_WIDTH_DP = 11f
        private const val CLOSURE_BAR_WIDTH_DP = 9f
        private const val CLOSURE_BAR_COLOR = 0xFFDC2626.toInt()
        private const val CLOSURE_CASING_COLOR = 0xFFFFFFFF.toInt()

        // Cluster badge style: white ring around a colored disc, with a white bold count inside.
        private const val CLUSTER_STROKE_WIDTH_DP = 2.5f
        private const val CLUSTER_TEXT_SIZE_DP = 13f
        private const val CLUSTER_FONT = "Noto Sans Bold"
        private const val CLUSTER_STROKE_COLOR = 0xFFFFFFFF.toInt()
        private const val CLUSTER_TEXT_COLOR = 0xFFFFFFFF.toInt()
        private const val CLUSTER_RADIUS_BASE_DP = 16f
        private const val CLUSTER_RADIUS_MEDIUM_DP = 20f
        private const val CLUSTER_RADIUS_LARGE_DP = 24f
        private const val CLUSTER_MEDIUM_MIN_COUNT = 10
        private const val CLUSTER_LARGE_MIN_COUNT = 50
        private const val CLUSTER_ZOOM_DURATION_MILLIS = 320

        // Camera markers sit above jam lines and below closure bars and Waze alert markers, so a
        // camera never covers a closure or alert pin.
        private val CAMERA_BELOW_ANCHORS = listOf(
            LAYER_CLOSURE_CASING,
            LAYER_CLOSURE_BAR,
            LAYER_ALERT_CLUSTERS,
            LAYER_ALERT_CLUSTER_COUNT,
            LAYER_ALERTS,
        )
        private val CLOSURE_BELOW_ANCHORS = listOf(
            LAYER_ALERT_CLUSTERS,
            LAYER_ALERT_CLUSTER_COUNT,
            LAYER_ALERTS,
        )

        // Layers that must stay above traffic jam lines. The jam layer is inserted below the first
        // one present, so jam lines never cover camera markers, alert pins, or closure bars.
        private val JAM_BELOW_ANCHORS = listOf(
            LAYER_SELECTED_CASING,
            LAYER_ALTERNATIVE_CASING,
            LAYER_DEFLOCK_CLUSTERS,
            LAYER_DEFLOCK_CLUSTER_COUNT,
            LAYER_DEFLOCK_CAMERAS,
            LAYER_CLOSURE_CASING,
            LAYER_CLOSURE_BAR,
            LAYER_ALERT_CLUSTERS,
            LAYER_ALERT_CLUSTER_COUNT,
            LAYER_ALERTS,
        )

        // Extra screen padding around a tap so pins, closure bars, and thick jam lines are easy to hit.
        private const val PIN_TAP_PADDING_DP = 8f
        private const val JAM_TAP_PADDING_DP = 14f

        // Live overlay layers, listed bottom to top.
        private val ALERT_LAYERS = listOf(
            LAYER_JAM_LINES,
            LAYER_DEFLOCK_CLUSTERS,
            LAYER_DEFLOCK_CLUSTER_COUNT,
            LAYER_DEFLOCK_CAMERAS,
            LAYER_CLOSURE_CASING,
            LAYER_CLOSURE_BAR,
            LAYER_ALERT_CLUSTERS,
            LAYER_ALERT_CLUSTER_COUNT,
            LAYER_ALERTS,
        )
        private val ALERT_SOURCES = listOf(
            SOURCE_CLOSURE_LINES,
            SOURCE_JAM_LINES,
            SOURCE_ALERTS,
            SOURCE_DEFLOCK_CAMERAS,
        )

        // User-location puck sources and layers. Layers are listed bottom to top.
        private const val SOURCE_PUCK_ACCURACY = "razor-location-accuracy"
        private const val SOURCE_PUCK_HEADING = "razor-location-heading"
        private const val SOURCE_PUCK_DOT = "razor-location-dot"
        private const val SOURCE_PUCK_ROUTE = "razor-location-route-puck"
        private const val LAYER_PUCK_ACCURACY = "razor-location-accuracy-fill"
        private const val LAYER_PUCK_HEADING = "razor-location-heading-fill"
        private const val LAYER_PUCK_DOT = "razor-location-dot-circle"
        private const val LAYER_PUCK_ROUTE = "razor-location-route-puck-layer"
        private const val PROP_PUCK_HEADING = "heading"

        private val PUCK_LAYERS = listOf(
            LAYER_PUCK_ACCURACY,
            LAYER_PUCK_HEADING,
            LAYER_PUCK_DOT,
            LAYER_PUCK_ROUTE,
        )
        private val PUCK_SOURCES = listOf(
            SOURCE_PUCK_ACCURACY,
            SOURCE_PUCK_HEADING,
            SOURCE_PUCK_DOT,
            SOURCE_PUCK_ROUTE,
        )

        // Overlay symbol layers that are not base-map street labels.
        private val ROUTE_LINE_OVERLAY_LAYERS = setOf(
            LAYER_ROUTE_BADGES,
            LAYER_ALERTS,
            LAYER_ALERT_CLUSTERS,
            LAYER_ALERT_CLUSTER_COUNT,
            LAYER_DEFLOCK_CAMERAS,
            LAYER_DEFLOCK_CLUSTERS,
            LAYER_DEFLOCK_CLUSTER_COUNT,
            LAYER_PLACE_PIN,
            LAYER_SAVED_PINS,
            LAYER_PUCK_ROUTE,
            UpcomingStreetCalloutLayer.LAYER_NEXT,
            UpcomingStreetCalloutLayer.LAYER_LATER,
        )

        // Shape of the puck overlays. The heading beam is drawn in ground meters so it rotates with the map.
        private const val ACCURACY_SEGMENTS = 48
        private const val HEADING_LENGTH_METERS = 26.0
        private const val HEADING_HALF_ANGLE_DEGREES = 32.0
        private const val HEADING_ARC_STEPS = 12

        private const val EMPTY_COLLECTION = "{\"type\":\"FeatureCollection\",\"features\":[]}"
    }
}
