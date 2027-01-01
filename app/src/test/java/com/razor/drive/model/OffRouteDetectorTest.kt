package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OffRouteDetectorTest {

    private val tuning = OffRouteTuning()
    private val thresholdMeters = 50.0 * 0.3048

    @Test
    fun defaultThreshold_isInside45To60FeetAndConfirmsAfterTwoFixes() {
        assertEquals(50.0, tuning.offRouteDistanceFeet, 0.0)
        assertTrue(tuning.offRouteDistanceFeet in 45.0..60.0)
        assertEquals(2, tuning.confirmFixes)
        assertEquals(thresholdMeters, tuning.offRouteDistanceMeters, 1e-9)
    }

    @Test
    fun defaultFastChecks_use40DegreesAt5Mph() {
        assertEquals(40.0, tuning.headingDivergenceDegrees, 0.0)
        assertEquals(5f, tuning.minHeadingSpeedMph, 0f)
        assertTrue("city fixes after a turn are well inside the accuracy limit", tuning.maxAccuracyMeters >= 65f)
    }

    @Test
    fun fixesInsideThreshold_neverConfirmOffRoute() {
        val detector = OffRouteDetector()

        repeat(10) { attempt ->
            assertFalse(
                "fix $attempt inside the threshold must stay on route",
                detector.onFix(
                    distanceFromRouteMeters = thresholdMeters - 0.1,
                    headingDegrees = 90f,
                    routeHeadingDegrees = 0.0,
                    speedMph = 30f,
                    accuracyMeters = 5f,
                ),
            )
        }
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun alignedHeadingBeyondThreshold_confirmsOnlyAfterASecondGoodFix() {
        val detector = OffRouteDetector()

        val first = detector.onFix(
            distanceFromRouteMeters = thresholdMeters + 0.5,
            headingDegrees = 0f,
            routeHeadingDegrees = 0.0,
            speedMph = 30f,
            accuracyMeters = 5f,
        )
        assertFalse("one noisy fix past 50 ft with the heading still on the road must not confirm", first)
        assertFalse(detector.isOffRoute)

        val second = detector.onFix(
            distanceFromRouteMeters = thresholdMeters + 0.5,
            headingDegrees = 0f,
            routeHeadingDegrees = 0.0,
            speedMph = 30f,
            accuracyMeters = 5f,
        )
        assertTrue("two good fixes past 50 ft must confirm off-route", second)
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun offRouteDistanceFor_staysAt50FeetForGoodFixesAndWidensWithAccuracy() {
        assertEquals(thresholdMeters, tuning.offRouteDistanceMetersFor(5f), 1e-9)
        assertEquals(thresholdMeters, tuning.offRouteDistanceMetersFor(15f), 1e-9)
        assertEquals(30.0, tuning.offRouteDistanceMetersFor(30f), 1e-9)
    }

    @Test
    fun fixInsideItsAccuracyRadius_neverConfirmsOffRoute() {
        val detector = OffRouteDetector()

        // Moving with a 30 m accuracy radius: a 20 m offset from the line is inside the error.
        repeat(5) { attempt ->
            assertFalse(
                "fix $attempt off the line by less than its accuracy must stay on route",
                detector.onFix(
                    distanceFromRouteMeters = 20.0,
                    headingDegrees = 0f,
                    routeHeadingDegrees = 0.0,
                    speedMph = 20f,
                    accuracyMeters = 30f,
                ),
            )
        }
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun fixBeyondItsAccuracyRadius_stillConfirmsAfterTwoFixes() {
        val detector = OffRouteDetector()

        // 35 m from the line with a 30 m accuracy radius: just outside its own error circle.
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 35.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 30f,
            ),
        )
        assertTrue(
            "two fixes outside the error circle confirm off-route",
            detector.onFix(
                distanceFromRouteMeters = 35.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 30f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun distanceRule_whileSlowerThanMinSpeed_neverConfirms() {
        val detector = OffRouteDetector()

        // 40 m beside the line with a sharp accuracy reading, but at 4 mph or less: the car is
        // parked or crawling (pulling out, waiting at a light), not driving off the route.
        repeat(5) { attempt ->
            assertFalse(
                "fix $attempt slower than 5 mph must not confirm off-route",
                detector.onFix(
                    distanceFromRouteMeters = 40.0,
                    headingDegrees = 0f,
                    routeHeadingDegrees = 0.0,
                    speedMph = 4f,
                    accuracyMeters = 5f,
                ),
            )
        }
        assertFalse(detector.isOffRoute)

        // Once the car moves at 5 mph or more, the same fixes confirm after two in a row.
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 40.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 5f,
                accuracyMeters = 5f,
            ),
        )
        assertTrue(
            "two moving fixes past the threshold confirm off-route",
            detector.onFix(
                distanceFromRouteMeters = 40.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 5f,
                accuracyMeters = 5f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun stricterConfirmFixes_needsTwoFixesWhenHeadingStaysAligned() {
        val detector = OffRouteDetector(OffRouteTuning(confirmFixes = 2))

        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = thresholdMeters + 5.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 30f,
            ),
        )
        assertFalse("one noisy fix over the threshold is not enough with confirmFixes = 2", detector.isOffRoute)

        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = thresholdMeters + 5.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 30f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun stricterConfirmFixes_resetsTheConsecutiveCountWhenBackNearRoute() {
        val detector = OffRouteDetector(OffRouteTuning(confirmFixes = 2))

        assertFalse(detector.onFix(thresholdMeters + 5.0, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertFalse(detector.onFix(0.5, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertFalse(detector.onFix(thresholdMeters + 5.0, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun stricterConfirmFixes_stillConfirmsAtOnceWhenHeadingDiverges() {
        val detector = OffRouteDetector(OffRouteTuning(confirmFixes = 2))

        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = thresholdMeters + 1.0,
                headingDegrees = 90f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun divergingHeading_confirmsOffRouteOnTheFirstFixBeyondThreshold() {
        val detector = OffRouteDetector()

        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = thresholdMeters + 0.5,
                headingDegrees = 90f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun divergingHeading_handlesTheWrapAroundNorth() {
        val detector = OffRouteDetector(OffRouteTuning(confirmFixes = 2))

        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = thresholdMeters + 1.0,
                headingDegrees = 300f,
                routeHeadingDegrees = 10.0,
                speedMph = 20f,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun headingCheck_ignoresLowSpeedMissingHeadingAndSmallAngles() {
        val stricter = OffRouteTuning(confirmFixes = 2)

        assertFalse(OffRouteDetector(stricter).onFix(thresholdMeters + 5.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 2f))
        assertFalse(OffRouteDetector(stricter).onFix(thresholdMeters + 5.0, headingDegrees = null, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertFalse(OffRouteDetector(stricter).onFix(thresholdMeters + 5.0, headingDegrees = 90f, routeHeadingDegrees = null, speedMph = 20f))
        assertFalse(OffRouteDetector(stricter).onFix(thresholdMeters + 5.0, headingDegrees = 35f, routeHeadingDegrees = 0.0, speedMph = 20f))
    }

    @Test
    fun divergingHeadingInsideThreshold_doesNotConfirm() {
        val detector = OffRouteDetector()

        assertFalse(detector.onFix(thresholdMeters - 0.1, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun coarseFix_isIgnored() {
        val detector = OffRouteDetector()

        assertFalse(detector.onFix(thresholdMeters + 50.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 250f))
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun coarseFix_doesNotReplacePreviousGoodDistance() {
        val detector = OffRouteDetector()

        assertFalse(detector.onFix(0.5, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f))
        // A dropped coarse fix must not become the distance the next good fix is compared with.
        assertFalse(detector.onFix(9.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 150f))
        assertTrue(
            "the next good fix grows from the last good fix and turns away from the route",
            detector.onFix(6.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 8f),
        )
    }

    @Test
    fun confirmedOffRoute_staysLatchedUntilReset() {
        val detector = OffRouteDetector()

        assertTrue(detector.onFix(thresholdMeters + 1.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f))
        assertTrue("coming near the old route must not clear a confirmed off-route", detector.onFix(0.0, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f))

        detector.reset()

        assertFalse(detector.isOffRoute)
        assertFalse(detector.onFix(thresholdMeters - 0.1, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f))
    }

    @Test
    fun turnPointPassedWhileHeadingStraight_confirmsUnderDistanceThreshold() {
        val detector = OffRouteDetector()
        val distance = 8.0
        assertTrue("the test fix is inside the 50 ft fallback", distance < thresholdMeters)

        val confirmed = detector.onFix(
            distanceFromRouteMeters = distance,
            // At the corner the nearest route bearing is still the incoming road, north.
            headingDegrees = 0f,
            routeHeadingDegrees = 0.0,
            speedMph = 20f,
            accuracyMeters = 5f,
            maneuverOvershootMeters = 8.0,
            maneuverEntryHeadingDegrees = 0.0,
            maneuverExitHeadingDegrees = 90.0,
        )

        assertTrue("going straight past a right turn must confirm at once, even at 8 m", confirmed)
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun turnMiss_confirmsEvenWithStricterConfirmFixes() {
        val detector = OffRouteDetector(OffRouteTuning(confirmFixes = 2))

        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = 8.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun turnMiss_ignoresLowSpeed() {
        val detector = OffRouteDetector()
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 0.5,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -10.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertFalse(
            "below 5 mph the same fix must not confirm",
            detector.onFix(
                distanceFromRouteMeters = 8.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 4f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertTrue(
            "at 5 mph the turn miss confirms",
            detector.onFix(
                distanceFromRouteMeters = 8.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 5f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
    }

    @Test
    fun turnMiss_ignoresCoarseFix() {
        val detector = OffRouteDetector()

        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 8.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 150f,
                maneuverOvershootMeters = 8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
    }

    @Test
    fun cityFixAfterTurn_withModerateAccuracy65m_stillConfirms() {
        val detector = OffRouteDetector()

        assertTrue(
            "a 65 m city fix after a turn is valid and must not be dropped",
            detector.onFix(
                distanceFromRouteMeters = 8.0,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 65f,
                maneuverOvershootMeters = 8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
    }

    @Test
    fun turnPointPassedWhileTurningOntoExitRoad_staysOnRoute() {
        val detector = OffRouteDetector()

        // Near the end of a left turn the lane sits a little past the centerline, heading is
        // already close to the exit road.
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 4.0,
                headingDegrees = 80f,
                routeHeadingDegrees = 0.0,
                speedMph = 15f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 2.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun normalTurnMidCorner_staysOnRouteEvenWhenDistanceGrows() {
        val detector = OffRouteDetector()
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 0.5,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -10.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        // Mid-turn: heading 45 degrees, about 3 m from the old line, with 1.5 m of GPS noise past
        // the corner plane along the incoming road.
        assertFalse(
            "a normal right turn must not count as off-route",
            detector.onFix(
                distanceFromRouteMeters = 3.0,
                headingDegrees = 45f,
                routeHeadingDegrees = 0.0,
                speedMph = 15f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 1.5,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun leavingRouteUnderThreshold_confirmsWhenDistanceGrowsAndHeadingDiverges() {
        val detector = OffRouteDetector()
        assertFalse(detector.onFix(0.5, headingDegrees = 0f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f))
        val distance = 6.0
        assertTrue("the test fix is inside the 50 ft fallback", distance < thresholdMeters)

        assertTrue(
            "turning off the route confirms at once under 50 ft when distance grows and heading diverges",
            detector.onFix(distance, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun headingDivergenceWithoutGrowingDistance_staysOnRouteUntilDistanceGrows() {
        val detector = OffRouteDetector()

        assertFalse(
            "the first fix has no previous distance to grow from",
            detector.onFix(8.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f),
        )
        assertFalse(
            "a fix that does not grow the distance from the route stays on route",
            detector.onFix(7.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f),
        )
        assertTrue(
            "the next fix that grows the distance confirms at once",
            detector.onFix(9.0, headingDegrees = 90f, routeHeadingDegrees = 0.0, speedMph = 20f, accuracyMeters = 5f),
        )
    }

    @Test
    fun nearTurn_turningWrongWayOutsideArc_confirmsAtOnce() {
        val detector = OffRouteDetector()
        // Approaching a right turn 12 m before the corner.
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 0.5,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -12.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        // Turning left instead of right: 90 degrees outside the right-turn arc, still under 50 ft.
        assertTrue(
            detector.onFix(
                distanceFromRouteMeters = 5.0,
                headingDegrees = 270f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -8.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertTrue(detector.isOffRoute)
    }

    @Test
    fun nearTurn_headingInsideArcIsNotAway() {
        val detector = OffRouteDetector()
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 0.5,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -15.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertFalse(
            "a heading between the incoming and outgoing road is a normal turn in progress",
            detector.onFix(
                distanceFromRouteMeters = 5.0,
                headingDegrees = 45f,
                routeHeadingDegrees = 0.0,
                speedMph = 20f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -5.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 90.0,
            ),
        )
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun nearUTurn_passingTurnPointAlongIncomingRoad_doesNotConfirmImmediately() {
        val detector = OffRouteDetector()
        assertFalse(
            detector.onFix(
                distanceFromRouteMeters = 0.5,
                headingDegrees = 0f,
                routeHeadingDegrees = 0.0,
                speedMph = 15f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = -5.0,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 180.0,
            ),
        )
        assertFalse(
            "a U-turn sweeps past its turn point, so it must not confirm at once",
            detector.onFix(
                distanceFromRouteMeters = 3.0,
                headingDegrees = 25f,
                routeHeadingDegrees = 0.0,
                speedMph = 12f,
                accuracyMeters = 5f,
                maneuverOvershootMeters = 2.5,
                maneuverEntryHeadingDegrees = 0.0,
                maneuverExitHeadingDegrees = 180.0,
            ),
        )
        assertFalse(detector.isOffRoute)
    }

    @Test
    fun turnArc_measuresDegreesOutsideTheTurn() {
        assertEquals(0.0, degreesOutsideTurnArc(0.0, 90.0, 45.0), 1e-9)
        assertEquals(90.0, degreesOutsideTurnArc(0.0, 90.0, 270.0), 1e-9)
        assertEquals(45.0, degreesOutsideTurnArc(0.0, 90.0, 135.0), 1e-9)
        assertEquals(0.0, degreesOutsideTurnArc(0.0, 270.0, 315.0), 1e-9)
        assertEquals(45.0, degreesOutsideTurnArc(0.0, 270.0, 45.0), 1e-9)
    }
}
