package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.annotation.DrawableRes
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Draws a circular alert pin for one category: soft shadow, colored disc, white ring, and the white
 * vector glyph centered inside. Results are cached per display density, color, and glyph.
 */
internal object AlertPinRenderer {
    private const val PIN_SIZE_DP = 34f
    private const val GLYPH_SIZE_DP = 16f
    private const val RING_WIDTH_DP = 2f
    private const val SHADOW_OFFSET_DP = 1.5f
    private val cache = ConcurrentHashMap<String, Bitmap>()

    fun createPin(context: Context, @DrawableRes iconRes: Int, color: Int): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val key = "${metrics.densityDpi}:$color:$iconRes"
        cache[key]?.let { return it }

        val sizePx = (PIN_SIZE_DP * density).roundToInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            this.density = metrics.densityDpi
        }
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f
        val radius = (PIN_SIZE_DP / 2f - RING_WIDTH_DP / 2f - 2f) * density

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0x40000000
            maskFilter = BlurMaskFilter(2f * density, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawCircle(center, center + SHADOW_OFFSET_DP * density, radius, shadowPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, radius, fillPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = RING_WIDTH_DP * density
        }
        canvas.drawCircle(center, center, radius, ringPaint)

        val glyph = context.getDrawable(iconRes)
        if (glyph != null) {
            val glyphSize = (GLYPH_SIZE_DP * density).roundToInt()
            val left = (center - glyphSize / 2f).roundToInt()
            val top = (center - glyphSize / 2f).roundToInt()
            glyph.setBounds(left, top, left + glyphSize, top + glyphSize)
            glyph.draw(canvas)
        }
        cache[key] = bitmap
        return bitmap
    }
}
