package com.razor.drive.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Gap between the puck and the top of the pill. */
private val PILL_GAP_DP = 10.dp

/** Minimum distance the pill keeps from every screen edge. */
private val PILL_EDGE_MARGIN_DP = 8.dp

/** Time a new street name must stay unchanged before the pill switches to it. */
private const val STREET_CHANGE_HOLD_MILLIS = 700L

/** Time the pill keeps the last street name while the new value is briefly empty. */
private const val STREET_BLANK_GRACE_MILLIS = 1_200L

/**
 * Minimum camera zoom at which the local current-street pill shows. Free driving and active
 * navigation use zooms from 16.5 upward, and the default browsing view is 15.5, so 14.5 hides the
 * pill on zoomed-out overview maps while keeping it at street level.
 */
const val STREET_LEVEL_MIN_ZOOM = 14.5f

/** Top-left placement of the current-street pill in pixels. */
data class StreetPillPlacement(val x: Int, val y: Int)

/**
 * Places the pill directly below [puck] in pixels and clamps it inside the viewport. Returns null
 * when the puck is off-screen or the viewport is not usable, so the pill hides cleanly instead
 * of sticking to an edge without its puck.
 */
fun placeStreetPillBelowPuck(
    puck: Offset?,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    pillWidthPx: Int,
    pillHeightPx: Int,
    gapPx: Float,
    edgeMarginPx: Float,
    puckRadiusPx: Float = 0f,
): StreetPillPlacement? {
    if (puck == null || !puck.x.isFinite() || !puck.y.isFinite()) return null
    if (viewportWidthPx <= 0 || viewportHeightPx <= 0 || pillWidthPx <= 0 || pillHeightPx <= 0) return null
    if (puck.x < 0f || puck.x > viewportWidthPx.toFloat() ||
        puck.y < 0f || puck.y > viewportHeightPx.toFloat()
    ) {
        return null
    }
    val margin = edgeMarginPx.coerceAtLeast(0f)
    val desiredX = puck.x - pillWidthPx / 2f
    val desiredY = puck.y + puckRadiusPx + gapPx
    val maxX = (viewportWidthPx - pillWidthPx - margin).coerceAtLeast(margin)
    val maxY = (viewportHeightPx - pillHeightPx - margin).coerceAtLeast(margin)
    val clampedX = desiredX.coerceIn(margin, maxX)
    val clampedY = desiredY.coerceIn(margin, maxY)
    return StreetPillPlacement(clampedX.roundToInt(), clampedY.roundToInt())
}

/** Abbreviated pill text for [streetName], or null when no usable street name is available. */
fun currentStreetPillLabel(streetName: String?): String? =
    formatStreetName(streetName).takeIf { it.isNotBlank() }

/** True when [cameraZoom] is known and at or above the street-level threshold. */
fun isStreetLevelZoom(cameraZoom: Float?): Boolean =
    cameraZoom != null && cameraZoom.isFinite() && cameraZoom >= STREET_LEVEL_MIN_ZOOM

/**
 * True when the current-street pill should be visible: the camera is at street-level zoom, the
 * puck is on screen, and a usable street name is known.
 */
fun shouldShowCurrentStreetPill(
    streetName: String?,
    puckPosition: Offset?,
    cameraZoom: Float?,
): Boolean = isStreetLevelZoom(cameraZoom) &&
    puckPosition != null &&
    currentStreetPillLabel(streetName) != null

/**
 * Compact rounded current-street pill under the puck.
 *
 * The pill follows [puckPosition] in pixels, which the map updates on every glided location
 * frame and on every camera move (pan, zoom, tilt, bearing). It stays clamped inside the screen
 * and hides when the puck leaves the view, no street name is known, or the camera is zoomed out
 * below [STREET_LEVEL_MIN_ZOOM]. Street changes wait briefly so GPS noise at an intersection
 * does not make the label flicker.
 *
 * @param streetName Current street name, raw or already abbreviated.
 * @param puckPosition Live puck position in pixels relative to this overlay, or null off-screen.
 * @param puckRadiusPx Puck radius in pixels, so the pill clears the puck marker.
 * @param cameraZoom Live MapLibre camera zoom, or null before the map reports a zoom.
 */
@Composable
fun CurrentStreetPill(
    streetName: String?,
    puckPosition: Offset?,
    puckRadiusPx: Float,
    modifier: Modifier = Modifier,
    cameraZoom: Float? = null,
) {
    val label = currentStreetPillLabel(streetName)
    val streetLevel = isStreetLevelZoom(cameraZoom)
    var displayedStreet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(label, streetLevel) {
        if (!streetLevel) {
            // Zoomed out: drop the text so no stale street name returns when zooming back in.
            displayedStreet = null
            return@LaunchedEffect
        }
        when {
            label == null -> {
                if (displayedStreet != null) {
                    kotlinx.coroutines.delay(STREET_BLANK_GRACE_MILLIS)
                    displayedStreet = null
                }
            }
            displayedStreet == null -> displayedStreet = label
            displayedStreet != label -> {
                kotlinx.coroutines.delay(STREET_CHANGE_HOLD_MILLIS)
                displayedStreet = label
            }
        }
    }
    if (!streetLevel) return
    val text = displayedStreet ?: return
    val anchor = puckPosition ?: return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        var pillSize by remember { mutableStateOf(IntSize.Zero) }
        val density = LocalDensity.current
        val gapPx = with(density) { PILL_GAP_DP.toPx() }
        val marginPx = with(density) { PILL_EDGE_MARGIN_DP.toPx() }
        val placement = placeStreetPillBelowPuck(
            puck = anchor,
            viewportWidthPx = constraints.maxWidth,
            viewportHeightPx = constraints.maxHeight,
            pillWidthPx = pillSize.width,
            pillHeightPx = pillSize.height,
            gapPx = gapPx,
            edgeMarginPx = marginPx,
            puckRadiusPx = puckRadiusPx,
        )
        val visible = placement != null
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 4.dp,
            modifier = Modifier
                .onSizeChanged { pillSize = it }
                .offset { IntOffset(placement?.x ?: 0, placement?.y ?: 0) }
                .graphicsLayer { alpha = if (visible) 1f else 0f },
        ) {
            Text(
                text = text,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
