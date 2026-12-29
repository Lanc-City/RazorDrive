package com.razor.drive.ui.map

import com.razor.drive.model.CameraMode
import com.razor.drive.model.CameraPose
import com.razor.drive.model.DriveState
import com.razor.drive.model.GeoPoint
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
    fun stationaryFix_staysBrowsingAndFollowsFlat2D() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 4f, headingDegrees = 120f))

        val pose = controller.desiredPose
        assertEquals(CameraMode.BROWSING, controller.mode)
        assertEquals(moved, pose.target)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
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
        assertEquals(17.0, pose.zoom, 0.0)
    }

    @Test
    fun hysteresis_keepsDrivingUntilSpeedDropsBelowExitThreshold() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 12f))
        assertEquals(CameraMode.DRIVING, controller.mode)

        controller.onDriveState(DriveState(fix = moved, speedMph = 8f))
        assertEquals(CameraMode.DRIVING, controller.mode)

        controller.onDriveState(DriveState(fix = moved, speedMph = 6.5f))
        assertEquals(CameraMode.DRIVING, controller.mode)

        controller.onDriveState(DriveState(fix = moved, speedMph = 5.9f))
        assertEquals(CameraMode.BROWSING, controller.mode)
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)
        assertEquals(0.0, controller.desiredPose.bearing, 0.0)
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
    }

    @Test
    fun endingNavigationWhileStopped_easesBackToFlatBrowsing() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = true))

        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 90f, isNavigating = false))

        assertEquals(CameraMode.BROWSING, controller.mode)
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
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
        assertEquals(17.0, pose.zoom, 0.0)
        assertEquals(55.0, pose.tilt, 0.0)
        assertEquals(135.0, pose.bearing, 0.0)
    }

    @Test
    fun withoutFix_cameraNeverEntersDrivingMode() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = null, speedMph = 65f, headingDegrees = 10f, isNavigating = true))

        assertEquals(CameraMode.BROWSING, controller.mode)
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)
    }

    @Test
    fun userGestureInBrowsing_stopsFollowingUntilRecenter() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        val free = CameraPose(target = elsewhere, zoom = 12.0, tilt = 0.0, bearing = 0.0)

        controller.onUserGesture(free)
        assertFalse(controller.isFollowing)

        controller.onDriveState(DriveState(fix = here, speedMph = 2f))
        assertEquals(free, controller.desiredPose)

        controller.recenter()
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(here, pose.target)
        assertEquals(12.0, pose.zoom, 0.0)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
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
        assertEquals(17.0, pose.zoom, 0.0)
    }

    @Test
    fun enteringDriving_reengagesFollowing() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        controller.onUserGesture(CameraPose(elsewhere, 12.0, 0.0, 0.0))
        assertFalse(controller.isFollowing)

        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 10f))
        assertEquals(CameraMode.DRIVING, controller.mode)
        assertTrue(controller.isFollowing)
        assertEquals(moved, controller.desiredPose.target)
    }

    @Test
    fun leavingDrivingWhileFollowing_easesBackToFlatBrowseView() {
        val controller = newController()
        controller.onDriveState(DriveState(fix = moved, speedMph = 25f, headingDegrees = 10f))
        controller.onDriveState(DriveState(fix = moved, speedMph = 0f, headingDegrees = 10f))

        assertEquals(CameraMode.BROWSING, controller.mode)
        assertTrue(controller.isFollowing)
        val pose = controller.desiredPose
        assertEquals(moved, pose.target)
        assertEquals(0.0, pose.tilt, 0.0)
        assertEquals(0.0, pose.bearing, 0.0)
    }

    @Test
    fun transitionId_changesOnFirstFixAndOnModeChangeOnly() {
        val controller = newController()
        val base = controller.transitionId

        controller.onDriveState(DriveState(fix = here, speedMph = 3f))
        assertEquals("first real fix eases in", base + 1, controller.transitionId)

        controller.onDriveState(DriveState(fix = here, speedMph = 4f))
        assertEquals(base + 1, controller.transitionId)

        controller.onDriveState(DriveState(fix = here, speedMph = 20f))
        assertEquals(base + 2, controller.transitionId)

        controller.onDriveState(DriveState(fix = here, speedMph = 22f))
        assertEquals(base + 2, controller.transitionId)

        controller.onDriveState(DriveState(fix = here, speedMph = 0f))
        assertEquals(base + 3, controller.transitionId)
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
        assertEquals(15.5, pose.zoom, 0.0)
        assertEquals(0.0, pose.tilt, 0.0)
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
        assertEquals(15.5, controller.desiredPose.zoom, 0.0)
        assertEquals(0.0, controller.desiredPose.tilt, 0.0)
        assertEquals(0.0, controller.desiredPose.bearing, 0.0)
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
