package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.navigation.formatStreetName
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** One upcoming cross-street or maneuver callout bubble. */
data class UpcomingStreetCallout(
    val id: String,
    val text: String,
    val coordinate: GeoPoint,
    val isNext: Boolean,
)

/** Most callout bubbles shown at once. */
const val MAX_UPCOMING_STREET_CALLOUTS = 3

/** Minimum distance between two callout bubbles so they do not stack into clutter. */
const val MIN_UPCOMING_CALLOUT_SPACING_METERS = 45.0

/**
 * Picks the next 2-3 upcoming cross-streets/maneuvers after [stepIndex] on [steps]. The first
 * callout is the highlighted next turn. Repeated road names and steps closer than
 * [MIN_UPCOMING_CALLOUT_SPACING_METERS] are skipped so bubbles stay readable and do not overlap.
 */
fun upcomingStreetCallouts(
    steps: List<RouteStep>,
    stepIndex: Int,
    maxCount: Int = MAX_UPCOMING_STREET_CALLOUTS,
): List<UpcomingStreetCallout> {
    if (steps.isEmpty() || maxCount <= 0) return emptyList()
    val start = stepIndex.coerceIn(0, steps.lastIndex)
    val callouts = ArrayList<UpcomingStreetCallout>(maxCount)
    val seenRoads = HashSet<String>()
    for (index in start..steps.lastIndex) {
        val step = steps[index]
        if (step.icon == ManeuverIcon.ARRIVE) continue
        val text = formatStreetName(step.roadName)
        if (text.isBlank()) continue
        val key = text.lowercase(Locale.US)
        if (!seenRoads.add(key)) continue
        if (callouts.any { existing ->
                distanceMiles(existing.coordinate, step.location) * 1609.344 <
                    MIN_UPCOMING_CALLOUT_SPACING_METERS
            }
        ) {
            continue
        }
        callouts += UpcomingStreetCallout(
            id = "callout-$index-${step.id}",
            text = text,
            coordinate = step.location,
            isNext = callouts.isEmpty(),
        )
        if (callouts.size >= maxCount) break
    }
    return callouts
}

/**
 * MapLibre GeoJSON source and SymbolLayer callout bubbles for upcoming streets. The highlighted
 * next-turn bubble uses its own always-visible layer above the follow-up bubbles; follow-up
 * bubbles allow placement collision checks so MapLibre hides any that would overlap clutter.
 */
internal object UpcomingStreetCalloutLayer {
    const val SOURCE_LATER = "razor-upcoming-callouts-source"
    const val SOURCE_NEXT = "razor-upcoming-callouts-next-source"
    const val LAYER_LATER = "razor-upcoming-callouts-layer"
    const val LAYER_NEXT = "razor-upcoming-callouts-next-layer"

    val OVERLAY_LAYERS = setOf(LAYER_LATER, LAYER_NEXT)

    private const val PROP_IMAGE = "calloutImage"
    private const val EMPTY_COLLECTION = "{\"type\":\"FeatureCollection\",\"features\":[]}"

    // Layers that must stay above the callout bubbles. The callout layers are inserted below the
    // first one present, so alerts, pins, and the puck keep priority.
    private val ABOVE_ANCHORS = listOf(
        "razor-alert-markers",
        "razor-deflock-camera-markers",
        "razor-place-pin-layer",
        "razor-saved-pins-layer",
        "razor-location-route-puck-layer",
        "razor-location-dot-circle",
    )

    /** Updates the callout sources and layers. Returns true when a layer was added to [style]. */
    fun render(style: Style, context: Context, callouts: List<UpcomingStreetCallout>): Boolean {
        val next = callouts.firstOrNull { it.isNext }
        val later = callouts.filter { !it.isNext }
        var added = updateSource(style, SOURCE_NEXT, context, listOfNotNull(next))
        if (added) added = true
        if (updateLayer(style, LAYER_NEXT, SOURCE_NEXT, next != null, allowOverlap = true)) added = true
        if (updateSource(style, SOURCE_LATER, context, later)) added = true
        if (updateLayer(style, LAYER_LATER, SOURCE_LATER, later.isNotEmpty(), allowOverlap = false)) added = true
        return added
    }

    private fun updateSource(
        style: Style,
        sourceId: String,
        context: Context,
        callouts: List<UpcomingStreetCallout>,
    ): Boolean {
        val features = callouts.map { callout ->
            val imageId = UpcomingStreetCalloutRenderer.imageId(callout.text, callout.isNext)
            if (style.getImage(imageId) == null) {
                style.addImage(
                    imageId,
                    UpcomingStreetCalloutRenderer.createBubble(context, callout.text, callout.isNext),
                    false,
                )
            }
            Feature.fromGeometry(
                Point.fromLngLat(callout.coordinate.longitude, callout.coordinate.latitude),
            ).apply { addStringProperty(PROP_IMAGE, imageId) }
        }
        val geoJson = if (features.isEmpty()) {
            EMPTY_COLLECTION
        } else {
            FeatureCollection.fromFeatures(features).toJson()
        }
        val source = style.getSourceAs<GeoJsonSource>(sourceId)
        if (source == null) {
            if (features.isEmpty()) return false
            style.addSource(GeoJsonSource(sourceId, geoJson))
        } else {
            source.setGeoJson(geoJson)
        }
        return false
    }

    private fun updateLayer(
        style: Style,
        layerId: String,
        sourceId: String,
        visible: Boolean,
        allowOverlap: Boolean,
    ): Boolean {
        val existing = style.getLayer(layerId)
        if (existing != null) {
            existing.setProperties(PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE))
            return false
        }
        if (!visible) return false
        val layer = SymbolLayer(layerId, sourceId).withProperties(
            PropertyFactory.iconImage(Expression.get(PROP_IMAGE)),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(allowOverlap),
            PropertyFactory.iconIgnorePlacement(allowOverlap),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        )
        val anchor = ABOVE_ANCHORS.firstOrNull { style.getLayer(it) != null }
        if (anchor != null) {
            style.addLayerBelow(layer, anchor)
        } else {
            style.addLayer(layer)
        }
        return true
    }
}

/** Draws compact rounded callout bubbles with a small pointer tail. */
internal object UpcomingStreetCalloutRenderer {
    private const val PADDING_HORIZONTAL_DP = 10f
    private const val PADDING_VERTICAL_DP = 6f
    private const val TEXT_SIZE_DP = 12.5f
    private const val BORDER_WIDTH_DP = 1.25f
    private const val TAIL_WIDTH_DP = 9f
    private const val TAIL_HEIGHT_DP = 6f
    private const val SHADOW_OFFSET_DP = 1.5f
    private const val MIN_WIDTH_DP = 42f

    private const val NEXT_FILL = 0xFF20A4EE.toInt()
    private const val NEXT_BORDER = 0xFFFFFFFF.toInt()
    private const val LATER_FILL = 0xF218232F.toInt()
    private const val LATER_BORDER = 0x99FFFFFF.toInt()
    private const val TEXT_COLOR = 0xFFFFFFFF.toInt()

    fun imageId(text: String, isNext: Boolean): String =
        "razor-upcoming-callout-${if (isNext) "next" else "later"}-${text.hashCode()}"

    fun createBubble(context: Context, text: String, isNext: Boolean): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_COLOR
            textSize = TEXT_SIZE_DP * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val textMetrics = textPaint.fontMetrics
        val textHeight = textMetrics.descent - textMetrics.ascent
        val border = BORDER_WIDTH_DP * density
        val padH = PADDING_HORIZONTAL_DP * density
        val padV = PADDING_VERTICAL_DP * density
        val tailHeight = TAIL_HEIGHT_DP * density
        val contentWidth = textPaint.measureText(text)
        val width = ceil(maxOf(contentWidth + padH * 2 + border * 2, MIN_WIDTH_DP * density))
            .toInt().coerceAtLeast(1)
        val bubbleHeight = ceil(textHeight + padV * 2 + border * 2).toInt().coerceAtLeast(1)
        val height = (bubbleHeight + tailHeight + SHADOW_OFFSET_DP * density).roundToInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            this.density = metrics.densityDpi
        }
        val canvas = Canvas(bitmap)
        val radius = bubbleHeight / 2f
        val tailHalf = TAIL_WIDTH_DP * density / 2f
        val rect = RectF(border, border, width - border, bubbleHeight - border)
        val tailTipY = bubbleHeight + tailHeight - border
        val bubble = Path().apply {
            addRoundRect(rect, radius, radius, Path.Direction.CW)
        }
        val tail = Path().apply {
            moveTo(width / 2f - tailHalf, bubbleHeight - border - 1f)
            lineTo(width / 2f, tailTipY)
            lineTo(width / 2f + tailHalf, bubbleHeight - border - 1f)
            close()
        }
        bubble.op(tail, Path.Op.UNION)

        val shadowOffset = SHADOW_OFFSET_DP * density
        canvas.save()
        canvas.translate(0f, shadowOffset)
        canvas.drawPath(bubble, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44000000 })
        canvas.restore()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isNext) NEXT_FILL else LATER_FILL
            style = Paint.Style.FILL
        }
        canvas.drawPath(bubble, fillPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isNext) NEXT_BORDER else LATER_BORDER
            style = Paint.Style.STROKE
            strokeWidth = border
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(bubble, borderPaint)

        val textLeft = (width - contentWidth) / 2f
        val baseline = (bubbleHeight - textHeight) / 2f - textMetrics.ascent
        canvas.drawText(text, textLeft, baseline, textPaint)
        return bitmap
    }
}
