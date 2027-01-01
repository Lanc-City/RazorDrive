package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.razor.drive.model.PlaceShortcut
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Draws the saved Home and Work pins: a colored teardrop with a white outline and the white house
 * or briefcase glyph from the matching shortcut button, so the map pin and the shortcut button
 * share the same icon. Bitmaps are cached per display density and shortcut.
 */
internal object SavedPlacePinRenderer {
    private const val PIN_WIDTH_DP = 40f
    private const val PIN_HEIGHT_DP = 52f
    private const val HEAD_RADIUS_DP = 15f
    private const val STROKE_WIDTH_DP = 2.5f
    private const val GLYPH_SIZE_DP = 18f
    private const val SHADOW_OFFSET_DP = 2f
    private val cache = ConcurrentHashMap<String, Bitmap>()

    /** Stable image id for [shortcut]'s pin; the glyph resource is part of the id. */
    fun imageId(shortcut: PlaceShortcut): String =
        "razor-saved-pin-${shortcut.name.lowercase(Locale.ROOT)}-${shortcut.iconRes}"

    /** Pin fill color, distinct for Home and Work in addition to the glyph. */
    fun color(shortcut: PlaceShortcut): Int = when (shortcut) {
        PlaceShortcut.HOME -> 0xFF2E7D32.toInt()
        PlaceShortcut.WORK -> 0xFF1565C0.toInt()
    }

    /** Draws the saved-place pin for [shortcut] and returns its bitmap. */
    fun createPin(context: Context, shortcut: PlaceShortcut): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val key = "${metrics.densityDpi}:${shortcut.name}"
        cache[key]?.let { return it }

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
            color = color(shortcut)
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, fillPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = STROKE_WIDTH_DP * density
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(pinPath, strokePaint)

        val glyph = context.getDrawable(shortcut.iconRes)
        if (glyph != null) {
            val glyphSize = (GLYPH_SIZE_DP * density).roundToInt()
            val left = (cx - glyphSize / 2f).roundToInt()
            val top = (cy - glyphSize / 2f).roundToInt()
            glyph.setBounds(left, top, left + glyphSize, top + glyphSize)
            glyph.draw(canvas)
        }
        cache[key] = bitmap
        return bitmap
    }
}
