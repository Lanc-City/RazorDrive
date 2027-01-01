package com.razor.drive.ui.map

import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.MapViewMode
import com.razor.drive.model.approach
import com.razor.drive.model.isCloseTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraControllerTest {

    private val here = GeoPoint(37.7749, -122.4194)
    private val moved = GeoPoint(37.7800, -122.4100)
    private val elsewhere = GeoPoint(40.7128, -74.0060)

    private fun newController() = CameraController(
        CameraTuning(defaultBrowsingPose = CameraPose(here, zoom = 15.5, tilt = 0.0, bearing = 0.0)),
    )

    @Test
    fun beforeAnyFix_cameraIsFlatNorthUpAtDefaultPose() {
        val pose = newController().desiredPose
        assertEquals(here, pose.target)
        assertEquals(15.5, pose.zoom, 0.0)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
    }

    @Test
    fun freeDriveFix_usesCloseUp3DHeadingUpViewEvenWhenStopped() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 120f))

        val pose = controller.desiredPose
        assertEquals("free driving uses the 3D driving view with a fix", CameraMode.DRIVING, controller.mode)
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(120.0, pose.bearing, 1e-9)
        assertEquals("the city zoom is the close-up Waze scale", 18.2, pose.zoom, 1e-9)
        assertTrue("the puck uses the lower driving anchor in free drive", controller.anchorsPuck)
    }

    @Test
    fun drivingSpeed_switchesToTiltedHeadingUpView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 10f, headingDegrees = 405f))

        val pose = controller.desiredPose
        assertEquals(CameraMode.DRIVING, controller.mode)
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(45.0, pose.bearing, 1e-9)
        assertEquals(18.015385, pose.zoom, 1e-6)
    }

    @Test
    fun drivingZoom_staysCloseInTheCityAndCapsOnTheHighway() {
        val tuning = CameraTuning()
        assertEquals("city / stopped zoom", 18.2, tuning.drivingZoomFor(0f), 1e-9)
        assertEquals(18.015385, tuning.drivingZoomFor(10f), 1e-6)
        assertEquals("city approach zoom", 17.553846, tuning.drivingZoomFor(35f), 1e-6)
        assertEquals("highway zoom", 17.0, tuning.drivingZoomFor(65f), 1e-9)
        assertEquals("zooming out is capped at highway speed", 17.0, tuning.drivingZoomFor(95f), 1e-9)
        assertEquals("zoom never pulls back past the highway cap", 17.0, tuning.drivingZoomFor(140f), 1e-9)
    }

    @Test
    fun drivingTuning_matchesTheWazeFramingRanges() {
        val tuning = CameraTuning()

        assertTrue("tilt stays in 50..60 degrees, was ${tuning.drivingTilt}", tuning.drivingTilt in 50.0..60.0)
        assertTrue("city zoom stays in 18.0..18.5, was ${tuning.drivingZoomSlow}", tuning.drivingZoomSlow in 18.0..18.5)
        assertTrue("highway zoom stays in 16.8..17.2, was ${tuning.drivingZoomFast}", tuning.drivingZoomFast in 16.8..17.2)
        assertTrue(
            "navigation zoom boost is 0.5..1.0 levels, was ${tuning.navigationZoomBoost}",
            tuning.navigationZoomBoost in 0.5..1.0,
        )
        assertEquals("navigation city zoom is slightly closer", 18.9, tuning.navigationZoomFor(0f), 1e-9)
        assertEquals("navigation highway zoom is slightly closer", 17.7, tuning.navigationZoomFor(65f), 1e-9)
        assertTrue(
            "minimum driving zoom is about 16.5, was ${CameraTuning.MIN_DRIVING_ZOOM}",
            CameraTuning.MIN_DRIVING_ZOOM in 16.4..16.6,
        )
        assertTrue("the highway zoom-out is capped at the minimum driving zoom", tuning.drivingZoomFast >= CameraTuning.MIN_DRIVING_ZOOM)
        assertEquals("the puck keeps the lower driving anchor", 0.72, tuning.drivingAnchorFraction, 1e-9)
        assertEquals("the puck keeps the left-shifted driving anchor", 0.46, tuning.drivingLateralAnchorFraction, 1e-9)
        assertTrue("the highway view stays close at 65 mph", tuning.drivingZoomFor(65f) >= 16.8)
        assertTrue("the highway view stays close at 140 mph", tuning.drivingZoomFor(140f) >= 16.8)
    }

    @Test
    fun drivingViewportPadding_putsThePuckLowAndLeftOfTheBottomRightHud() {
        val tuning = CameraTuning()
        val width = 540
        val height = 1200

        val padding = drivingViewportPadding(width, height, tuning)

        assertEquals("no left padding", 0, padding[0])
        assertEquals("no bottom padding", 0, padding[3])
        assertTrue("top padding pushes the puck down", padding[1] > 0)
        assertTrue("right padding moves the puck left of the bottom-right HUD", padding[2] > 0)
        val anchorX = (width - padding[2]) / 2.0
        val anchorY = padding[1] + (height - padding[1]) / 2.0
        assertEquals(width * tuning.drivingLateralAnchorFraction, anchorX, 1.0)
        assertEquals(height * tuning.drivingAnchorFraction, anchorY, 1.0)
        assertTrue("the puck sits in the lower part of the viewport", anchorY > height * 0.70)
        assertTrue("the puck stays above the bottom UI band", anchorY < height * 0.80)
        assertTrue("the puck sits left of the centered HUD cluster", anchorX < width * 0.48)

        // Browsing and overviews use no padding, so the target stays in the middle of the map.
        val none = drivingViewportPadding(0, 0, tuning)
        assertEquals(listOf(0, 0, 0, 0), none.toList())
    }

    @Test
    fun drivingPose_usesCloseUpZoomWhenStoppedAndTiltedHeadingUpView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 20f, isNavigating = true))

        val pose = controller.desiredPose
        assertEquals(18.9, pose.zoom, 1e-9)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(20.0, pose.bearing, 1e-9)
    }

    @Test
    fun activeNavigation_zoomsCloserThanFreeDriveByTheTuningBoost() {
        val tuning = CameraTuning()
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f))
        val freeCity = controller.desiredPose.zoom

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = true))
        val navCity = controller.desiredPose.zoom
        assertEquals("active navigation zooms in by the boost", freeCity + tuning.navigationZoomBoost, navCity, 1e-9)
        assertTrue("boost is 0.5..1.0 zoom levels", navCity - freeCity in 0.5..1.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 40f, headingDegrees = 90f))
        val freeAtSpeed = controller.desiredPose.zoom
        controller.onDriveState(DriveState(fix = moved, speedMph = 40f, headingDegrees = 90f, isNavigating = true))
        assertEquals(
            "active navigation stays closer at speed too",
            freeAtSpeed + tuning.navigationZoomBoost,
            controller.desiredPose.zoom,
            1e-9,
        )
    }

    @Test
    fun activeNavigation_withAutoZoomOff_staysCloserAtTheFixedZoom() {
        val tuning = CameraTuning()
        val controller = newController()
        controller.setAutoZoom(false)
        controller.onDriveState(DriveState(fix = moved, speedMph = 40f, headingDegrees = 90f, isNavigating = true))

        assertEquals(tuning.drivingZoomSlow + tuning.navigationZoomBoost, controller.desiredPose.zoom, 1e-9)
    }

    @Test
    fun freeDriveFollowTicks_neverFlattenOrPullBackOnSpeedOrBearing() {
        val tuning = CameraTuning()
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 25f, headingDegrees = 20f))
        val started = controller.transitionId

        // Follow ticks at many speeds and bearings: slow traffic, a stop, then highway speed.
        val ticks = listOf(
            DriveState(fix = moved, speedMph = 8f, headingDegrees = 30f),
            DriveState(fix = moved, speedMph = 3f, headingDegrees = 40f),
            DriveState(fix = moved, speedMph = 0f, headingDegrees = 45f),
            DriveState(fix = moved, speedMph = 12f, headingDegrees = 50f),
            DriveState(fix = moved, speedMph = 40f, headingDegrees = 60f),
            DriveState(fix = moved, speedMph = 70f, headingDegrees = 70f),
            DriveState(fix = moved, speedMph = 95f, headingDegrees = 80f),
        )
        ticks.forEach { tick ->
            controller.onDriveState(tick)
            val pose = controller.desiredPose
            assertEquals("speed ${tick.speedMph}: free drive stays in the driving view", CameraMode.DRIVING, controller.mode)
            assertEquals("speed ${tick.speedMph}: pitch stays 55 degrees", 55.0, pose.tilt, 0.0)
            assertEquals("speed ${tick.speedMph}: bearing follows the heading", tick.headingDegrees.toDouble(), pose.bearing, 1e-9)
            assertEquals("speed ${tick.speedMph}: target follows the puck", moved, pose.target)
            assertEquals("speed ${tick.speedMph}: zoom uses the close band", tuning.drivingZoomFor(tick.speedMph), pose.zoom, 1e-9)
            assertTrue("speed ${tick.speedMph}: zoom stays in the 17.0..18.2 band", pose.zoom in 17.0..18.2)
            assertTrue("speed ${tick.speedMph}: the lower puck anchor stays on", controller.anchorsPuck)
            assertEquals("speed ${tick.speedMph}: speed and follow ticks are not transitions", started, controller.transitionId)
        }
        assertEquals("at 40 mph the city zoom is still close", 17.461538, tuning.drivingZoomFor(40f), 1e-6)
    }

    @Test
    fun anchorsPuck_isTrueInFreeDriveAndNavigationAndFalseForOverview() {
        val controller = newController()
        assertFalse("browsing before a fix keeps the puck centered", controller.anchorsPuck)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 0f))
        assertTrue("free-drive follow mode uses the lower puck anchor", controller.anchorsPuck)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 0f, isNavigating = true))
        assertTrue("navigation uses the lower puck anchor", controller.anchorsPuck)

        controller.showOverview(CameraPose(target = elsewhere, zoom = 11.0, tilt = 0.0, bearing = 0.0))
        assertTrue(controller.isOverview)
        assertFalse("overviews use the plain screen center", controller.anchorsPuck)

        controller.recenter()
        assertFalse(controller.isOverview)
        assertTrue(controller.anchorsPuck)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 0f, isNavigating = false))
        assertTrue("free drive after navigation keeps the lower puck anchor", controller.anchorsPuck)
    }

    @Test
    fun startingToDrive_clearsOverviewAndAnchorsPuckAgain() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        controller.showOverview(CameraPose(target = elsewhere, zoom = 11.0, tilt = 0.0, bearing = 0.0))
        assertTrue(controller.isOverview)
        assertFalse(controller.anchorsPuck)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 20f))

        assertEquals(CameraMode.DRIVING, controller.mode)
        assertFalse(controller.isOverview)
        assertTrue(controller.isFollowing)
        assertTrue(controller.anchorsPuck)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(20.0, pose.bearing, 1e-9)
    }

    @Test
    fun speedDipsBelowExitThreshold_stayIn3DDrivingView() {
        val tuning = CameraTuning()
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 12f, headingDegrees = 35f))
        assertEquals(CameraMode.DRIVING, controller.mode)

        listOf(8f, 6.5f, 5.9f, 0f, 3f).forEach { speed ->
            controller.onDriveState(DriveState(fix = moved, speedMph = speed, headingDegrees = 35f))
            val pose = controller.desiredPose
            assertEquals("speed $speed keeps the driving view", CameraMode.DRIVING, controller.mode)
            assertEquals("speed $speed keeps the 55 degree pitch", 55.0, pose.tilt, 0.0)
            assertEquals("speed $speed stays heading-up", 35.0, pose.bearing, 1e-9)
            assertEquals("speed $speed uses the close-up zoom", tuning.drivingZoomFor(speed), pose.zoom, 1e-9)
            assertTrue("speed $speed keeps the lower puck anchor", controller.anchorsPuck)
        }
    }

    @Test
    fun navigating_forcesDrivingViewEvenWhenStopped() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = true))

        assertEquals(CameraMode.DRIVING, controller.mode)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(90.0, pose.bearing, 0.0)
        assertEquals(18.9, pose.zoom, 1e-9)
    }

    @Test
    fun endingNavigationWhileStopped_keeps3DDrivingView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = true))

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = false))

        assertEquals(CameraMode.DRIVING, controller.mode)
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(90.0, pose.bearing, 1e-9)
        assertEquals(18.2, pose.zoom, 1e-9)
        assertTrue(controller.anchorsPuck)
    }

    @Test
    fun panDuringNavigation_recenterReturnsTo3DHeadingUpView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 135f, isNavigating = true))
        controller.onUserGesture(CameraPose(elsewhere, 12.0, 0.0, 0.0))
        assertFalse(controller.isFollowing)

        controller.recenter()

        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(CameraMode.DRIVING, controller.mode)
        assertEquals(moved, pose.target)
        assertEquals(18.9, pose.zoom, 0.0)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(135.0, pose.bearing, 0.0)
    }

    @Test
    fun startingNavigation_reengagesFollowingAndClearsOverview() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 45f))
        controller.showOverview(CameraPose(target = elsewhere, zoom = 11.0, tilt = 0.0, bearing = 0.0))
        assertTrue(controller.isOverview)
        assertFalse(controller.isFollowing)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 50f, isNavigating = true))

        assertTrue(controller.isFollowing)
        assertFalse(controller.isOverview)
        assertTrue(controller.anchorsPuck)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(50.0, pose.bearing, 1e-9)
    }

    @Test
    fun withoutFix_cameraNeverEntersDrivingMode() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = null, speedMph = 65f, headingDegrees = 10f, isNavigating = true))

        assertEquals(CameraMode.BROWSING, controller.mode)
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun userGestureAtRest_stopsFollowingUntilRecenterReturnsTo3D() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f, headingDegrees = 0f))
        val free = CameraPose(target = elsewhere, zoom = 12.0, tilt = 20.0, bearing = 45.0)

        controller.onUserGesture(free)
        controller.onUserCameraSettled(free)
        assertFalse(controller.isFollowing)

        controller.onDriveState(DriveState(fix = here, speedMph = 2f, headingDegrees = 0f))
        assertEquals("a gesture keeps the camera where the user left it", free, controller.desiredPose)

        controller.recenter()
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(here, pose.target)
        assertEquals(
            "recenter returns to the close-up city zoom",
            CameraTuning().drivingZoomFor(2f),
            pose.zoom,
            1e-9,
        )
        assertEquals("recenter returns to the 55 degree pitch", 55.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 1e-9)
        assertTrue(controller.anchorsPuck)
    }

    @Test
    fun userGestureWhileDriving_freesCameraAndRecenterRestores3DView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 30f, headingDegrees = 180f))
        val free = CameraPose(target = here, zoom = 13.5, tilt = 20.0, bearing = 45.0)

        controller.onUserGesture(free)
        controller.onUserCameraSettled(free.copy(zoom = 13.0))
        controller.onDriveState(DriveState(fix = moved, speedMph = 35f, headingDegrees = 190f))

        assertEquals(CameraMode.DRIVING, controller.mode)
        assertFalse(controller.isFollowing)
        assertEquals(13.0, controller.desiredPose.zoom, 0.0)

        controller.recenter()
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(190.0, pose.bearing, 0.0)
        assertEquals("35 mph zoom", 17.553846, pose.zoom, 1e-6)
    }

    @Test
    fun acceleratingFromRest_reengagesFollowing() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        controller.onUserGesture(CameraPose(elsewhere, 12.0, 0.0, 0.0))
        assertFalse(controller.isFollowing)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 10f))
        assertEquals(CameraMode.DRIVING, controller.mode)
        assertTrue(controller.isFollowing)
        assertTrue(controller.anchorsPuck)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(17.738462, pose.zoom, 1e-6)
    }

    @Test
    fun speedDropWhileFollowing_keeps3DDrivingView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 10f))
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 10f))

        assertEquals(CameraMode.DRIVING, controller.mode)
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(10.0, pose.bearing, 1e-9)
        assertEquals(18.2, pose.zoom, 1e-9)
    }

    @Test
    fun transitionId_ignoresSpeedTicksAndChangesOnFollowReengagement() {
        val controller = newController()
        val base = controller.transitionId

        controller.onDriveState(DriveState(fix = here, speedMph = 3f))
        assertEquals("first real fix eases in", base + 1, controller.transitionId)

        controller.onDriveState(DriveState(fix = here, speedMph = 4f))
        assertEquals(base + 1, controller.transitionId)

        // Speed changes and follow ticks are not transitions while following.
        controller.onDriveState(DriveState(fix = here, speedMph = 20f))
        assertEquals(base + 1, controller.transitionId)
        controller.onDriveState(DriveState(fix = here, speedMph = 22f))
        assertEquals(base + 1, controller.transitionId)
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        assertEquals(base + 1, controller.transitionId)

        // A driver who panned while slow is re-engaged when driving at speed begins again.
        controller.onUserGesture(CameraPose(elsewhere, 12.0, 0.0, 0.0))
        assertEquals(base + 1, controller.transitionId)
        controller.onDriveState(DriveState(fix = here, speedMph = 20f))
        assertEquals("driving begins and re-engages following", base + 2, controller.transitionId)
        controller.onDriveState(DriveState(fix = here, speedMph = 24f))
        assertEquals(base + 2, controller.transitionId)

        // Overview and recenter are transitions too.
        controller.showOverview(CameraPose(target = elsewhere, zoom = 11.0, tilt = 0.0, bearing = 0.0))
        assertEquals(base + 3, controller.transitionId)
        controller.recenter()
        assertEquals(base + 4, controller.transitionId)
    }

    @Test
    fun firstRealFix_replacesDefaultViewWithDeviceLocation() {
        val controller = newController()
        assertEquals(here, controller.desiredPose.target)
        val device = GeoPoint(48.8584, 2.2945)

        controller.onDriveState(DriveState(fix = device, speedMph = 0f))

        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(device, pose.target)
        assertEquals(18.2, pose.zoom, 0.0)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
    }

    @Test
    fun userGestureAfterRealFix_recenterReturnsToRealFix() {
        val controller = newController()
        val device = GeoPoint(48.8584, 2.2945)
        controller.onDriveState(DriveState(fix = device, speedMph = 0f))
        controller.onUserGesture(CameraPose(elsewhere, 12.0, 0.0, 0.0))

        controller.recenter()

        assertTrue(controller.isFollowing)
        assertEquals(device, controller.desiredPose.target)
    }

    @Test
    fun showOverview_stopsFollowingAndUsesFlatNorthUpPose() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        val base = controller.transitionId
        val overview = CameraPose(target = elsewhere, zoom = 11.0, tilt = 30.0, bearing = 45.0)

        controller.showOverview(overview)

        assertFalse(controller.isFollowing)
        assertTrue(controller.isOverview)
        assertEquals(base + 1, controller.transitionId)
        val pose = controller.desiredPose
        assertEquals(elsewhere, pose.target)
        assertEquals(11.0, pose.zoom, 0.0)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
    }

    @Test
    fun showOverview_poseIsKeptForDriveUpdatesAndRecenterReturnsToDriver() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        controller.showOverview(CameraPose(target = elsewhere, zoom = 11.0, tilt = 0.0, bearing = 0.0))

        controller.onDriveState(DriveState(fix = moved, speedMph = 3f))
        assertEquals(elsewhere, controller.desiredPose.target)
        assertFalse(controller.isFollowing)

        controller.recenter()
        assertTrue(controller.isFollowing)
        assertEquals(moved, controller.desiredPose.target)
        assertEquals(
            "recenter returns to the close-up zoom for the current speed",
            CameraTuning().drivingZoomFor(3f),
            controller.desiredPose.zoom,
            1e-9,
        )
        assertEquals(55.0, controller.desiredPose.tilt, 0.0)
        assertEquals(0.0, controller.desiredPose.bearing, 0.0)
    }

    @Test
    fun stationaryAfterGesture_ignoresGlideSpeedJitterAndKeepsFreePose() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0.5f, headingDegrees = 0f))
        val free = CameraPose(target = elsewhere, zoom = 12.0, tilt = 0.0, bearing = 0.0)
        controller.onUserGesture(free)
        controller.onUserCameraSettled(free)

        // GPS jitter between fixes makes the smoothed puck glide fast while the device reports
        // under 1 mph.
        val deviceDrive = DriveState(fix = here, speedMph = 0.8f, headingDegrees = 0f)
        val jitterFrame = GlideFrame(coordinate = moved, headingDegrees = 40f, speedMph = 38f)
        val cameraDrive = cameraDriveState(deviceDrive, jitterFrame)

        assertEquals("the camera keeps the raw device speed", 0.8f, cameraDrive.speedMph, 0f)
        assertEquals("the camera still aims at the glided puck position", moved, cameraDrive.fix)
        assertEquals(40f, cameraDrive.headingDegrees)

        controller.onDriveState(cameraDrive)
        assertFalse("glide pace at rest must not re-engage following", controller.isFollowing)
        assertEquals("the camera stays where the user left it", free, controller.desiredPose)

        // Further stationary updates, with or without a glide frame, keep the camera free.
        listOf(0f, 1f, 0.4f).forEach { speed ->
            val drive = DriveState(fix = here, speedMph = speed, headingDegrees = 0f)
            controller.onDriveState(drive)
            assertFalse("speed $speed keeps following off", controller.isFollowing)
            assertEquals(free, controller.desiredPose)
            assertEquals(drive, cameraDriveState(drive, null))
        }
    }

    @Test
    fun drivingAtDeviceSpeedAfterGesture_reengagesEvenWhenGlidePaceIsLow() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f, headingDegrees = 0f))
        val free = CameraPose(target = elsewhere, zoom = 12.0, tilt = 0.0, bearing = 0.0)
        controller.onUserGesture(free)
        controller.onUserCameraSettled(free)

        val deviceDrive = DriveState(fix = here, speedMph = 14f, headingDegrees = 90f)
        val slowFrame = GlideFrame(coordinate = moved, headingDegrees = 90f, speedMph = 2f)

        controller.onDriveState(cameraDriveState(deviceDrive, slowFrame))

        assertTrue("starting to drive at device speed re-engages following", controller.isFollowing)
        assertEquals(moved, controller.desiredPose.target)
        assertEquals(90.0, controller.desiredPose.bearing, 1e-9)
    }

    @Test
    fun threeDMode_keepsTiltedPitchEvenWhenStoppedAndZoomedOut() {
        val controller = CameraController(CameraTuning(autoTiltMinZoom = 19.0))
        controller.setViewMode(MapViewMode.THREE_D)
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 30f))

        assertEquals(55.0, controller.desiredPose.tilt, 0.0)
        assertEquals(18.2, controller.desiredPose.zoom, 1e-9)

        controller.onDriveState(DriveState(fix = moved, speedMph = 70f, headingDegrees = 30f))
        assertEquals("3D stays tilted even when the zoom is below the Auto threshold", 55.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun twoDMode_keepsFlatPitchInFreeDriveAndActiveGuidance() {
        val controller = newController()
        controller.setViewMode(MapViewMode.TWO_D)

        controller.onDriveState(DriveState(fix = moved, speedMph = 35f, headingDegrees = 120f))
        assertEquals(CameraMode.DRIVING, controller.mode)
        assertEquals("free drive stays flat", 0.0, controller.desiredPose.tilt, 0.0)
        assertEquals(120.0, controller.desiredPose.bearing, 1e-9)
        assertEquals("speed-based zoom still works in 2D", 17.553846, controller.desiredPose.zoom, 1e-6)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 120f, isNavigating = true))
        assertEquals("guidance stays flat", 0.0, controller.desiredPose.tilt, 0.0)
        assertEquals(120.0, controller.desiredPose.bearing, 1e-9)
        assertEquals(18.9, controller.desiredPose.zoom, 1e-9)

        controller.onDriveState(DriveState(fix = moved, speedMph = 65f, headingDegrees = 120f, isNavigating = true))
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)
        assertEquals("guidance uses the close highway zoom", 17.7, controller.desiredPose.zoom, 1e-9)
    }

    @Test
    fun autoMode_tiltsWhileDrivingOrNavigatingAndFlattensAtRest() {
        val controller = newController()
        controller.setViewMode(MapViewMode.AUTO)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 45f))
        assertEquals("stopped free drive is flat", 0.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 45f))
        assertEquals("driving at speed tilts to 3D", 55.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 45f))
        assertEquals("stopping flattens the map again", 0.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 45f, isNavigating = true))
        assertEquals("active guidance tilts even when stopped", 55.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 45f, isNavigating = false))
        assertEquals("ending navigation while stopped flattens", 0.0, controller.desiredPose.tilt, 0.0)

        val browsing = newController()
        browsing.setViewMode(MapViewMode.AUTO)
        assertEquals("browsing before a fix stays flat", 0.0, browsing.desiredPose.tilt, 0.0)
    }

    @Test
    fun autoMode_flattensWhenTheFollowingZoomIsZoomedOut() {
        val controller = CameraController(CameraTuning(autoTiltMinZoom = 18.0))
        controller.setViewMode(MapViewMode.AUTO)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 10f))
        assertTrue("test setup must actually be zoomed out", controller.desiredPose.zoom < 18.0)
        assertEquals("driving at a zoomed-out level stays flat", 0.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 10f, isNavigating = true))
        assertTrue(controller.desiredPose.zoom >= 18.0)
        assertEquals("at a close zoom active guidance tilts", 55.0, controller.desiredPose.tilt, 0.0)

        controller.onDriveState(DriveState(fix = moved, speedMph = 65f, headingDegrees = 10f, isNavigating = true))
        assertTrue(controller.desiredPose.zoom < 18.0)
        assertEquals("zooming out in active guidance flattens", 0.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun autoMode_doesNotOverrideManualPanOrZoomLock() {
        val controller = newController()
        controller.setViewMode(MapViewMode.AUTO)
        controller.onDriveState(DriveState(fix = moved, speedMph = 30f, headingDegrees = 180f))
        assertEquals(55.0, controller.desiredPose.tilt, 0.0)

        val free = CameraPose(target = here, zoom = 12.0, tilt = 0.0, bearing = 45.0)
        controller.onUserGesture(free)
        controller.onUserCameraSettled(free)

        controller.onDriveState(DriveState(fix = moved, speedMph = 35f, headingDegrees = 190f))
        assertEquals("a manual pan or zoom stays free while driving", free, controller.desiredPose)
        controller.onDriveState(DriveState(fix = moved, speedMph = 2f, headingDegrees = 190f))
        assertEquals("Auto never flattens or tilts a locked free pose", free, controller.desiredPose)

        controller.setViewMode(MapViewMode.TWO_D)
        assertEquals("changing the view mode does not break the manual camera lock", free, controller.desiredPose)
        controller.setViewMode(MapViewMode.THREE_D)
        assertEquals(free, controller.desiredPose)

        controller.recenter()
        assertTrue(controller.isFollowing)
        assertEquals("recenter applies the selected view mode", 55.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun browseTo_staysFreeAtClusterPoseUntilRecenter() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 30f, headingDegrees = 90f))
        assertTrue(controller.isFollowing)

        val clusterPose = CameraPose(target = elsewhere, zoom = 15.0, tilt = 55.0, bearing = 90.0)
        controller.browseTo(clusterPose)
        assertFalse("a cluster tap pauses following", controller.isFollowing)
        assertEquals(clusterPose, controller.desiredPose)

        controller.onDriveState(DriveState(fix = moved, speedMph = 30f, headingDegrees = 92f))
        assertEquals("the cluster zoom stays free while driving", clusterPose, controller.desiredPose)

        controller.recenter()
        assertTrue(controller.isFollowing)
        assertEquals(moved, controller.desiredPose.target)
    }

    @Test
    fun modeChange_appliesImmediatelyWithoutWaitingForANewFix() {
        val controller = newController()
        controller.setViewMode(MapViewMode.AUTO)
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 20f))
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)

        controller.setViewMode(MapViewMode.THREE_D)
        assertEquals("switching to 3D tilts at once", 55.0, controller.desiredPose.tilt, 0.0)

        controller.setViewMode(MapViewMode.TWO_D)
        assertEquals("switching to 2D flattens at once", 0.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun autoZoom_isIndependentOfTheSelectedViewMode() {
        val tuning = CameraTuning()
        DriveState(fix = moved, speedMph = 65f, headingDegrees = 90f, isNavigating = true).let { fast ->
            MapViewMode.entries.forEach { mode ->
                val controller = newController()
                controller.setViewMode(mode)
                controller.setAutoZoom(true)
                controller.onDriveState(fast)
                assertEquals("$mode uses speed-based highway zoom", tuning.navigationZoomFor(65f), controller.desiredPose.zoom, 1e-9)

                controller.setAutoZoom(false)
                assertEquals(
                    "$mode keeps the fixed close navigation zoom when Auto zoom is off",
                    tuning.drivingZoomSlow + tuning.navigationZoomBoost,
                    controller.desiredPose.zoom,
                    1e-9,
                )
                assertEquals("turning Auto zoom off does not change the view mode", mode, controller.viewMode)

                controller.setAutoZoom(true)
                controller.setViewMode(MapViewMode.TWO_D)
                assertEquals("2D still uses speed-based navigation zoom when Auto zoom is on", tuning.navigationZoomFor(65f), controller.desiredPose.zoom, 1e-9)
                assertEquals(0.0, controller.desiredPose.tilt, 0.0)
            }
        }
    }

    @Test
    fun approach_turnsHeadingTheShortWay() {
        val from = CameraPose(here, zoom = 15.0, tilt = 0.0, bearing = 350.0)
        val goal = from.copy(bearing = 10.0)

        val halfway = from.approach(goal, 0.5f)
        assertEquals(0.0, halfway.bearing, 1e-9)
        assertFalse(from.isCloseTo(goal))
        assertTrue(goal.approach(goal, 0.5f).isCloseTo(goal))
    }

    @Test
    fun approach_convergesToGoalAndEasesTilt() {
        val goal = CameraPose(moved, zoom = 17.0, tilt = 55.0, bearing = 90.0)
        var pose = CameraPose(here, zoom = 15.5, tilt = 0.0, bearing = 0.0)

        val first = pose.approach(goal, 0.05f)
        assertTrue(first.tilt > 0.0 && first.tilt < goal.tilt)

        repeat(300) { pose = pose.approach(goal, 0.05f) }
        assertTrue(pose.isCloseTo(goal))
    }
}
