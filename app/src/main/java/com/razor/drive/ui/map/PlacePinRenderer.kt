package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Draws the destination pin that marks the selected place on the map before routes are requested.
 * The pin is a colored teardrop with a light outline, an inner dot, a soft shadow, and its tip at
 * the bottom center, so it points at the place coordinate when the map layer anchors it at bottom.
 */
internal object PlacePinRenderer {
    private const val PIN_WIDTH_DP = 40f
    private const val PIN_HEIGHT_DP = 52f
    private const val HEAD_RADIUS_DP = 15f
    private const val STROKE_WIDTH_DP = 2.5f
    private const val INNER_RADIUS_DP = 5.5f
    private const val SHADOW_OFFSET_DP = 2f

    /** Stable image id for [pin]; the accent color is part of the id so theme changes redraw it. */
    fun imageId(pin: PlacePinState): String = "razor-place-pin-${pin.palette.destinationColor}"

    /** Draws the destination pin for [pin] and returns its bitmap. */
    fun createPin(context: Context, pin: PlacePinState): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val width = (PIN_WIDTH_DP * density).roundToInt().coerceAtLeast(1)
        val height = (PIN_HEIGHT_DP * density).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            this.density = metrics.densityDpi
        }
        val canvas = Canvas(bitmap)
        val cx = width / 2f
        val radius = HEAD_RADIUS_DP * density
        val cy = radius + 3f * density
        val tipY = height - 3f * density
        val halfStem = radius * 0.72f

        val pinPath = Path().apply {
            addCircle(cx, cy, radius, Path.Direction.CW)
        }
        val stemPath = Path().apply {
            moveTo(cx - halfStem, cy + radius * 0.68f)
            lineTo(cx, tipY)
            lineTo(cx + halfStem, cy + radius * 0.68f)
            close()
        }
        pinPath.op(stemPath, Path.Op.UNION)

        val shadowOffset = SHADOW_OFFSET_DP * density
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40000000 }
        val shadowBounds = RectF(
            cx - radius * 0.55f,
            tipY - 2f * density + shadowOffset,
            cx + radius * 0.55f,
            tipY + 3f * density + shadowOffset,
        )
        canvas.drawOval(shadowBounds, shadowPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pin.palette.destinationColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, fillPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pin.palette.markerStrokeColor
            style = Paint.Style.STROKE
            strokeWidth = STROKE_WIDTH_DP * density
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(pinPath, strokePaint)

        val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pin.palette.markerStrokeColor
            style = Paint.Style.FILL
        }
        val innerRadius = INNER_RADIUS_DP * density
        canvas.drawCircle(cx, cy, innerRadius, innerPaint)
        return bitmap
    }
}
