package com.razor.drive.ui.map

import com.razor.drive.model.CameraPose
import com.razor.drive.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

class MapCameraFitTest {

    private val width = 540
    private val height = 1200
    private val density = 1.5f
    // Top 104dp and bottom 392dp padding at 1.5 px/dp, sides 36dp.
    private val padding = intArrayOf(54, 156, 54, 588)
    private val usableLeft = 54.0
    private val usableTop = 156.0
    private val usableRight = width - 54.0
    private val usableBottom = height - 588.0

    // Bounds of a real OSRM route across San Francisco (about 2.9 km x 2.8 km).
    private val points = listOf(
        GeoPoint(37.769119, -122.419449),
        GeoPoint(37.795226, -122.387686),
        GeoPoint(37.7800, -122.4000),
    )

    /** Screen position of [point] on a [width] x [height] map at [pose], as MapLibre draws it. */
    private fun project(
        point: GeoPoint,
        pose: CameraPose,
        width: Int = this.width,
        height: Int = this.height,
        density: Float = this.density,
    ): Pair<Double, Double> {
        val scale = 512.0 * density * 2.0.pow(pose.zoom)
        val x = (mercX(point.longitude) - mercX(pose.target.longitude)) * scale + width / 2.0
        val y = (mercY(point.latitude) - mercY(pose.target.latitude)) * scale + height / 2.0
        return x to y
    }

    private fun mercX(lon: Double) = (lon + 180.0) / 360.0

    private fun mercY(lat: Double) = (1.0 - ln(tan(PI / 4.0 + Math.toRadians(lat) / 2.0)) / PI) / 2.0

    private fun inverseMercY(y: Double) = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y))))

    @Test
    fun fitBoundsPose_matchesMapLibresOwnFitForThisRoute() {
        // MapLibre's getCameraForLatLngBounds returned zoom 12.638 for these bounds, this viewport,
        // this density, and this padding. The fit must agree with the renderer's zoom scale.
        val pose = fitBoundsPose(points, width, height, padding, density)!!

        assertEquals(12.638, pose.zoom, 0.01)
    }

    /** Zoom that makes the route bounds exactly fill the free rectangle with [worldAtZeroZoom] px. */
    private fun expectedZoom(worldAtZeroZoom: Double): Double {
        val xs = points.map { mercX(it.longitude) }
        val ys = points.map { mercY(it.latitude) }
        val spanX = xs.max() - xs.min()
        val spanY = ys.max() - ys.min()
        val zoomX = log2((usableRight - usableLeft) / (worldAtZeroZoom * spanX))
        val zoomY = log2((usableBottom - usableTop) / (worldAtZeroZoom * spanY))
        return minOf(zoomX, zoomY)
    }

    @Test
    fun fitBoundsPose_uses512pxWorldScaledByScreenDensity() {
        val pose = fitBoundsPose(points, width, height, padding, density)!!
        // MapLibre's world at zoom 0 is 512 px per density unit: 512 * density physical pixels.
        val expected = expectedZoom(512.0 * density)
        assertEquals("zoom must use the 512 px world scaled by density", expected, pose.zoom, 1e-9)
        assertTrue("test must stay below the overview zoom cap, was $expected", expected < 17.0)

        // A 256 px world scaled by density would fit one zoom level closer; an unscaled 512 px
        // world would fit log2(density) closer on this 1.5x screen. Neither is MapLibre's scale.
        assertEquals(1.0, expectedZoom(256.0 * density) - expected, 1e-9)
        assertEquals(log2(density.toDouble()), expectedZoom(512.0) - expected, 1e-9)

        // The route fills the limiting dimension of the free rectangle on screen when projected
        // with MapLibre's 512 * density * 2^zoom scale, as the zoom formula promises.
        val projected = points.map { project(it, pose) }
        val fillsWidth = abs((projected.maxOf { it.first } - projected.minOf { it.first }) - (usableRight - usableLeft)) < 1e-6
        val fillsHeight = abs((projected.maxOf { it.second } - projected.minOf { it.second }) - (usableBottom - usableTop)) < 1e-6
        assertTrue("the route must fill the free rectangle width or height", fillsWidth || fillsHeight)
    }

    @Test
    fun fitBoundsPose_keepsEveryPointInsideTheFreeRectangleAndCentersThem() {
        val pose = fitBoundsPose(points, width, height, padding, density)!!

        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
        val projected = points.map { project(it, pose) }
        projected.forEach { (x, y) ->
            assertTrue("x=$x must be inside [$usableLeft, $usableRight]", x >= usableLeft - 1e-6 && x <= usableRight + 1e-6)
            assertTrue("y=$y must be inside [$usableTop, $usableBottom]", y >= usableTop - 1e-6 && y <= usableBottom + 1e-6)
        }
        val minX = projected.minOf { it.first }
        val maxX = projected.maxOf { it.first }
        val minY = projected.minOf { it.second }
        val maxY = projected.maxOf { it.second }
        assertEquals("bounds center x", (usableLeft + usableRight) / 2.0, (minX + maxX) / 2.0, 1e-6)
        assertEquals("bounds center y", (usableTop + usableBottom) / 2.0, (minY + maxY) / 2.0, 1e-6)
        // The fit is tight: the larger direction fills the free rectangle.
        val fillsWidth = abs((maxX - minX) - (usableRight - usableLeft)) < 1e-6
        val fillsHeight = abs((maxY - minY) - (usableBottom - usableTop)) < 1e-6
        assertTrue("the fit must be tight", fillsWidth || fillsHeight)
    }

    @Test
    fun fitBoundsPose_usesTheFreeAreaSoRoutesSitAboveThePreviewSheet() {
        val pose = fitBoundsPose(points, width, height, padding, density)!!

        val ys = points.map { project(it, pose).second }
        assertTrue("route top clears the top padding: ${ys.min()}", ys.min() >= usableTop - 1e-6)
        assertTrue("route bottom stays above the sheet: ${ys.max()}", ys.max() <= usableBottom + 1e-6)
        // The whole route fills the free height (not overly zoomed out and not cut off).
        val covered = (ys.max() - ys.min()) / (usableBottom - usableTop)
        assertTrue("route should fill the free height, covered=$covered", covered > 0.95)
    }

    @Test
    fun fitBoundsPose_withoutPadding_centersBoundsAndFillsTheViewport() {
        val pose = fitBoundsPose(points, width, height, intArrayOf(0, 0, 0, 0), density)!!

        val projected = points.map { project(it, pose) }
        val minX = projected.minOf { it.first }
        val maxX = projected.maxOf { it.first }
        val minY = projected.minOf { it.second }
        val maxY = projected.maxOf { it.second }
        assertEquals(width / 2.0, (minX + maxX) / 2.0, 1e-6)
        assertEquals(height / 2.0, (minY + maxY) / 2.0, 1e-6)
        assertTrue(minX >= -1e-6 && maxX <= width + 1e-6)
        assertTrue(minY >= -1e-6 && maxY <= height + 1e-6)
    }

    @Test
    fun fitBoundsPose_densityDoesNotChangeTheFittedArea() {
        // The same route must span the same fraction of the free rectangle on any screen density.
        val atOne = fitBoundsPose(points, width, height, padding, density = 1f)!!
        val atTwo = fitBoundsPose(points, width, height, padding, density = 2f)!!

        assertEquals(1.0, atOne.zoom - atTwo.zoom, 1e-9)
        val ysOne = points.map { project(it, atOne, density = 1f).second }
        val ysTwo = points.map { project(it, atTwo, density = 2f).second }
        assertEquals(ysOne.min(), ysTwo.min(), 1e-6)
        assertEquals(ysOne.max(), ysTwo.max(), 1e-6)
    }

    @Test
    fun fitBoundsPose_singlePoint_putsItAtTheCenterOfTheFreeAreaAndCapsTheZoom() {
        val place = GeoPoint(37.7955, -122.3934)

        val pose = fitBoundsPose(listOf(place), width, height, padding, density)!!

        assertEquals(17.0, pose.zoom, 1e-9)
        val (x, y) = project(place, pose)
        assertEquals("the place sits in the middle of the free map area", (usableLeft + usableRight) / 2.0, x, 1e-6)
        assertEquals((usableTop + usableBottom) / 2.0, y, 1e-6)
    }

    @Test
    fun fitBoundsPose_targetProjectsToMapCenterAndBoundsCenterToFreeAreaCenter() {
        val pose = fitBoundsPose(points, width, height, padding, density)!!
        val center = project(GeoPoint(pose.target.latitude, pose.target.longitude), pose)
        assertEquals(width / 2.0, center.first, 1e-6)
        assertEquals(height / 2.0, center.second, 1e-6)
        val expectedCenter = GeoPoint(
            latitude = inverseMercY((mercY(points[0].latitude) + mercY(points[1].latitude)) / 2.0),
            longitude = (points[0].longitude + points[1].longitude) / 2.0,
        )
        val boundsCenterOnScreen = project(expectedCenter, pose)
        assertEquals((usableLeft + usableRight) / 2.0, boundsCenterOnScreen.first, 1e-6)
        assertEquals((usableTop + usableBottom) / 2.0, boundsCenterOnScreen.second, 1e-6)
    }

    @Test
    fun fitBoundsPose_returnsNullWhenThereIsNothingToFit() {
        assertNull(fitBoundsPose(emptyList(), width, height, padding, density))
        assertNull(fitBoundsPose(points, 0, height, padding, density))
        assertNull(fitBoundsPose(points, width, 600, padding, density))
        assertNull(fitBoundsPose(points, width, height, intArrayOf(0, 0), density))
        assertNull(fitBoundsPose(points, width, height, padding, density = 0f))
    }
}
