package com.razor.drive.model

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
    fun copy_updatesSpeedLimitWarningIndependently() {
        val muted = AppSettings().copy(speedLimitWarning = false)
        assertFalse(muted.speedLimitWarning)
        assertTrue(AppSettings().copy(speedLimitWarning = true).speedLimitWarning)
    }
}
