package com.razor.drive.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {

    @Test
    fun defaults_keepSpeedLimitWarningOnAndUseWithoutGoogleOff() {
        val defaults = AppSettings()
        assertTrue("speed limit warning is on by default", defaults.speedLimitWarning)
        assertFalse("key-free Google searches run first by default", defaults.useWithoutGoogle)
    }

    @Test
    fun mapViewModeAndAutoZoom_haveDefaultsAndStayIndependent() {
        val defaults = AppSettings()
        assertEquals(MapViewMode.THREE_D, defaults.mapViewMode)
        assertTrue("speed-based zoom is on by default", defaults.autoZoom)

        val flat = AppSettings().copy(mapViewMode = MapViewMode.TWO_D)
        assertEquals(MapViewMode.TWO_D, flat.mapViewMode)
        assertTrue("Auto zoom stays on when only the view mode changes", flat.autoZoom)

        val fixedZoom = AppSettings().copy(autoZoom = false)
        assertFalse(fixedZoom.autoZoom)
        assertEquals("Auto zoom does not change the view mode", MapViewMode.THREE_D, fixedZoom.mapViewMode)
    }

    @Test
    fun copy_updatesSpeedLimitWarningIndependently() {
        val muted = AppSettings().copy(speedLimitWarning = false)
        assertFalse(muted.speedLimitWarning)
        assertTrue(AppSettings().copy(speedLimitWarning = true).speedLimitWarning)
    }
}
