package com.razor.drive.ui.map

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.UserLocation
import com.razor.drive.model.destinationPoint
import com.razor.drive.model.distanceMiles
import com.razor.drive.model.shortestAngleDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavGlideTest {

    private val origin = GeoPoint(37.7749, -122.4194)
    private val frameStep = 1.0 / 60.0

    private fun north(distanceMeters: Double, from: GeoPoint = origin): GeoPoint =
        destinationPoint(from, 0.0, distanceMeters)

    private fun east(distanceMeters: Double, from: GeoPoint = origin): GeoPoint =
        destinationPoint(from, 90.0, distanceMeters)

    private fun metersBetween(from: GeoPoint, to: GeoPoint): Double =
        distanceMiles(from, to) * DrivingRoute.METERS_PER_MILE

    private fun fixAt(point: GeoPoint, speedMph: Float = 0f, heading: Float? = null): UserLocation =
        UserLocation(coordinate = point, accuracyMeters = 5f, speedMph = speedMph, headingDegrees = heading)

    /** A recorded display frame: time, glided position, compass heading, and polarity. */
    private data class Sample(val time: Double, val coordinate: GeoPoint, val headingDegrees: Float?)

    /**
     * Runs [glide] at 60 frames per second from t = 0 to [endSeconds], calling [onFix] at the times
     * in [fixTimes] and [NavGlide.advance] on every other frame. Returns every frame in order.
     */
    private fun simulate(
        glide: NavGlide,
        endSeconds: Double,
        fixTimes: List<Double>,
        fixFor: (index: Int) -> UserLocation,
    ): List<Sample> {
        val samples = mutableListOf<Sample>()
        var fixIndex = 0
        var frameIndex = 0
        while (true) {
            val time = frameIndex * frameStep
            if (time > endSeconds + 1e-9) break
            val frame = if (fixIndex < fixTimes.size && time >= fixTimes[fixIndex] - 1e-9) {
                glide.onFix(fixFor(fixIndex), time).also { fixIndex++ }
            } else {
                glide.advance(time)
            }
            if (frame != null) {
                samples += Sample(time, frame.coordinate, frame.headingDegrees)
            }
            frameIndex++
        }
        return samples
    }

    /** Distance in meters from [point] to the segment [start] to [end], at road scale. */
    private fun distanceToSegment(point: GeoPoint, start: GeoPoint, end: GeoPoint): Double {
        val metersPerDegree = 111_194.93
        val lonScale = Math.cos(Math.toRadians(point.latitude)) * metersPerDegree
        val ax = (start.longitude - point.longitude) * lonScale
        val ay = (start.latitude - point.latitude) * metersPerDegree
        val bx = (end.longitude - point.longitude) * lonScale
        val by = (end.latitude - point.latitude) * metersPerDegree
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val fraction = if (lengthSquared > 0.0) (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0) else 0.0
        return Math.hypot(ax + dx * fraction, ay + dy * fraction)
    }

    private fun distanceToPolyline(point: GeoPoint, points: List<GeoPoint>): Double {
        var best = Double.MAX_VALUE
        for (index in 0 until points.size - 1) {
            best = minOf(best, distanceToSegment(point, points[index], points[index + 1]))
        }
        return best
    }

    private fun steps(samples: List<Sample>): List<Double> =
        samples.zipWithNext { a, b -> metersBetween(a.coordinate, b.coordinate) }

    @Test
    fun freeDrive_movesAtSteadyPaceBetweenFixesWithoutStopping() {
        val glide = NavGlide()
        val speedMetersPerSecond = 15.0
        val legMeters = speedMetersPerSecond * 1.0
        val fixCount = 5
        val samples = simulate(
            glide = glide,
            endSeconds = 5.5,
            fixTimes = (0 until fixCount).map { it * 1.0 },
            fixFor = { index -> fixAt(north(index * legMeters), speedMph = 33.5f, heading = 0f) },
        )

        // From 1.5 s to 4.5 s the puck is in steady driving between fixes: every display frame moves
        // at about 15 m/s (0.25 m per frame) with no stopped frames and no jumps.
        val steady = samples.filter { it.time in 1.5..4.5 }
        val steadySteps = steps(steady)
        val expectedStep = speedMetersPerSecond * frameStep
        steadySteps.forEachIndexed { index, step ->
            assertTrue(
                "step $index at t=${steady[index].time} was $step m, expected about $expectedStep m",
                step in expectedStep * 0.75..expectedStep * 1.3,
            )
        }
        assertTrue("no frame may stop between fixes", steadySteps.min() > expectedStep * 0.75)

        // Each fix is reached about when the next one arrives: at every fix time the puck is within
        // about a meter of the fix it was heading to, not still rushing or far behind.
        for (fixIndex in 1 until fixCount) {
            val atFixTime = samples.first { it.time >= fixIndex - 1e-9 }
            val distanceToPreviousFix = metersBetween(atFixTime.coordinate, north((fixIndex - 1) * legMeters))
            assertTrue(
                "at fix $fixIndex the puck was $distanceToPreviousFix m from the previous fix",
                distanceToPreviousFix < 1.2,
            )
        }
        assertTrue("the puck must have been gliding", glide.current != null)
    }

    @Test
    fun freeDrive_followsRecordedTrailAroundCornerWithoutCuttingIt() {
        val glide = NavGlide()
        val corner = east(20.0)
        val finish = north(20.0, from = corner)
        val samples = simulate(
            glide = glide,
            endSeconds = 4.5,
            fixTimes = listOf(0.0, 1.0, 2.0),
            fixFor = { index ->
                val point = listOf(origin, corner, finish)[index]
                fixAt(point, speedMph = 30f, heading = if (index == 1) 0f else 90f)
            },
        )

        // Every frame after the corner fix lies on the recorded two-leg road, never on the diagonal.
        for (sample in samples.filter { it.time >= 1.0 }) {
            val offRoad = distanceToPolyline(sample.coordinate, listOf(origin, corner, finish))
            assertTrue("at t=${sample.time} the puck was $offRoad m off the recorded road", offRoad < 0.05)
        }
        // Frames are 1/60 s apart, so the frame nearest the corner can be up to half a frame step away.
        val closestToCorner = samples.minOf { metersBetween(it.coordinate, corner) }
        assertTrue("the puck must pass through the corner, was $closestToCorner m away", closestToCorner < 0.25)

        // It arrives at the last fix and then settles heading north without snapping.
        val last = samples.last()
        assertTrue("the puck must reach the last fix, was ${metersBetween(last.coordinate, finish)} m away", metersBetween(last.coordinate, finish) < 0.05)
        assertTrue("the final heading must face north, was ${last.headingDegrees}", headingError(last.headingDegrees, 0f) < 1f)

        val headingChanges = samples.zipWithNext { a, b ->
            if (a.headingDegrees == null || b.headingDegrees == null) 0.0
            else kotlin.math.abs(shortestAngleDelta(a.headingDegrees.toDouble(), b.headingDegrees.toDouble()))
        }
        assertTrue("turn heading must ease, biggest frame turn was ${headingChanges.max()}", headingChanges.max() < 15.0)
        assertTrue("the turn must happen", headingChanges.max() > 0.5)
    }

    @Test
    fun freeDrive_ignoresStationaryJitter() {
        val glide = NavGlide()
        val fixes = (0 until 6).map { index ->
            val point = if (index == 0) origin else destinationPoint(origin, index * 67.0, 1.5)
            fixAt(point, speedMph = 0f)
        }
        val samples = simulate(
            glide = glide,
            endSeconds = 5.5,
            fixTimes = (0 until 6).map { it * 1.0 },
            fixFor = { index -> fixes[index] },
        )

        val furthest = samples.maxOf { metersBetween(origin, it.coordinate) }
        assertTrue("stationary jitter must not move the puck, it moved $furthest m", furthest < 0.05)
        assertFalse(glide.isMoving)
    }

    @Test
    fun freeDrive_ignoresVeryCoarseFixWhileGliding() {
        val glide = NavGlide()
        glide.onFix(fixAt(origin), 0.0)
        glide.onFix(fixAt(north(15.0), speedMph = 30f, heading = 0f), 1.0)
        val before = glide.current!!.coordinate

        val coarse = fixAt(north(400.0), speedMph = 30f, heading = 0f).copy(accuracyMeters = 250f)
        val frame = glide.onFix(coarse, 2.0)!!

        assertEquals(before.latitude, frame.coordinate.latitude, 1e-9)
        assertEquals(before.longitude, frame.coordinate.longitude, 1e-9)
    }

    @Test
    fun freeDrive_snapsOnALargeJumpInsteadOfGlidingAcrossTheMap() {
        val glide = NavGlide()
        glide.onFix(fixAt(origin), 0.0)
        val far = north(500.0)

        val frame = glide.onFix(fixAt(far, speedMph = 30f, heading = 0f), 1.0)!!

        assertEquals(far.latitude, frame.coordinate.latitude, 1e-9)
        assertEquals(far.longitude, frame.coordinate.longitude, 1e-9)
        assertFalse(glide.isMoving)
    }

    @Test
    fun activeRoute_rollsAlongRouteLineAtSteadyPace() {
        val glide = NavGlide()
        val corner = east(80.0)
        val finish = north(80.0, from = corner)
        val routeLine = listOf(origin, corner, finish)
        val route = DrivingRoute(id = "route-1", distanceMeters = 160.0, durationSeconds = 16.0, geometry = routeLine)
        glide.setRoute(route)

        // Fixes run 12 m per second along the route, but each one is reported 3 m to the side of the
        // road, as real GPS often is. The puck must stay on the drawn route line.
        val speedMetersPerSecond = 12.0
        val fixCount = 9
        fun alongRoute(meters: Double): GeoPoint = if (meters <= 80.0) {
            east(meters)
        } else {
            north(meters - 80.0, from = corner)
        }
        val samples = simulate(
            glide = glide,
            endSeconds = 10.0,
            fixTimes = (0 until fixCount).map { it * 1.0 },
            fixFor = { index ->
                val meters = index * speedMetersPerSecond
                val onRoute = alongRoute(meters)
                // Offset 3 m to the side of each leg, perpendicular to the direction of travel.
                val sideDegrees = if (meters <= 80.0) 180.0 else 270.0
                fixAt(destinationPoint(onRoute, sideDegrees, 3.0), speedMph = 27f, heading = null)
            },
        )

        // Every frame from the first running fix onward sits on the route line.
        for (sample in samples.filter { it.time >= 1.0 }) {
            val offRoute = distanceToPolyline(sample.coordinate, routeLine)
            assertTrue("at t=${sample.time} the puck was $offRoute m off the route", offRoute < 0.05)
        }

        // Between fixes the puck rolls at a steady 12 m/s (0.2 m per frame): no stopped frames, no jumps.
        val steady = samples.filter { it.time in 1.5..7.0 }
        val steadySteps = steps(steady)
        val expectedStep = speedMetersPerSecond * frameStep
        steadySteps.forEachIndexed { index, step ->
            assertTrue(
                "step $index at t=${steady[index].time} was $step m, expected about $expectedStep m",
                step in expectedStep * 0.7..expectedStep * 1.35,
            )
        }

        // Progress along the route never moves backwards.
        for ((previous, next) in samples.zipWithNext()) {
            val moved = metersBetween(previous.coordinate, next.coordinate)
            assertTrue("the glide must never jump, step was $moved m", moved < 0.6)
        }
        val startToEnd = metersBetween(origin, samples.first().coordinate)
        assertTrue(startToEnd < 0.05)

        // It ends on the route at the last snapped fix (96 m along the route: 16 m up the second leg).
        val lastSnapped = north(16.0, from = corner)
        val last = samples.last()
        assertTrue("the puck must reach the last fix, was ${metersBetween(last.coordinate, lastSnapped)} m away", metersBetween(last.coordinate, lastSnapped) < 0.05)

        // Heading follows the road: east on the first leg, north after the corner, and eases around it.
        val eastHeading = samples.first { it.time in 3.0..3.5 }.headingDegrees
        assertTrue("before the corner the heading must face east, was $eastHeading", headingError(eastHeading, 90f) < 3f)
        val northHeading = samples.first { it.time in 9.0..9.2 }.headingDegrees
        assertTrue("after the corner the heading must face north, was $northHeading", headingError(northHeading, 0f) < 1.5f)
        val headingChanges = samples.zipWithNext { a, b ->
            if (a.headingDegrees == null || b.headingDegrees == null) 0.0
            else kotlin.math.abs(shortestAngleDelta(a.headingDegrees.toDouble(), b.headingDegrees.toDouble()))
        }
        assertTrue("turn heading must ease, biggest frame turn was ${headingChanges.max()}", headingChanges.max() < 15.0)
    }

    @Test
    fun activeRoute_clampsAtDestinationAndStops() {
        val glide = NavGlide()
        val finish = north(100.0)
        val route = DrivingRoute(id = "route-2", distanceMeters = 100.0, durationSeconds = 10.0, geometry = listOf(origin, finish))
        glide.setRoute(route)
        val samples = simulate(
            glide = glide,
            endSeconds = 6.0,
            fixTimes = listOf(0.0, 1.0, 2.0),
            fixFor = { index ->
                // The fixes overshoot the destination; the puck must stop at the destination.
                fixAt(north(if (index == 0) 0.0 else 150.0), speedMph = 30f, heading = 0f)
            },
        )

        val furthest = samples.maxOf { metersBetween(origin, it.coordinate) }
        assertTrue("the puck must not pass the destination, went $furthest m", furthest <= 100.0 + 0.05)
        val last = samples.last()
        assertTrue("the puck must end at the destination, was ${metersBetween(last.coordinate, finish)} m away", metersBetween(last.coordinate, finish) < 0.05)
        assertFalse("the puck must stop at the destination", glide.isMoving)
    }

    @Test
    fun routeMode_snapsPuckOntoRouteAndFreeModeResumesFromThere() {
        val glide = NavGlide()
        val routeLine = listOf(origin, east(100.0))
        val route = DrivingRoute(id = "route-3", distanceMeters = 100.0, durationSeconds = 10.0, geometry = routeLine)

        // Free driving 10 m north of the future route line.
        glide.onFix(fixAt(north(10.0), speedMph = 20f, heading = 0f), 0.0)
        glide.onFix(fixAt(north(22.0), speedMph = 20f, heading = 0f), 1.0)
        glide.advance(1.2)
        val beforeRoute = glide.current!!.coordinate
        assertTrue(metersBetween(beforeRoute, origin) > 10.0)

        // Starting navigation snaps the puck to the nearest point of the route line.
        glide.setRoute(route)
        val onRoute = glide.current!!.coordinate
        assertTrue("the puck must sit on the route line", distanceToPolyline(onRoute, routeLine) < 0.05)
        assertTrue("the puck must have moved to the route", metersBetween(beforeRoute, onRoute) > 9.0)

        // Ending navigation keeps the puck where it is and glides on with the next fixes.
        glide.setRoute(null)
        val afterEnd = glide.current!!.coordinate
        assertTrue(metersBetween(onRoute, afterEnd) < 0.05)

        val nextFix = east(10.0, from = afterEnd)
        var time = 2.0
        var frame = glide.onFix(fixAt(nextFix, speedMph = 22f, heading = 90f), time)!!
        while (glide.isMoving && time < 6.0) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        assertTrue("the puck must reach the next fix, was ${metersBetween(frame.coordinate, nextFix)} m away", metersBetween(frame.coordinate, nextFix) < 0.05)
        assertTrue("the last leg must stay on the straight road", distanceToSegment(frame.coordinate, afterEnd, nextFix) < 0.05)
    }

    @Test
    fun offRoute_leavesTheOldRouteLineAndTracksRealFixes() {
        val glide = NavGlide()
        val routeLine = listOf(origin, north(200.0))
        val route = DrivingRoute(id = "route-off", distanceMeters = 200.0, durationSeconds = 20.0, geometry = routeLine)
        glide.setRoute(route)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        val offStreetFirst = east(35.0)
        glide.onFix(fixAt(offStreetFirst, speedMph = 25f, heading = 90f), 1.0)
        // While the old route still guides, the fix is snapped onto the route line.
        assertTrue(distanceToPolyline(glide.current!!.coordinate, routeLine) < 0.05)

        glide.leaveRoute()
        val left = glide.current!!.coordinate
        assertTrue(
            "leaving must jump to the real fix off the route, was ${metersBetween(left, offStreetFirst)} m away",
            metersBetween(left, offStreetFirst) < 0.05,
        )
        assertTrue("the puck must leave the old route line", distanceToPolyline(left, routeLine) > 30.0)
        assertEquals("the puck takes the real heading", 90f, glide.current!!.headingDegrees!!, 1f)

        // Later fixes roll along the real trail on the new street and never snap back to the route.
        val offStreetSecond = east(45.0)
        var time = 2.0
        var frame = glide.onFix(fixAt(offStreetSecond, speedMph = 25f, heading = 90f), time)!!
        while (glide.isMoving && time < 4.0) {
            time += frameStep
            frame = glide.advance(time)!!
            val offOldRoute = distanceToPolyline(frame.coordinate, routeLine)
            assertTrue("at t=$time the puck was only $offOldRoute m off the old route", offOldRoute > 30.0)
        }
        assertTrue(
            "the puck must reach the newest real fix, was ${metersBetween(frame.coordinate, offStreetSecond)} m away",
            metersBetween(frame.coordinate, offStreetSecond) < 0.05,
        )
        assertTrue(
            "the puck must move along the new street, not cut across",
            distanceToSegment(frame.coordinate, offStreetFirst, offStreetSecond) < 0.05,
        )
        assertEquals("the heading follows the real street, not the old route", 90f, frame.headingDegrees!!, 2f)
        assertFalse(glide.isMoving)
    }

    @Test
    fun offRoute_goingStraightPastTurn_leavesTheOldCornerBehind() {
        val glide = NavGlide()
        val corner = north(100.0)
        val eastEnd = east(100.0, from = corner)
        val route = DrivingRoute(
            id = "route-corner",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, corner, eastEnd),
        )
        glide.setRoute(route)
        glide.onFix(fixAt(north(90.0), speedMph = 20f, heading = 0f), 0.0)
        val pastCorner = north(108.0)
        glide.onFix(fixAt(pastCorner, speedMph = 20f, heading = 0f), 1.0)
        // While the old route still guides, the puck glides only to the turn corner and stops there.
        var time = 1.0
        while (glide.isMoving && time < 3.0) {
            time += frameStep
            glide.advance(time)
        }
        assertTrue(metersBetween(glide.current!!.coordinate, corner) < 0.05)

        glide.leaveRoute()
        assertTrue(
            "leaving must jump the puck to the real fix past the corner",
            metersBetween(glide.current!!.coordinate, pastCorner) < 0.05,
        )
        time = 3.0
        var frame = glide.onFix(fixAt(north(120.0), speedMph = 20f, heading = 0f), time)!!
        var travelled = metersBetween(origin, glide.current!!.coordinate)
        while (glide.isMoving && time < 6.0) {
            time += frameStep
            frame = glide.advance(time)!!
            val fromOrigin = metersBetween(origin, frame.coordinate)
            assertTrue(
                "the puck must never move back toward the old corner, went from ${travelled} m to $fromOrigin m",
                fromOrigin >= travelled - 0.05,
            )
            travelled = fromOrigin
            assertTrue(
                "the puck must stay on the straight street",
                distanceToSegment(frame.coordinate, origin, north(120.0)) < 0.05,
            )
        }
        assertTrue(metersBetween(glide.current!!.coordinate, north(120.0)) < 0.05)
        assertTrue("the puck must pass the old corner, was $travelled m north", travelled > 119.0)
    }

    @Test
    fun newRouteAfterLeavingRoute_snapsPuckBackOntoGuidance() {
        val glide = NavGlide()
        val oldRoute = DrivingRoute(
            id = "route-old",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, north(200.0)),
        )
        glide.setRoute(oldRoute)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        val offStreet = east(40.0)
        glide.onFix(fixAt(offStreet, speedMph = 25f, heading = 90f), 1.0)
        glide.leaveRoute()
        assertTrue(metersBetween(glide.current!!.coordinate, offStreet) < 0.05)

        // The rerouted line starts on the street the driver actually took.
        val newLine = listOf(offStreet, north(120.0, from = offStreet))
        val newRoute = DrivingRoute(id = "route-new", distanceMeters = 120.0, durationSeconds = 12.0, geometry = newLine)
        glide.setRoute(newRoute)
        val rejoined = glide.current!!.coordinate
        assertTrue(
            "the puck must snap onto the new route, was ${distanceToPolyline(rejoined, newLine)} m off it",
            distanceToPolyline(rejoined, newLine) < 0.05,
        )

        // Progress now follows the new route north.
        val nextFix = north(20.0, from = offStreet)
        var time = 2.0
        var frame = glide.onFix(fixAt(nextFix, speedMph = 25f, heading = 0f), time)!!
        while (glide.isMoving && time < 5.0) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        assertTrue(
            "the puck must reach the fix on the new route, was ${metersBetween(frame.coordinate, nextFix)} m away",
            metersBetween(frame.coordinate, nextFix) < 0.05,
        )
        assertTrue(distanceToPolyline(frame.coordinate, newLine) < 0.05)
    }

    @Test
    fun intervalChange_adaptsPaceWithoutStopping() {
        val glide = NavGlide()
        val speedMetersPerSecond = 10.0
        // Fixes arrive every 0.5 s at 5 m apart, faster than the default one-second assumption.
        val fixCount = 12
        val samples = simulate(
            glide = glide,
            endSeconds = 5.5,
            fixTimes = (0 until fixCount).map { it * 0.5 },
            fixFor = { index -> fixAt(north(index * 5.0), speedMph = 22f, heading = 0f) },
        )

        // Once the measured interval settles, the puck still moves every frame at about 10 m/s.
        val steady = samples.filter { it.time in 3.0..5.0 }
        val steadySteps = steps(steady)
        val expectedStep = speedMetersPerSecond * frameStep
        assertTrue("no frame may stop, smallest step was ${steadySteps.min()}", steadySteps.min() > expectedStep * 0.5)
        steadySteps.forEachIndexed { index, step ->
            assertTrue(
                "step $index at t=${steady[index].time} was $step m, expected about $expectedStep m",
                step in expectedStep * 0.8..expectedStep * 1.25,
            )
        }
    }

    @Test
    fun freeDrive_keepsSteadySpeedAfterPuckReachesTheFixEarly() {
        val glide = NavGlide()
        glide.onFix(fixAt(origin, speedMph = 30f, heading = 0f), 0.0)
        // 15 m at about 32 mph: the puck reaches the fix at about 2.05 s, before a late next fix.
        glide.onFix(fixAt(north(15.0), speedMph = 33.5f, heading = 0f), 1.0)
        var time = 1.0
        var frame: GlideFrame = glide.current!!
        val speedsAfterArrival = mutableListOf<Float>()
        while (time < 2.18) {
            time += frameStep
            frame = glide.advance(time)!!
            if (time > 2.10) {
                assertEquals(
                    "the puck rests at the fix",
                    0.0,
                    metersBetween(frame.coordinate, north(15.0)),
                    0.05,
                )
                speedsAfterArrival += frame.speedMph
            }
        }

        assertFalse("the puck rests until the next fix arrives", glide.isMoving)
        assertTrue(
            "the steady speed must stay at the driving pace, was ${speedsAfterArrival.min()}",
            speedsAfterArrival.min() > 25f,
        )
    }

    @Test
    fun freeDrive_stationaryFixes_reportZeroSpeedForTheCamera() {
        val glide = NavGlide()
        glide.onFix(fixAt(origin, speedMph = 0f), 0.0)
        glide.onFix(fixAt(origin, speedMph = 0f), 1.0)

        val frame = glide.advance(1.5)!!

        assertEquals(0f, frame.speedMph, 0f)
        assertFalse(glide.isMoving)
    }

    /** Absolute turn in degrees between [heading] and [expected], ignoring the wrap at 360. */
    private fun headingError(heading: Float?, expected: Float): Float {
        if (heading == null) return 180f
        return kotlin.math.abs(shortestAngleDelta(heading.toDouble(), expected.toDouble())).toFloat()
    }
}
