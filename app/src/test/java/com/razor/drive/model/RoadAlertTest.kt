package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadAlertTest {

    private val here = GeoPoint(48.8584, 2.2945)

    @Test
    fun alertBounds_aroundCenterCoversRadiusAndContainsPoints() {
        val bounds = AlertBounds.around(here, 10_000.0)

        assertTrue(bounds.isValid)
        assertTrue(bounds.contains(here))
        assertTrue(bounds.contains(destinationPoint(here, 0.0, 9_500.0)))
        assertTrue(bounds.contains(destinationPoint(here, 90.0, 9_500.0)))
        assertTrue(bounds.contains(destinationPoint(here, 180.0, 9_500.0)))
        assertTrue(bounds.contains(destinationPoint(here, 270.0, 9_500.0)))
        assertFalse(bounds.contains(destinationPoint(here, 0.0, 10_500.0)))
        assertEquals(here.latitude, bounds.center.latitude, 1e-9)
        assertEquals(here.longitude, bounds.center.longitude, 1e-9)
    }

    @Test
    fun alertBounds_shrunkKeepsCenterAndReducesSides() {
        val bounds = AlertBounds(north = 10.0, south = 0.0, west = 20.0, east = 30.0)

        val shrunk = bounds.shrunk(0.75)

        assertEquals(5.0, shrunk.center.latitude, 1e-9)
        assertEquals(25.0, shrunk.center.longitude, 1e-9)
        assertEquals(8.75, shrunk.north, 1e-9)
        assertEquals(1.25, shrunk.south, 1e-6)
        assertEquals(28.75, shrunk.east, 1e-9)
        assertEquals(21.25, shrunk.west, 1e-9)
    }

    @Test
    fun alertBounds_rejectsInvertedOrOutOfRangeWindows() {
        assertFalse(AlertBounds(north = 0.0, south = 10.0, west = 0.0, east = 10.0).isValid)
        assertFalse(AlertBounds(north = 10.0, south = 0.0, west = 10.0, east = 0.0).isValid)
        assertFalse(AlertBounds(north = 100.0, south = 0.0, west = 0.0, east = 10.0).isValid)
        assertFalse(AlertBounds(north = 10.0, south = 0.0, west = 0.0, east = 190.0).isValid)
    }

    @Test
    fun defaultSettings_showEveryAlertCategory() {
        val settings = AppSettings()

        assertTrue(settings.alertsEnabled)
        assertEquals(RoadAlertCategory.entries.toSet(), settings.visibleAlertCategories)
    }

    @Test
    fun policeSwitch_hidesPoliceAndSpeedCamerasOnly() {
        val settings = AppSettings(alertPolice = false)

        assertFalse(settings.isAlertCategoryVisible(RoadAlertCategory.POLICE))
        assertFalse(settings.isAlertCategoryVisible(RoadAlertCategory.SPEED_CAMERA))
        assertTrue(settings.isAlertCategoryVisible(RoadAlertCategory.CRASH))
        assertTrue(settings.isAlertCategoryVisible(RoadAlertCategory.HAZARD))
        assertTrue(settings.isAlertCategoryVisible(RoadAlertCategory.ROADWORKS))
        assertTrue(settings.isAlertCategoryVisible(RoadAlertCategory.CLOSURE))
        assertTrue(settings.isAlertCategoryVisible(RoadAlertCategory.TRAFFIC_JAM))
    }

    @Test
    fun eachCategorySwitch_hidesOnlyItsOwnReports() {
        assertOnlyHidden(AppSettings(alertCrashes = false), RoadAlertCategory.CRASH)
        assertOnlyHidden(AppSettings(alertHazards = false), RoadAlertCategory.HAZARD)
        assertOnlyHidden(AppSettings(alertRoadworks = false), RoadAlertCategory.ROADWORKS)
        assertOnlyHidden(AppSettings(alertClosures = false), RoadAlertCategory.CLOSURE)
        assertOnlyHidden(AppSettings(alertTrafficJams = false), RoadAlertCategory.TRAFFIC_JAM)
    }

    @Test
    fun stoppedCarsSwitch_defaultsOnAndHidesOnlyStoppedCars() {
        val stoppedCar = RoadAlert(
            id = "car-1",
            category = RoadAlertCategory.HAZARD,
            location = here,
            subtype = RoadAlertSubtype.CAR_STOPPED,
        )
        val genericHazard = RoadAlert(id = "hazard-1", category = RoadAlertCategory.HAZARD, location = here)

        assertTrue("stopped cars are on by default", AppSettings().alertStoppedCars)
        assertTrue(AppSettings().isAlertVisible(stoppedCar))
        assertTrue(AppSettings().isAlertVisible(genericHazard))

        val stoppedOff = AppSettings(alertStoppedCars = false)
        assertFalse("the Stopped cars switch hides stopped-car reports", stoppedOff.isAlertVisible(stoppedCar))
        assertTrue("general hazards stay under the Hazards switch", stoppedOff.isAlertVisible(genericHazard))

        val hazardsOff = AppSettings(alertHazards = false)
        assertFalse("the Hazards switch still hides stopped cars", hazardsOff.isAlertVisible(stoppedCar))
        assertFalse(hazardsOff.isAlertVisible(genericHazard))

        assertFalse(
            "stopped cars stay hidden while live Waze reports are off",
            AppSettings(alertsEnabled = false).isAlertVisible(stoppedCar),
        )
    }

    @Test
    fun masterSwitch_offHidesEveryCategory() {
        val settings = AppSettings(alertsEnabled = false)

        assertTrue(settings.visibleAlertCategories.isEmpty())
        RoadAlertCategory.entries.forEach { category ->
            assertFalse(settings.isAlertCategoryVisible(category))
        }
    }

    @Test
    fun useWithoutGoogle_isOffByDefault() {
        assertFalse(AppSettings().useWithoutGoogle)
    }

    @Test
    fun useWithoutGoogle_turnsLiveWazeReportsOffButKeepsTheStoredChoice() {
        val settings = AppSettings(useWithoutGoogle = true)

        assertFalse(settings.liveWazeReportsActive)
        assertTrue(settings.visibleAlertCategories.isEmpty())
        RoadAlertCategory.entries.forEach { category ->
            assertFalse(settings.isAlertCategoryVisible(category))
        }
        assertTrue("the Live Waze reports choice must be kept for when the switch is off", settings.alertsEnabled)

        val restored = settings.copy(useWithoutGoogle = false)
        assertTrue(restored.liveWazeReportsActive)
        assertEquals(RoadAlertCategory.entries.toSet(), restored.visibleAlertCategories)
    }

    @Test
    fun policeSwitch_hidesMobilePoliceCameraReports() {
        val mobileCamera = RoadAlert(
            id = "mobile-1",
            category = RoadAlertCategory.SPEED_CAMERA,
            location = here,
            subtype = RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
        )

        assertTrue(AppSettings().isAlertVisible(mobileCamera))
        assertFalse(
            "the Police and speed traps switch must hide mobile police cameras",
            AppSettings(alertPolice = false).isAlertVisible(mobileCamera),
        )
        assertTrue(
            "other category switches must leave mobile police cameras on",
            AppSettings(alertHazards = false).isAlertVisible(mobileCamera),
        )
        assertFalse(
            "the master switch still hides mobile police cameras",
            AppSettings(alertsEnabled = false).isAlertVisible(mobileCamera),
        )
    }

    private fun assertOnlyHidden(settings: AppSettings, hidden: RoadAlertCategory) {
        RoadAlertCategory.entries.forEach { category ->
            assertEquals(category != hidden, settings.isAlertCategoryVisible(category))
        }
    }
}
