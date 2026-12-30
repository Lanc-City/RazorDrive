package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max

/**
 * Draws the rounded duration callout pills that sit on the routes of the preview.
 *
 * The callout shows `13 min • Best` for the fastest route and just the duration for the others.
 * The selected route gets the prominent pill in the route color with the theme's on-primary
 * text. The other routes get a quieter, dimmed pill in the surface color.
 */
internal object RouteBadgeRenderer {

    private const val PADDING_HORIZONTAL_DP = 12f
    private const val PADDING_VERTICAL_DP = 7f
    private const val LABEL_TEXT_DP = 14.5f
    private const val BORDER_WIDTH_DP = 1.5f
    private const val SHADOW_OFFSET_DP = 1.5f

    /** Stable image id for [badge] and [palette]. Equal text and colors share one image. */
    fun imageId(badge: RouteBadge, palette: RouteOverlayPalette): String {
        val style = if (badge.selected) "selected" else "other"
        val colors = "${palette.selectedRouteColor}:${palette.badgeTextColor}:" +
            "${palette.alternativeBadgeColor}:${palette.alternativeBadgeTextColor}:" +
            "${palette.alternativeRouteColor}"
        return "razor-route-badge-${badge.routeId}-$style-${badge.best}-" +
            "${badge.durationText.hashCode()}-${colors.hashCode()}"
    }

    /** Draws the pill for [badge] and returns its bitmap. */
    fun createBadge(
        context: Context,
        badge: RouteBadge,
        palette: RouteOverlayPalette,
        bestLabel: String,
    ): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val textColor = if (badge.selected) palette.badgeTextColor else palette.alternativeBadgeTextColor
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = LABEL_TEXT_DP * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val label = if (badge.best) "${badge.durationText} • $bestLabel" else badge.durationText
        val fill = if (badge.selected) palette.selectedRouteColor else palette.alternativeBadgeColor
        val border = if (badge.selected) palette.badgeTextColor else palette.alternativeRouteColor

        val padH = PADDING_HORIZONTAL_DP * density
        val padV = PADDING_VERTICAL_DP * density
        val borderWidth = BORDER_WIDTH_DP * density
        val textMetrics = labelPaint.fontMetrics
        val textHeight = textMetrics.descent - textMetrics.ascent
        val contentWidth = labelPaint.measureText(label)

        val width = ceil(contentWidth + padH * 2 + borderWidth * 2 + 2f).toInt().coerceAtLeast(1)
        val height = ceil(textHeight + padV * 2 + borderWidth * 2 + 2f).toInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            this.density = metrics.densityDpi
        }
        val canvas = Canvas(bitmap)
        val radius = height / 2f
        val rect = RectF(borderWidth, borderWidth, width - borderWidth, height - borderWidth)

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
        val shadowOffset = SHADOW_OFFSET_DP * density
        canvas.drawRoundRect(
            RectF(rect.left, rect.top + shadowOffset, rect.right, rect.bottom + shadowOffset),
            radius,
            radius,
            shadowPaint,
        )

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fill
            style = Paint.Style.FILL
            alpha = if (badge.selected) 255 else 235
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = border
            style = Paint.Style.STROKE
            strokeWidth = borderWidth
            alpha = if (badge.selected) 255 else 140
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val textLeft = borderWidth + padH
        val top = borderWidth + padV
        canvas.drawText(label, textLeft, top - textMetrics.ascent, labelPaint)
        return bitmap
    }
}
