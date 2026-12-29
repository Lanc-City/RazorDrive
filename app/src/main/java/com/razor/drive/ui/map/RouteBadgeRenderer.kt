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
 * Draws the rounded duration and distance bubbles that sit on the routes of the preview.
 *
 * The selected route gets the prominent bubble in the route color with the theme's on-primary
 * text. Other routes get a quieter bubble in the surface color. When [RouteBadge.best] is true,
 * the second line ends with [bestLabel], the localized "Best" tag.
 */
internal object RouteBadgeRenderer {

    private const val PADDING_HORIZONTAL_DP = 12f
    private const val PADDING_VERTICAL_DP = 7f
    private const val DURATION_TEXT_DP = 15f
    private const val DETAIL_TEXT_DP = 11.5f
    private const val LINE_GAP_DP = 1f
    private const val BORDER_WIDTH_DP = 1.5f
    private const val SHADOW_OFFSET_DP = 1.5f

    /** Stable image id for [badge] and [palette]. Equal text and colors share one image. */
    fun imageId(badge: RouteBadge, palette: RouteOverlayPalette): String {
        val style = if (badge.selected) "selected" else "other"
        val colors = "${palette.selectedRouteColor}:${palette.badgeTextColor}:" +
            "${palette.alternativeBadgeColor}:${palette.alternativeBadgeTextColor}:" +
            "${palette.alternativeRouteColor}"
        return "razor-route-badge-${badge.routeId}-$style-${badge.best}-" +
            "${badge.durationText.hashCode()}-${badge.distanceText.hashCode()}-${colors.hashCode()}"
    }

    /** Draws the bubble for [badge] and returns its bitmap. */
    fun createBadge(
        context: Context,
        badge: RouteBadge,
        palette: RouteOverlayPalette,
        bestLabel: String,
    ): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val textColor = if (badge.selected) palette.badgeTextColor else palette.alternativeBadgeTextColor
        val durationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = DURATION_TEXT_DP * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            alpha = if (badge.selected) 235 else 210
            textSize = DETAIL_TEXT_DP * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
        }

        val detailText = if (badge.best) "${badge.distanceText} · $bestLabel" else badge.distanceText
        val fill = if (badge.selected) palette.selectedRouteColor else palette.alternativeBadgeColor
        val border = if (badge.selected) palette.badgeTextColor else palette.alternativeRouteColor

        val padH = PADDING_HORIZONTAL_DP * density
        val padV = PADDING_VERTICAL_DP * density
        val gap = LINE_GAP_DP * density
        val borderWidth = BORDER_WIDTH_DP * density
        val durationMetrics = durationPaint.fontMetrics
        val detailMetrics = detailPaint.fontMetrics
        val durationHeight = durationMetrics.descent - durationMetrics.ascent
        val detailHeight = detailMetrics.descent - detailMetrics.ascent
        val contentWidth = max(durationPaint.measureText(badge.durationText), detailPaint.measureText(detailText))

        val width = ceil(contentWidth + padH * 2 + borderWidth * 2 + 2f).toInt().coerceAtLeast(1)
        val height = ceil(durationHeight + gap + detailHeight + padV * 2 + borderWidth * 2 + 2f).toInt().coerceAtLeast(1)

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
        }
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = border
            style = Paint.Style.STROKE
            strokeWidth = borderWidth
            alpha = if (badge.selected) 255 else 150
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val textLeft = borderWidth + padH
        val top = borderWidth + padV
        canvas.drawText(badge.durationText, textLeft, top - durationMetrics.ascent, durationPaint)
        canvas.drawText(detailText, textLeft, top + durationHeight + gap - detailMetrics.ascent, detailPaint)
        return bitmap
    }
}
