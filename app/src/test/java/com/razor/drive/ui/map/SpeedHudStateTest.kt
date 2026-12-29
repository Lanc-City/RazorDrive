package com.razor.drive.ui.map

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedHudStateTest {

    @Test
    fun speedRoundsToNearestWholeMphAndNeverGoesNegative() {
        assertEquals(0, speedHudState(0f, null, warningEnabled = true).speedMph)
        assertEquals(0, speedHudState(-3f, null, warningEnabled = true).speedMph)
        assertEquals(32, speedHudState(31.6f, null, warningEnabled = true).speedMph)
        assertEquals(31, speedHudState(31.4f, null, warningEnabled = true).speedMph)
    }

    @Test
    fun unknownLimit_keepsReadoutNeutralAndHidesTheSign() {
        val state = speedHudState(95f, null, warningEnabled = true)
        assertEquals(95, state.speedMph)
        assertNull(state.speedLimitMph)
        assertFalse(state.isOverSpeed)
        assertNull(speedHudState(10f, 0, warningEnabled = true).speedLimitMph)
    }

    @Test
    fun atOrBelowLimit_isNotOverSpeed() {
        val below = speedHudState(24.4f, 25, warningEnabled = true)
        assertEquals(24, below.speedMph)
        assertEquals(25, below.speedLimitMph)
        assertFalse(below.isOverSpeed)

        val atLimit = speedHudState(25f, 25, warningEnabled = true)
        assertFalse("driving exactly at the limit is not over-speed", atLimit.isOverSpeed)

        val barelyOverRoundsDown = speedHudState(25.4f, 25, warningEnabled = true)
        assertEquals(25, barelyOverRoundsDown.speedMph)
        assertFalse(barelyOverRoundsDown.isOverSpeed)
    }

    @Test
    fun aboveLimit_turnsOnTheWarningWhenEnabled() {
        val over = speedHudState(36.2f, 35, warningEnabled = true)
        assertEquals(36, over.speedMph)
        assertEquals(35, over.speedLimitMph)
        assertTrue(over.isOverSpeed)
    }

    @Test
    fun warningDisabled_keepsOverSpeedNeutralAndTakesEffectImmediately() {
        val muted = speedHudState(80f, 35, warningEnabled = false)
        assertEquals(80, muted.speedMph)
        assertEquals(35, muted.speedLimitMph)
        assertFalse(muted.isOverSpeed)

        assertTrue(speedHudState(80f, 35, warningEnabled = true).isOverSpeed)
    }

    @Test
    fun overSpeed_changesOnlyTheMphBadgeAndKeepsTheSpeedLimitSignStatic() {
        val normal = speedHudColors(isOverSpeed = false)
        val over = speedHudColors(isOverSpeed = true)

        assertTrue("over-speed must recolor the MPH badge", normal.badgeColor != over.badgeColor)
        assertTrue("over-speed must recolor the MPH badge border", normal.badgeBorderColor != over.badgeBorderColor)
        assertTrue("over-speed must recolor the MPH digits", normal.badgeValueColor != over.badgeValueColor)
        assertTrue("over-speed must recolor the MPH label", normal.badgeLabelColor != over.badgeLabelColor)

        assertEquals("the limit sign background must stay the same", normal.signBackgroundColor, over.signBackgroundColor)
        assertEquals("the limit sign border must stay the same", normal.signBorderColor, over.signBorderColor)
        assertEquals("the limit sign header must stay the same", normal.signHeaderColor, over.signHeaderColor)
        assertEquals("the limit sign number must stay the same", normal.signLimitColor, over.signLimitColor)
        assertEquals("the limit sign background stays white", Color.White, over.signBackgroundColor)
        assertEquals("the limit sign border stays black", Color(0xFF111111), over.signBorderColor)
        assertEquals("the limit sign header stays black", Color(0xFF111111), over.signHeaderColor)
        assertEquals("the limit sign number stays black", Color(0xFF111111), over.signLimitColor)
    }
}
