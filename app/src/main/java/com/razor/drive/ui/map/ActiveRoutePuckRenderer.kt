package com.razor.drive.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Draws the active-route navigation puck: a near-black disc with a dark outer rim, a bold
 * saturated blue ring, and a crisp white directional arrow. The bitmap points north (up); the map
 * symbol layer rotates it with the smoothed route heading, so the arrow always faces the
 * direction of travel. The puck is centered on the glided point, so it sits directly on the
 * centerline of the active-route line.
 *
 * The free-drive marker uses the existing circle layer and is not drawn here. The active-route
 * marker is about 36 dp across, distinctly larger and bolder than the free-drive dot. Extra
 * transparent padding keeps the shadow and anti-aliased edge crisp without clipping.
 */
internal object ActiveRoutePuckRenderer {
    /** Square bitmap canvas size. Visible geometry stays well inside this padding. */
    const val ICON_SIZE_DP = PhoneNavCameraConfig.PUCK_ICON_SIZE_DP

    /** Outer edge of the dark rim. */
    const val OUTER_RADIUS_DP = PhoneNavCameraConfig.PUCK_OUTER_RADIUS_DP

    /** Outer edge of the bright saturated ring. */
    const val RING_RADIUS_DP = PhoneNavCameraConfig.PUCK_RING_RADIUS_DP

    /** Near-black inner disc, reaching the inside edge of the ring. */
    const val DISC_RADIUS_DP = PhoneNavCameraConfig.PUCK_DISC_RADIUS_DP

    private const val ARROW_TIP_DP = PhoneNavCameraConfig.PUCK_ARROW_TIP_DP
    private const val ARROW_SIDE_DP = PhoneNavCameraConfig.PUCK_ARROW_SIDE_DP
    private const val ARROW_BASE_DP = PhoneNavCameraConfig.PUCK_ARROW_BASE_DP
    private const val ARROW_NOTCH_DP = PhoneNavCameraConfig.PUCK_ARROW_NOTCH_DP
    private const val SHADOW_OFFSET_DP = PhoneNavCameraConfig.PUCK_SHADOW_OFFSET_DP
    private const val SHADOW_BLUR_DP = PhoneNavCameraConfig.PUCK_SHADOW_BLUR_DP

    private val DISC_COLOR = PhoneNavCameraConfig.PUCK_DISC_COLOR
    private val RIM_COLOR = PhoneNavCameraConfig.PUCK_RIM_COLOR
    private val RING_COLOR = PhoneNavCameraConfig.PUCK_RING_COLOR
    private val ARROW_COLOR = PhoneNavCameraConfig.PUCK_ARROW_COLOR

    private val cache = ConcurrentHashMap<String, Bitmap>()

    /** Stable image id for the active-route puck. */
    fun imageId(): String = "razor-route-puck"

    /** Draws and returns the active-route puck bitmap. */
    fun createPuck(context: Context): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density.takeIf { it > 0f } ?: 1f
        val key = "${metrics.densityDpi}"
        cache[key]?.let { return it }

        val sizePx = (ICON_SIZE_DP * density).roundToInt().coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            this.density = metrics.densityDpi
        }
        val canvas = Canvas(bitmap)
        val center = sizePx / 2f

        // Soft shadow under the puck. The bitmap padding leaves room for the blur on every side.
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x40000000
            maskFilter = BlurMaskFilter(SHADOW_BLUR_DP * density, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawCircle(
            center,
            center + SHADOW_OFFSET_DP * density,
            OUTER_RADIUS_DP * density,
            shadowPaint,
        )

        // Dark outer rim separates the puck from the route line, then the bright ring, then the
        // near-black disc on top leaving a clean saturated ring band.
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RIM_COLOR
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, OUTER_RADIUS_DP * density, rimPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RING_COLOR
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, RING_RADIUS_DP * density, ringPaint)

        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = DISC_COLOR
            style = Paint.Style.FILL
        }
        canvas.drawCircle(center, center, DISC_RADIUS_DP * density, discPaint)

        // Solid white directional arrowhead with a notched base, pointing north.
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ARROW_COLOR
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 0.4f * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val arrow = Path().apply {
            moveTo(center, center - ARROW_TIP_DP * density)
            lineTo(center + ARROW_SIDE_DP * density, center + ARROW_BASE_DP * density)
            lineTo(center, center + ARROW_NOTCH_DP * density)
            lineTo(center - ARROW_SIDE_DP * density, center + ARROW_BASE_DP * density)
            close()
        }
        canvas.drawPath(arrow, arrowPaint)

        cache[key] = bitmap
        return bitmap
    }
}
