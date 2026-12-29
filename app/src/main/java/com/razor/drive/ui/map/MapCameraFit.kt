package com.razor.drive.ui.map

import com.razor.drive.model.CameraPose
import com.razor.drive.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Size of MapLibre's world at zoom 0 in density-independent pixels: one 512 px base tile. On a
 * screen of a given density the world is 512 * density physical pixels at zoom 0 and doubles at
 * every zoom level, so it covers 512 * density * 2^zoom physical pixels at zoom z. It is not a
 * 256 px world.
 */
private const val WORLD_SIZE_DP = 512.0

/** Highest zoom of a fitted overview, so a very short route still shows its neighborhood. */
private const val MAX_OVERVIEW_ZOOM = 17.0

/** Mercator latitude limit in degrees. */
private const val MAX_MERCATOR_LATITUDE = 85.05112878

private const val MIN_SPAN = 1e-12

/**
 * Returns the flat, north-up [CameraPose] that shows all [points] inside the free part of a map
 * viewport of [widthPx] by [heightPx] physical pixels.
 *
 * [paddingPx] is `[left, top, right, bottom]` in pixels and marks the screen areas that UI covers:
 * for example the back button at the top and the route preview sheet at the bottom. The camera fits
 * the points into the rectangle that remains and puts their center in the middle of that rectangle,
 * so the routes sit in the free map area and not behind the sheet. Zoom is the largest that still
 * fits, capped at a close-up limit for very short routes.
 *
 * [density] is the screen density (physical pixels per dp). MapLibre draws a 512 dp world per zoom
 * level, so the same viewport is a different zoom on a denser screen.
 *
 * Returns null when there are no points or the free area is empty.
 */
fun fitBoundsPose(
    points: List<GeoPoint>,
    widthPx: Int,
    heightPx: Int,
    paddingPx: IntArray,
    density: Float,
): CameraPose? {
    if (points.isEmpty() || widthPx <= 0 || heightPx <= 0 || paddingPx.size != 4) return null
    if (density <= 0f) return null
    val left = paddingPx[0].coerceAtLeast(0).toDouble()
    val top = paddingPx[1].coerceAtLeast(0).toDouble()
    val right = paddingPx[2].coerceAtLeast(0).toDouble()
    val bottom = paddingPx[3].coerceAtLeast(0).toDouble()
    val usableWidth = widthPx - left - right
    val usableHeight = heightPx - top - bottom
    if (usableWidth <= 0.0 || usableHeight <= 0.0) return null

    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    points.forEach { point ->
        val x = mercatorX(point.longitude)
        val y = mercatorY(point.latitude)
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }

    // World pixels on screen per normalized mercator unit at zoom z: 512 * density * 2^z. Pick z
    // so the bounding box fills the free rectangle in at least one direction.
    val worldAtZeroZoom = WORLD_SIZE_DP * density
    val spanX = (maxX - minX).coerceAtLeast(MIN_SPAN)
    val spanY = (maxY - minY).coerceAtLeast(MIN_SPAN)
    val zoomX = log2(usableWidth / (worldAtZeroZoom * spanX))
    val zoomY = log2(usableHeight / (worldAtZeroZoom * spanY))
    val zoom = min(min(zoomX, zoomY), MAX_OVERVIEW_ZOOM)

    // The bounds center must land at the center of the free rectangle, not at the center of the
    // whole view. Shifting the camera target by half the padding difference does that.
    val scale = worldAtZeroZoom * Math.pow(2.0, zoom)
    val boundsCenterX = (minX + maxX) / 2.0 * scale
    val boundsCenterY = (minY + maxY) / 2.0 * scale
    val cameraX = boundsCenterX + (right - left) / 2.0
    val cameraY = boundsCenterY + (bottom - top) / 2.0
    return CameraPose(
        target = GeoPoint(
            latitude = latitudeForMercatorY(cameraY / scale),
            longitude = cameraX / scale * 360.0 - 180.0,
        ),
        zoom = zoom,
        tilt = 0.0,
        bearing = 0.0,
    )
}

private fun mercatorX(longitude: Double): Double = (longitude + 180.0) / 360.0

private fun mercatorY(latitude: Double): Double {
    val clamped = latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
    return (1.0 - ln(tan(PI / 4.0 + Math.toRadians(clamped) / 2.0)) / PI) / 2.0
}

private fun latitudeForMercatorY(y: Double): Double {
    val n = PI * (1.0 - 2.0 * y)
    return Math.toDegrees(atan(sinh(n)))
}
