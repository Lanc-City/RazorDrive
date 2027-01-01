package com.razor.drive.ui.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhereToSheetContentStateTest {

    @Test
    fun collapsedRestingSheet_showsOnlyHandleAndSearchBar() {
        val state = whereToSheetContentState(isExpanded = false, searchActive = false)

        assertTrue("the initial sheet is compact", state.compact)
        assertFalse("no status line in the collapsed peek", state.showStatus)
        assertFalse("Home and Work are hidden until the sheet is swiped up", state.showShortcuts)
        assertFalse("recents are hidden until the sheet is swiped up", state.showRecents)
        assertFalse("search results need an active search", state.showResults)
    }

    @Test
    fun expandedRestingSheet_showsStatusShortcutsAndRecents() {
        val state = whereToSheetContentState(isExpanded = true, searchActive = false)

        assertFalse(state.compact)
        assertTrue(state.showStatus)
        assertTrue(state.showShortcuts)
        assertTrue(state.showRecents)
        assertFalse(state.showResults)
    }

    @Test
    fun activeSearch_showsStatusAndResultsInsteadOfShortcuts() {
        val state = whereToSheetContentState(isExpanded = true, searchActive = true)

        assertFalse("an active search is never compact", state.compact)
        assertTrue(state.showStatus)
        assertTrue(state.showResults)
        assertFalse(state.showShortcuts)
        assertFalse(state.showRecents)
    }

    @Test
    fun compactPeekHeight_leavesRoomForHandleSearchBarAndBottomMargin() {
        assertEquals(84f, WHERE_TO_COLLAPSED_CONTENT_HEIGHT.value, 0f)
    }
}
