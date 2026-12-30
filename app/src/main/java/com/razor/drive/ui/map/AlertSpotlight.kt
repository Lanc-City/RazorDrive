package com.razor.drive.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.dp

private val SPOTLIGHT_RADIUS = 180.dp
private val SPOTLIGHT_GLOW_RADIUS = 110.dp

/**
 * Soft spotlight for a tapped alert pin.
 *
 * Draws a translucent dim over the whole map with a clear radial opening centered on [position],
 * plus a faint halo just outside the opening. The opening keeps the selected pin and a nearby road
 * or route shield crisp, while the surrounding map fades back so they stand out. The overlay has no
 * pointer input, so the map stays interactive below it. Draw it above the map and below the screen
 * controls and cards, and pass null to hide it.
 */
@Composable
fun AlertSpotlightOverlay(
    position: Offset?,
    modifier: Modifier = Modifier,
) {
    if (position == null) return
    Canvas(modifier = modifier) {
        if (!position.x.isFinite() || !position.y.isFinite()) return@Canvas
        val radius = SPOTLIGHT_RADIUS.toPx()
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.34f to Color.Transparent,
                    0.44f to Color.White.copy(alpha = 0.06f),
                    0.58f to Color.Black.copy(alpha = 0.10f),
                    0.80f to Color.Black.copy(alpha = 0.26f),
                    1.00f to Color.Black.copy(alpha = 0.36f),
                ),
                center = position,
                radius = radius,
                tileMode = TileMode.Clamp,
            ),
            size = size,
        )
        val glowRadius = SPOTLIGHT_GLOW_RADIUS.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.56f to Color.Transparent,
                    0.80f to Color.White.copy(alpha = 0.09f),
                    1.00f to Color.Transparent,
                ),
                center = position,
                radius = glowRadius,
                tileMode = TileMode.Clamp,
            ),
            radius = glowRadius,
            center = position,
        )
    }
}
