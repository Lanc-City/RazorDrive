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

        // Near the last fix time the puck is at the last snapped fix (96 m along the route: 16 m
        // up the second leg). With no more fixes after that, dead reckoning keeps it rolling along
        // the route instead of stopping at the last fix.
        val atLastFix = samples.first { it.time >= 8.0 - 1e-9 }
        val lastSnapped = north(16.0, from = corner)
        assertTrue(
            "at the last fix the puck was ${metersBetween(atLastFix.coordinate, lastSnapped)} m from it",
            metersBetween(atLastFix.coordinate, lastSnapped) < 0.8,
        )
        val last = samples.last()
        val pastLastFix = metersBetween(last.coordinate, lastSnapped)
        assertTrue(
            "after the last fix the puck keeps rolling along the route, moved $pastLastFix m past it",
            pastLastFix > 8.0,
        )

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
        // While the old route still guides, the puck stays on the old route line instead of jumping
        // to the real fix past the corner. Dead reckoning keeps it on the line; it does not stop
        // at the corner while the route is still active.
        var time = 1.0
        repeat(30) {
            time += frameStep
            glide.advance(time)
        }
        assertTrue(
            "the puck must stay on the old route line while that route guides",
            distanceToPolyline(glide.current!!.coordinate, listOf(origin, corner, eastEnd)) < 0.05,
        )
        assertTrue(
            "the puck must not jump to the fix past the corner yet",
            metersBetween(glide.current!!.coordinate, pastCorner) > 5.0,
        )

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

        // Progress now follows the new route north: after the fix the puck rolls past the fix
        // point at about 25 mph (11 m/s) instead of stopping on it.
        val nextFix = north(20.0, from = offStreet)
        var time = 2.0
        var frame = glide.onFix(fixAt(nextFix, speedMph = 25f, heading = 0f), time)!!
        val deadline = time + 1.0
        while (glide.isMoving && time < deadline) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        val alongNewRoute = metersBetween(offStreet, frame.coordinate)
        assertTrue(
            "one second after the fix the puck rolls north on the new route, was $alongNewRoute m along",
            alongNewRoute in 20.0..34.0,
        )
        assertTrue(distanceToPolyline(frame.coordinate, newLine) < 0.05)
    }

    @Test
    fun offRoute_turnsWithTheDeviceHeadingBeforeTheTrailBends() {
        val glide = NavGlide()
        val route = DrivingRoute(
            id = "route-turn",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, north(200.0)),
        )
        glide.setRoute(route)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        // The driver turns off the route and is still heading north-east at the first fix off it.
        val firstOff = destinationPoint(origin, 30.0, 20.0)
        val offFix = fixAt(firstOff, speedMph = 20f, heading = 60f)
        glide.onFix(offFix, 1.0)
        glide.leaveRoute()
        assertEquals("leaving the route starts from the device heading", 60f, glide.current!!.headingDegrees!!, 1f)
        var time = 1.0
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        // On the next fix the driver already heads east, but the recorded trail bends only 45 degrees.
        val secondOff = north(8.0, from = east(8.0, from = firstOff))
        time = 2.0
        glide.onFix(fixAt(secondOff, speedMph = 20f, heading = 90f), time)
        repeat(24) {
            time += frameStep
            glide.advance(time)
        }
        val heading = glide.current!!.headingDegrees!!
        assertTrue(
            "the puck must face the way the driver goes right away, was $heading instead of 90",
            headingError(heading, 90f) < 12f,
        )
    }

    @Test
    fun offRoute_abruptHeadingChangeTurnsAtABoundedRate() {
        val glide = NavGlide()
        val route = DrivingRoute(
            id = "route-flip",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, north(200.0)),
        )
        glide.setRoute(route)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        glide.onFix(fixAt(east(30.0), speedMph = 25f, heading = 0f), 1.0)
        glide.leaveRoute()
        var time = 1.0
        var previousHeading = glide.current!!.headingDegrees!!
        var biggestStep = 0.0
        fun record(frame: GlideFrame) {
            val heading = frame.headingDegrees ?: return
            biggestStep = maxOf(
                biggestStep,
                kotlin.math.abs(shortestAngleDelta(previousHeading.toDouble(), heading.toDouble())),
            )
            previousHeading = heading
        }
        repeat(59) {
            time += frameStep
            record(glide.advance(time)!!)
        }
        // The device heading flips by 180 degrees while the puck keeps rolling north.
        time = 2.0
        record(glide.onFix(fixAt(north(10.0, from = east(30.0)), speedMph = 25f, heading = 180f), time)!!)
        var headingHalfway = previousHeading
        val deadline = time + 1.6
        var elapsed = 0
        while (time < deadline - 1e-9) {
            time += frameStep
            record(glide.advance(time)!!)
            elapsed++
            if (elapsed == 9) headingHalfway = previousHeading
        }
        assertTrue("a new heading must ease, not snap, biggest frame turn was $biggestStep", biggestStep <= 4.05)
        assertTrue(
            "the puck must not spin through the full half turn at once, was $headingHalfway after 0.15 s",
            headingError(headingHalfway, 180f) > 100f,
        )
        assertTrue(
            "the puck must still reach the new heading, was ${glide.current!!.headingDegrees}",
            headingError(glide.current!!.headingDegrees, 180f) < 5f,
        )
    }

    @Test
    fun offRoute_noisyBackwardFixDoesNotPullThePuckBack() {
        val glide = NavGlide()
        val route = DrivingRoute(
            id = "route-noise",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, north(200.0)),
        )
        glide.setRoute(route)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        val offStart = east(30.0)
        glide.onFix(fixAt(offStart, speedMph = 25f, heading = 0f), 1.0)
        glide.leaveRoute()
        var time = 1.0
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        // A clean fix 12 m up the street the driver actually took.
        time = 2.0
        glide.onFix(fixAt(north(12.0, from = offStart), speedMph = 25f, heading = 0f), time)
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        val beforeNoise = metersBetween(offStart, glide.current!!.coordinate)
        // One noisy fix 4 m behind the newest point must not fold the trail back.
        time = 3.0
        glide.onFix(fixAt(north(8.0, from = offStart), speedMph = 25f, heading = 0f), time)
        var lowest = beforeNoise
        repeat(36) {
            time += frameStep
            val frame = glide.advance(time)!!
            lowest = minOf(lowest, metersBetween(offStart, frame.coordinate))
        }
        assertTrue(
            "the puck must never move back on one noisy fix, went from $beforeNoise m to $lowest m",
            lowest >= beforeNoise - 0.05,
        )
        assertEquals(
            "the puck must finish the clean leg",
            12.0,
            metersBetween(offStart, glide.current!!.coordinate),
            0.05,
        )
        repeat(23) {
            time += frameStep
            glide.advance(time)
        }
        // The next clean fix rolls on normally from the point the puck reached.
        time = 4.0
        glide.onFix(fixAt(north(24.0, from = offStart), speedMph = 25f, heading = 0f), time)
        repeat(72) {
            time += frameStep
            glide.advance(time)
        }
        assertEquals(
            "the puck must reach the next clean fix",
            24.0,
            metersBetween(offStart, glide.current!!.coordinate),
            0.05,
        )
    }

    @Test
    fun offRoute_twoBackwardFixesInARow_followTheDriverBack() {
        val glide = NavGlide()
        val route = DrivingRoute(
            id = "route-back",
            distanceMeters = 200.0,
            durationSeconds = 20.0,
            geometry = listOf(origin, north(200.0)),
        )
        glide.setRoute(route)
        glide.onFix(fixAt(origin, speedMph = 25f, heading = 0f), 0.0)
        val offStart = east(30.0)
        glide.onFix(fixAt(offStart, speedMph = 25f, heading = 0f), 1.0)
        glide.leaveRoute()
        var time = 1.0
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        time = 2.0
        glide.onFix(fixAt(north(20.0, from = offStart), speedMph = 25f, heading = 0f), time)
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        // First fix behind the trail: noise, the puck finishes north.
        time = 3.0
        glide.onFix(fixAt(north(12.0, from = offStart), speedMph = 25f, heading = 180f), time)
        repeat(59) {
            time += frameStep
            glide.advance(time)
        }
        assertEquals(20.0, metersBetween(offStart, glide.current!!.coordinate), 0.05)
        // Second fix in a row behind the trail: a real turn-around, the puck follows it back.
        time = 4.0
        glide.onFix(fixAt(north(4.0, from = offStart), speedMph = 25f, heading = 180f), time)
        repeat(72) {
            time += frameStep
            glide.advance(time)
        }
        assertEquals(
            "the puck must follow the real turn-around",
            4.0,
            metersBetween(offStart, glide.current!!.coordinate),
            0.05,
        )
        assertTrue(
            "the puck must face the way it goes after the turn-around, was ${glide.current!!.headingDegrees}",
            headingError(glide.current!!.headingDegrees, 180f) < 6f,
        )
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

    @Test
    fun activeRoute_usesFedTrackerProgressAsItsTarget() {
        val glide = NavGlide()
        val route = DrivingRoute(id = "route-fed", distanceMeters = 200.0, durationSeconds = 20.0, geometry = listOf(origin, north(200.0)))
        glide.setRoute(route)
        var time = 0.0
        var frame: GlideFrame = glide.onFix(fixAt(north(80.0), speedMph = 0f, heading = 0f), 0.0)!!
        assertEquals("the raw fix sits at 80 m", 80.0, metersBetween(origin, frame.coordinate), 0.1)

        // The tracker reports 70 m, behind the raw fix projection. The puck eases back to the fed
        // progress with bounded correction. A standstill fix repeating the raw position each
        // second keeps the motion clock fresh while the puck settles.
        glide.setRouteTraveled(70.0)
        var nextFixTime = 1.0
        fun advanceToStop(deadline: Double) {
            while (glide.isMoving && time < deadline) {
                time += frameStep
                frame = if (time >= nextFixTime - 1e-9) {
                    nextFixTime += 1.0
                    glide.onFix(fixAt(north(80.0), speedMph = 0f, heading = 0f), time)!!
                } else {
                    glide.advance(time)!!
                }
            }
        }
        advanceToStop(deadline = 8.0)
        assertFalse("the puck settles at the fed progress and stops", glide.isMoving)
        assertEquals(70.0, metersBetween(origin, frame.coordinate), 0.1)

        // A newer tracked progress moves the target forward. Stale or lower values are ignored.
        glide.setRouteTraveled(75.0)
        advanceToStop(deadline = 14.0)
        assertFalse("the puck settles at the newer fed progress and stops", glide.isMoving)
        assertEquals(75.0, metersBetween(origin, frame.coordinate), 0.1)

        glide.setRouteTraveled(72.0)
        assertFalse(glide.isMoving)
        assertEquals(75.0, metersBetween(origin, frame.coordinate), 0.1)
    }

    @Test
    fun activeRoute_lateFix_keepsRollingAndCorrectsWithoutJump() {
        val glide = NavGlide()
        val finish = north(400.0)
        val route = DrivingRoute(id = "route-late", distanceMeters = 400.0, durationSeconds = 40.0, geometry = listOf(origin, finish))
        glide.setRoute(route)

        // Fixes at 0 s, 1 s, then a late fix at 3 s, and no more after that.
        val fixPoints = listOf(origin, north(15.0), north(42.0))
        val samples = simulate(
            glide = glide,
            endSeconds = 6.5,
            fixTimes = listOf(0.0, 1.0, 3.0),
            fixFor = { index -> fixAt(fixPoints[index], speedMph = 30f, heading = 0f) },
        )

        // Every frame stays on the route line and never jumps.
        for (sample in samples) {
            assertTrue(
                "at t=${sample.time} the puck was ${distanceToSegment(sample.coordinate, origin, finish)} m off the route",
                distanceToSegment(sample.coordinate, origin, finish) < 0.05,
            )
        }
        val allSteps = steps(samples)
        assertTrue("the puck must never jump, biggest step was ${allSteps.max()} m", allSteps.max() < 0.7)

        // While the fix is late (1.5 s to 2.5 s) the puck keeps rolling instead of stopping at the
        // last fix at 15 m.
        val lateSamples = samples.filter { it.time in 1.5..2.5 }
        val lateSteps = steps(lateSamples)
        assertTrue(
            "the puck must not stop while the fix is late, smallest step was ${lateSteps.min()} m",
            lateSteps.min() > 0.08,
        )
        val atTwoSeconds = samples.first { it.time >= 2.0 - 1e-9 }
        val alongAtTwo = metersBetween(origin, atTwoSeconds.coordinate)
        assertTrue("the puck must roll past the last fix while the fix is late, was $alongAtTwo m along", alongAtTwo > 20.0)

        // The late fix at 42 m lands close to the dead-reckoned position and corrects with a
        // bounded rate, not a jump.
        val rightAfterLateFix = samples.first { it.time >= 3.0 - 1e-9 }
        val alongAfterFix = metersBetween(origin, rightAfterLateFix.coordinate)
        assertTrue("the late fix must not jump the puck, was $alongAfterFix m along", alongAfterFix in 35.0..45.0)

        // With no more fixes, dead reckoning stops 3 s after the last one, and the puck rests.
        assertFalse("dead reckoning must stop 3 s after the last fix", glide.isMoving)
        val resting = samples.last().coordinate
        val later = glide.advance(7.0)!!
        assertTrue("the stopped puck must not drift", metersBetween(resting, later.coordinate) < 0.01)
    }

    @Test
    fun activeRoute_standstillFix_settlesAtTheFixAndStops() {
        val glide = NavGlide()
        val finish = north(400.0)
        val route = DrivingRoute(id = "route-stop", distanceMeters = 400.0, durationSeconds = 40.0, geometry = listOf(origin, finish))
        glide.setRoute(route)

        // 10 mph for 2 s, then the driver stands still at about 4.6 m with speed 0.
        val stoppedAt = north(4.6)
        val samples = simulate(
            glide = glide,
            endSeconds = 8.0,
            fixTimes = (0 until 8).map { it.toDouble() },
            fixFor = { index ->
                when (index) {
                    0 -> fixAt(origin, speedMph = 10f, heading = 0f)
                    1 -> fixAt(north(4.5), speedMph = 10f, heading = 0f)
                    else -> fixAt(stoppedAt, speedMph = 0f, heading = 0f)
                }
            },
        )

        // The puck is still rolling just before the standstill fix.
        val beforeStop = samples.first { it.time in 1.6..1.9 }
        assertTrue("the puck rolls while the car moves", metersBetween(origin, beforeStop.coordinate) > 6.0)

        // After the standstill fix it never rolls forward again; it settles back onto the fix.
        val atStopFix = samples.first { it.time >= 2.0 - 1e-9 }
        val forwardAfterStop = samples.filter { it.time >= 2.1 }
            .maxOf { metersBetween(origin, it.coordinate) }
        assertTrue(
            "the puck must not roll forward after the standstill fix, was $forwardAfterStop m along vs ${metersBetween(origin, atStopFix.coordinate)} m",
            forwardAfterStop <= metersBetween(origin, atStopFix.coordinate) + 0.05,
        )

        // It settles on the stopped position and comes to rest there.
        val last = samples.last()
        assertTrue(
            "the puck must settle at the stopped fix, was ${metersBetween(last.coordinate, stoppedAt)} m away",
            metersBetween(last.coordinate, stoppedAt) < 0.1,
        )
        assertFalse("the puck must stop once it settles at the standstill fix", glide.isMoving)
        val atSevenSeconds = samples.first { it.time >= 7.0 - 1e-9 }
        assertTrue("the settled puck must not drift", metersBetween(atSevenSeconds.coordinate, last.coordinate) < 0.01)
    }

    @Test
    fun activeRoute_routeEnd_stopsAtDestination() {
        val glide = NavGlide()
        val finish = north(100.0)
        val route = DrivingRoute(id = "route-end", distanceMeters = 100.0, durationSeconds = 10.0, geometry = listOf(origin, finish))
        glide.setRoute(route)

        // Fixes run past the destination, as GPS often does.
        val fixPoints = listOf(origin, north(30.0), north(60.0), north(150.0), north(150.0))
        val samples = simulate(
            glide = glide,
            endSeconds = 7.5,
            fixTimes = listOf(0.0, 1.0, 2.0, 3.0, 4.0),
            fixFor = { index -> fixAt(fixPoints[index], speedMph = 30f, heading = 0f) },
        )

        val furthest = samples.maxOf { metersBetween(origin, it.coordinate) }
        assertTrue("the puck must never pass the destination, went $furthest m", furthest <= 100.05)
        val last = samples.last()
        assertTrue(
            "the puck must end at the destination, was ${metersBetween(last.coordinate, finish)} m away",
            metersBetween(last.coordinate, finish) < 0.05,
        )
        assertFalse("the puck must stop at the route end", glide.isMoving)
        val atSevenSeconds = samples.first { it.time >= 7.0 - 1e-9 }
        assertTrue("the stopped puck must not drift past the end", metersBetween(atSevenSeconds.coordinate, last.coordinate) < 0.01)
    }

    @Test
    fun activeRoute_routeChange_snapsToNewRouteAndDropsOldSpeed() {
        val glide = NavGlide()
        val oldRoute = DrivingRoute(id = "old", distanceMeters = 300.0, durationSeconds = 30.0, geometry = listOf(origin, north(300.0)))
        val newRoute = DrivingRoute(id = "new", distanceMeters = 300.0, durationSeconds = 30.0, geometry = listOf(origin, east(300.0)))
        glide.setRoute(oldRoute)
        var time = 0.0
        var frame: GlideFrame = glide.onFix(fixAt(origin, speedMph = 20f, heading = 0f), 0.0)!!
        while (time < 0.5) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        assertTrue("the puck rolls along the old route first", metersBetween(origin, frame.coordinate) > 3.0)

        // A new route arrives while the puck is between fixes. It snaps onto the new route line.
        glide.setRoute(newRoute)
        val snapped = glide.current!!.coordinate
        assertTrue("the puck snaps onto the new route", distanceToSegment(snapped, origin, east(300.0)) < 0.05)

        // The old route's speed is dropped: with no fix on the new route yet, the puck does not
        // dead-reckon along it. Its heading turns to the new route while standing still.
        while (time < 1.9) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        assertTrue(
            "no dead reckoning on the new route before its first fix, moved ${metersBetween(snapped, frame.coordinate)} m",
            metersBetween(snapped, frame.coordinate) < 0.05,
        )
        assertEquals("the heading turns to the new route", 90f, frame.headingDegrees!!, 2f)

        // The first fix on the new route starts motion along it, not along the old route.
        time = 2.0
        frame = glide.onFix(fixAt(east(10.0), speedMph = 20f, heading = 90f), time)!!
        val deadline = time + 1.0
        while (time < deadline) {
            time += frameStep
            frame = glide.advance(time)!!
        }
        assertTrue("the puck follows the new route line", distanceToSegment(frame.coordinate, origin, east(300.0)) < 0.05)
        assertTrue("the puck moves along the new route", metersBetween(origin, frame.coordinate) > 5.0)
    }

    @Test
    fun activeRoute_slowFrames_keepFullMotionWithoutStepping() {
        val glide = NavGlide()
        val route = DrivingRoute(id = "route-slow", distanceMeters = 400.0, durationSeconds = 40.0, geometry = listOf(origin, north(400.0)))
        glide.setRoute(route)
        // 5 fps: a slow frame that is longer than the old 0.1 s frame clamp.
        val frameStep = 0.2
        val speedMetersPerSecond = 15.0
        var time = 0.0
        var frame: GlideFrame = glide.onFix(fixAt(origin, speedMph = 33.5f, heading = 0f), 0.0)!!
        val samples = mutableListOf<Pair<Double, GeoPoint>>()
        var nextFixTime = 1.0
        while (time < 4.0) {
            time += frameStep
            frame = if (time >= nextFixTime - 1e-9) {
                val along = nextFixTime * speedMetersPerSecond
                nextFixTime += 1.0
                glide.onFix(fixAt(north(along), speedMph = 33.5f, heading = 0f), time)!!
            } else {
                glide.advance(time)!!
            }
            samples += time to frame.coordinate
        }

        val steady = samples.filter { it.first in 1.2..3.6 }
        val steps = steady.zipWithNext { a, b -> metersBetween(a.second, b.second) }
        val expected = speedMetersPerSecond * frameStep
        steps.forEachIndexed { index, step ->
            assertTrue(
                "step $index at t=${steady[index + 1].first} was $step m, expected about $expected m",
                step in expected * 0.85..expected * 1.15,
            )
        }
    }

    @Test
    fun activeRoute_speedIncrease_rampsThePaceInsteadOfJumping() {
        val glide = NavGlide()
        val route = DrivingRoute(id = "route-ramp", distanceMeters = 600.0, durationSeconds = 60.0, geometry = listOf(origin, north(600.0)))
        glide.setRoute(route)
        val slowMeters = 4.47
        val fastMeters = 13.41
        // Slow fixes at 10 mph, then 30 mph fixes from t = 3 s on.
        val fixAlong = listOf(0.0, slowMeters, 2 * slowMeters, 2 * slowMeters + fastMeters, 2 * slowMeters + 2 * fastMeters)
        val fixTimes = listOf(0.0, 1.0, 2.0, 3.0, 4.0)
        val samples = simulate(
            glide = glide,
            endSeconds = 4.5,
            fixTimes = fixTimes,
            fixFor = { index ->
                val speed = if (index >= 3) 30f else 10f
                fixAt(north(fixAlong[index]), speedMph = speed, heading = 0f)
            },
        )
        val steps = samples.zipWithNext { a, b -> Triple(b.time, metersBetween(a.coordinate, b.coordinate), b) }
        val slowStep = slowMeters / 60.0
        val fastStep = fastMeters / 60.0

        // Before the speed-up the puck rolls at the slow pace.
        steps.filter { it.first in 2.5..2.9 }.forEach { (time, step, _) ->
            assertTrue("slow step at t=$time was $step m", step in slowStep * 0.8..slowStep * 1.2)
        }

        // When the speed jumps from 10 to 30 mph the puck ramps up: no frame ever lurches past
        // the new steady step, instead of kicking to the catch-up limit at once.
        val rampSteps = steps.filter { it.first in 3.0..4.2 }
        assertTrue(
            "the ramp must speed up, biggest step was ${rampSteps.maxOf { it.second }} m",
            rampSteps.maxOf { it.second } > fastStep * 0.6,
        )
        assertTrue(
            "the ramp must be rate-damped, biggest step was ${rampSteps.maxOf { it.second }} m vs steady $fastStep m",
            rampSteps.maxOf { it.second } <= fastStep * 1.05,
        )

        // By the end the puck rolls at the new pace.
        steps.filter { it.first in 4.3..4.49 }.forEach { (time, step, _) ->
            assertTrue("fast step at t=$time was $step m", step in fastStep * 0.8..fastStep * 1.2)
        }
    }

    /** Absolute turn in degrees between [heading] and [expected], ignoring the wrap at 360. */
    private fun headingError(heading: Float?, expected: Float): Float {
        if (heading == null) return 180f
        return kotlin.math.abs(shortestAngleDelta(heading.toDouble(), expected.toDouble())).toFloat()
    }
}
