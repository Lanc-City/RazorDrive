package com.razor.drive.ui.settings

import com.razor.drive.R
import com.razor.drive.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchModeSummaryTest {

    @Test
    fun defaultSettings_useKeyFreeGoogleFirstWithFallback() {
        assertEquals(R.string.search_mode_google_fallback, searchModeSummaryRes(AppSettings()))
    }

    @Test
    fun useWithoutGoogle_keepsKeyFreePhotonWithFallback() {
        assertEquals(
            R.string.search_mode_photon_fallback,
            searchModeSummaryRes(AppSettings(searchFallback = true, useWithoutGoogle = true)),
        )
    }

    @Test
    fun fallbackOff_showsGoogleThenPhotonByDefault() {
        assertEquals(R.string.search_mode_google_photon, searchModeSummaryRes(AppSettings(searchFallback = false)))
    }

    @Test
    fun fallbackOff_withUseWithoutGoogle_showsPhotonOnly() {
        assertEquals(
            R.string.search_mode_photon_only,
            searchModeSummaryRes(AppSettings(searchFallback = false, useWithoutGoogle = true)),
        )
    }
}
