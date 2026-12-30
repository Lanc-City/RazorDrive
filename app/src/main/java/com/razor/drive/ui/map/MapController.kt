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
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficFlow
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.destinationPoint
import com.razor.drive.model.slowTrafficSegments
import com.razor.drive.model.trimmedRouteGeometry
import java.util.Locale
import kotlin.math.roundToInt
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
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
    private var styleRequestId: Long = 0L
    private var buildings3D: Boolean = true
    private var routeOverlay: RouteOverlayState? = null
    private var placePin: PlacePinState? = null
    private var alertOverlay: AlertOverlayState? = null
    private var locationPuck: LocationPuckState? = null

    private val mapClickListener = MapLibreMap.OnMapClickListener { latLng -> onMapClick(latLng) }

    /** Called on the main thread when the user taps an alert pin or a jam line. */
    var onAlertTapped: ((AlertTap) -> Unit)? = null

    /** Called on the main thread with the camera id when the user taps a DeFlock camera pin. */
    var onCameraTapped: ((String) -> Unit)? = null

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
        buildings3D = showBuildings3D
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
     * Draws the destination [pin] above the route overlay, or clears it when null. Shown while the
     * place details sheet is open; the pin is drawn again whenever the style reloads.
     */
    fun setPlacePin(pin: PlacePinState?) {
        placePin = pin
        val style = loadedStyle ?: return
        renderPlacePin(style, pin)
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
     * Shows or updates the user-location puck: accuracy circle, heading beam, and position dot.
     * Pass null to hide it. Puck layers stay above the route overlay and are restored on style reload.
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
        style.getLayer(LAYER_BUILDINGS_3D)?.setProperties(
            PropertyFactory.visibility(if (enabled) Property.VISIBLE else Property.NONE),
        )
        style.getLayer(LAYER_BUILDINGS_2D)?.setProperties(
            PropertyFactory.visibility(if (enabled) Property.NONE else Property.VISIBLE),
        )
    }

    // --- Route overlay ---

    private fun renderRouteOverlay(style: Style, overlay: RouteOverlayState?) {
        removeRouteOverlay(style)
        badgeImageIds.clear()
        if (overlay != null) addRouteOverlay(style, overlay)
        // Route layers were just added on top; bring alerts, the place pin, and the puck back above.
        raiseAlertLayers(style)
        renderPlacePin(style, placePin)
        raisePuck(style)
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
            trimmedRouteGeometry(selected, trim)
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
        style.addSource(GeoJsonSource(SOURCE_DESTINATION, pointFeature(preview.destination.coordinate)))

        // Draw alternatives first, then the selected route on top, then the endpoint markers.
        // Slow traffic sits directly on its route line so free flow keeps the normal route color.
        if (alternatives.isNotEmpty()) {
            addLineLayer(style, LAYER_ALTERNATIVE_CASING, SOURCE_ALTERNATIVES, palette.casingColor, width = 8f, opacity = 0.85f)
            addLineLayer(style, LAYER_ALTERNATIVE_LINE, SOURCE_ALTERNATIVES, palette.alternativeRouteColor, width = 4.5f, opacity = 0.85f)
        }
        if (alternativeTraffic != null) {
            addTrafficLayer(style, LAYER_ALTERNATIVE_TRAFFIC, SOURCE_ALTERNATIVE_TRAFFIC, width = 4.2f, opacity = 0.9f)
        }
        addLineLayer(style, LAYER_SELECTED_CASING, SOURCE_SELECTED, palette.casingColor, width = 12f, opacity = 0.95f)
        addLineLayer(style, LAYER_SELECTED_LINE, SOURCE_SELECTED, palette.selectedRouteColor, width = 7.5f, opacity = 1f)
        if (selectedTraffic != null) {
            addTrafficLayer(style, LAYER_SELECTED_TRAFFIC, SOURCE_SELECTED_TRAFFIC, width = 7.5f, opacity = 1f)
        }

        style.addLayer(
            CircleLayer(LAYER_DESTINATION, SOURCE_DESTINATION).apply {
                setProperties(
                    PropertyFactory.circleRadius(8.5f),
                    PropertyFactory.circleColor(palette.destinationColor),
                    PropertyFactory.circleStrokeColor(palette.markerStrokeColor),
                    PropertyFactory.circleStrokeWidth(3f),
                )
            },
        )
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
        style.addLayer(layer)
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
        style.addLayer(layer)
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
            trimmedRouteGeometry(selected, trim)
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
     * Resolves a tap on the live report overlay. DeFlock camera pins win over alert pins, and alert
     * pins win over jam lines. Returns true when a pin or jam line was hit, so the same tap does not
     * start any other map action.
     */
    private fun onMapClick(latLng: LatLng): Boolean {
        if (loadedStyle == null) return false
        val point = map.projection.toScreenLocation(latLng)
        val cameraCallback = onCameraTapped
        if (cameraCallback != null) {
            val cameraId = queryCameraTap(point)
            if (cameraId != null) {
                cameraCallback(cameraId)
                return true
            }
        }
        val alertCallback = onAlertTapped
        if (alertCallback != null) {
            val hit = queryAlertTap(point, LAYER_ALERTS, PIN_TAP_PADDING_DP)
                ?: queryAlertTap(point, LAYER_JAM_LINES, JAM_TAP_PADDING_DP)
            if (hit != null) {
                alertCallback(hit)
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
        return false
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
            return
        }
        val wazeVisible = overlay.liveWazeReportsEnabled
        val markers = if (wazeVisible) overlay.alerts.filter { it.category in markerAlertCategories } else emptyList()
        val showJams = wazeVisible && overlay.trafficJamsEnabled
        val jams = if (showJams) overlay.trafficJams else emptyList()
        if (markers.isNotEmpty()) ensureAlertIcons(style)

        var layerAdded = updateJamLayer(style, jams, visible = showJams)
        if (updateAlertMarkerLayer(style, markers)) layerAdded = true
        if (updateCameraMarkerLayer(style, overlay.cameras)) layerAdded = true
        // Newly added layers can land above the puck; put the puck back on top when that happens.
        if (layerAdded) raisePuck(style)
    }

    /** Registers every category pin bitmap on [style]. MapLibre drops images when the style changes. */
    private fun ensureAlertIcons(style: Style) {
        for (category in markerAlertCategories) {
            val iconId = alertIconId(category)
            if (style.getImage(iconId) != null) continue
            val bitmap = AlertPinRenderer.createPin(context, alertPinIconRes(category), alertPinColor(category))
            style.addImage(iconId, bitmap, false)
        }
        if (style.getImage(DEFLOCK_ICON_ID) == null) {
            val bitmap = AlertPinRenderer.createPin(context, deFlockPinIconRes(), deFlockPinColor)
            style.addImage(DEFLOCK_ICON_ID, bitmap, false)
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

    /** Creates or updates the alert pin source and symbol layer. Returns true when a layer was added. */
    private fun updateAlertMarkerLayer(style: Style, markers: List<RoadAlert>): Boolean {
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_ALERTS)
        if (source == null) {
            if (markers.isEmpty()) return false
            style.addSource(GeoJsonSource(SOURCE_ALERTS, alertFeatureCollection(markers)))
        } else {
            source.setGeoJson(if (markers.isEmpty()) EMPTY_COLLECTION else alertFeatureCollection(markers))
        }
        val existingLayer = style.getLayer(LAYER_ALERTS)
        if (existingLayer != null) {
            existingLayer.setProperties(
                PropertyFactory.visibility(if (markers.isEmpty()) Property.NONE else Property.VISIBLE),
            )
            return false
        }
        if (markers.isEmpty()) return false
        val iconExpression = Expression.match(
            Expression.get(PROP_CATEGORY),
            Expression.literal(alertIconId(RoadAlertCategory.HAZARD)),
            Expression.stop(RoadAlertCategory.POLICE.name, alertIconId(RoadAlertCategory.POLICE)),
            Expression.stop(RoadAlertCategory.SPEED_CAMERA.name, alertIconId(RoadAlertCategory.SPEED_CAMERA)),
            Expression.stop(RoadAlertCategory.CRASH.name, alertIconId(RoadAlertCategory.CRASH)),
            Expression.stop(RoadAlertCategory.HAZARD.name, alertIconId(RoadAlertCategory.HAZARD)),
            Expression.stop(RoadAlertCategory.ROADWORKS.name, alertIconId(RoadAlertCategory.ROADWORKS)),
            Expression.stop(RoadAlertCategory.CLOSURE.name, alertIconId(RoadAlertCategory.CLOSURE)),
        )
        val symbols = SymbolLayer(LAYER_ALERTS, SOURCE_ALERTS).withProperties(
            PropertyFactory.iconImage(iconExpression),
            PropertyFactory.iconSize(1f),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
        style.addLayer(symbols)
        return true
    }

    /** Creates or updates the DeFlock camera source and symbol layer. Returns true when a layer was added. */
    private fun updateCameraMarkerLayer(style: Style, cameras: List<DeFlockCamera>): Boolean {
        val source = style.getSourceAs<GeoJsonSource>(SOURCE_DEFLOCK_CAMERAS)
        if (source == null) {
            if (cameras.isEmpty()) return false
            style.addSource(GeoJsonSource(SOURCE_DEFLOCK_CAMERAS, cameraFeatureCollection(cameras)))
        } else {
            source.setGeoJson(if (cameras.isEmpty()) EMPTY_COLLECTION else cameraFeatureCollection(cameras))
        }
        val existingLayer = style.getLayer(LAYER_DEFLOCK_CAMERAS)
        if (existingLayer != null) {
            existingLayer.setProperties(
                PropertyFactory.visibility(if (cameras.isEmpty()) Property.NONE else Property.VISIBLE),
            )
            return false
        }
        if (cameras.isEmpty()) return false
        val cameraSymbols = SymbolLayer(LAYER_DEFLOCK_CAMERAS, SOURCE_DEFLOCK_CAMERAS).withProperties(
            PropertyFactory.iconImage(DEFLOCK_ICON_ID),
            PropertyFactory.iconSize(1f),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
        style.addLayer(cameraSymbols)
        return true
    }

    /**
     * Removes the alert layers and adds them again above the current route overlay using the
     * existing sources: jam lines below the route lines, alert pins and camera pins above them.
     * Called when the route overlay changes, not on every poll.
     */
    private fun raiseAlertLayers(style: Style) {
        val overlay = alertOverlay ?: return
        if (style.getLayer(LAYER_ALERTS) == null &&
            style.getLayer(LAYER_JAM_LINES) == null &&
            style.getLayer(LAYER_DEFLOCK_CAMERAS) == null
        ) {
            return
        }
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

    private fun alertFeatureCollection(alerts: List<RoadAlert>): String =
        FeatureCollection.fromFeatures(
            alerts.map { alert ->
                Feature.fromGeometry(Point.fromLngLat(alert.location.longitude, alert.location.latitude)).apply {
                    addStringProperty(PROP_CATEGORY, alert.category.name)
                    addStringProperty(PROP_ID, alert.id)
                }
            },
        ).toJson()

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
    }

    private fun updatePuckSources(style: Style, puck: LocationPuckState) {
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_ACCURACY)?.setGeoJson(accuracyCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_HEADING)?.setGeoJson(headingCollection(puck))
        style.getSourceAs<GeoJsonSource>(SOURCE_PUCK_DOT)?.setGeoJson(dotCollection(puck))
    }

    private fun removePuckLayers(style: Style) {
        PUCK_LAYERS.forEach { layerId -> if (style.getLayer(layerId) != null) style.removeLayer(layerId) }
    }

    private fun removeLocationPuck(style: Style) {
        removePuckLayers(style)
        PUCK_SOURCES.forEach { sourceId -> if (style.getSource(sourceId) != null) style.removeSource(sourceId) }
    }

    private fun dotCollection(puck: LocationPuckState): String {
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

    private fun polygonOf(ring: List<GeoPoint>): Polygon =
        Polygon.fromLngLats(listOf(ring.map { point -> Point.fromLngLat(point.longitude, point.latitude) }))

    companion object {
        /** Fill-extrusion building layer present in every bundled style. */
        const val LAYER_BUILDINGS_3D = "building-3d"

        /** Flat building layer present in every bundled style. */
        const val LAYER_BUILDINGS_2D = "building-2d"

        private const val MIN_ZOOM = 2.0
        private const val MAX_ZOOM = 20.0

        // Route overlay sources and layers. Layers are listed bottom to top.
        private const val SOURCE_ALTERNATIVES = "razor-route-alternatives"
        private const val SOURCE_SELECTED = "razor-route-selected"
        private const val SOURCE_ORIGIN = "razor-route-origin"
        private const val SOURCE_DESTINATION = "razor-route-destination"
        private const val SOURCE_ROUTE_BADGES = "razor-route-badges"
        private const val SOURCE_SELECTED_TRAFFIC = "razor-route-selected-traffic"
        private const val SOURCE_ALTERNATIVE_TRAFFIC = "razor-route-alternative-traffic"
        private const val LAYER_ALTERNATIVE_CASING = "razor-route-alternative-casing"
        private const val LAYER_ALTERNATIVE_LINE = "razor-route-alternative-line"
        private const val LAYER_ALTERNATIVE_TRAFFIC = "razor-route-alternative-traffic-line"
        private const val LAYER_SELECTED_CASING = "razor-route-selected-casing"
        private const val LAYER_SELECTED_LINE = "razor-route-selected-line"
        private const val LAYER_SELECTED_TRAFFIC = "razor-route-selected-traffic-line"
        private const val LAYER_ORIGIN = "razor-route-origin-marker"
        private const val LAYER_DESTINATION = "razor-route-destination-marker"
        private const val LAYER_ROUTE_BADGES = "razor-route-badges-layer"
        private const val SOURCE_PLACE_PIN = "razor-place-pin-source"
        private const val LAYER_PLACE_PIN = "razor-place-pin-layer"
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
        private const val SOURCE_JAM_LINES = "razor-alert-jams"
        private const val SOURCE_ALERTS = "razor-alerts"
        private const val LAYER_JAM_LINES = "razor-alert-jam-lines"
        private const val LAYER_ALERTS = "razor-alert-markers"
        private const val SOURCE_DEFLOCK_CAMERAS = "razor-deflock-cameras"
        private const val LAYER_DEFLOCK_CAMERAS = "razor-deflock-camera-markers"
        private const val DEFLOCK_ICON_ID = "razor-deflock-pin"
        private const val TAG = "MapController"

        // Layers that must stay above traffic jam lines. The jam layer is inserted below the first
        // one present, so jam lines never cover alert pins.
        private val JAM_BELOW_ANCHORS = listOf(
            LAYER_SELECTED_CASING,
            LAYER_ALTERNATIVE_CASING,
            LAYER_ALERTS,
            LAYER_DEFLOCK_CAMERAS,
        )

        // Extra screen padding around a tap so pins and thick jam lines are easy to hit.
        private const val PIN_TAP_PADDING_DP = 8f
        private const val JAM_TAP_PADDING_DP = 14f
        private val ALERT_LAYERS = listOf(LAYER_JAM_LINES, LAYER_ALERTS, LAYER_DEFLOCK_CAMERAS)
        private val ALERT_SOURCES = listOf(SOURCE_JAM_LINES, SOURCE_ALERTS, SOURCE_DEFLOCK_CAMERAS)

        // User-location puck sources and layers. Layers are listed bottom to top.
        private const val SOURCE_PUCK_ACCURACY = "razor-location-accuracy"
        private const val SOURCE_PUCK_HEADING = "razor-location-heading"
        private const val SOURCE_PUCK_DOT = "razor-location-dot"
        private const val LAYER_PUCK_ACCURACY = "razor-location-accuracy-fill"
        private const val LAYER_PUCK_HEADING = "razor-location-heading-fill"
        private const val LAYER_PUCK_DOT = "razor-location-dot-circle"

        private val PUCK_LAYERS = listOf(LAYER_PUCK_ACCURACY, LAYER_PUCK_HEADING, LAYER_PUCK_DOT)
        private val PUCK_SOURCES = listOf(SOURCE_PUCK_ACCURACY, SOURCE_PUCK_HEADING, SOURCE_PUCK_DOT)

        // Shape of the puck overlays. The heading beam is drawn in ground meters so it rotates with the map.
        private const val ACCURACY_SEGMENTS = 48
        private const val HEADING_LENGTH_METERS = 26.0
        private const val HEADING_HALF_ANGLE_DEGREES = 32.0
        private const val HEADING_ARC_STEPS = 12

        private const val EMPTY_COLLECTION = "{\"type\":\"FeatureCollection\",\"features\":[]}"
    }
}
