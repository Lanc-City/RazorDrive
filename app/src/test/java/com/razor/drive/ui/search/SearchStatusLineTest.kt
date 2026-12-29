package com.razor.drive.ui.search

import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import com.razor.drive.testPlace
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchStatusLineTest {

    private val results = SearchStatus.Results(
        places = listOf(testPlace()),
        provider = SearchProvider.PHOTON,
        usedFallback = false,
    )

    private fun visibleState(status: SearchStatus, searching: Boolean) = SearchUiState(
        query = "blue",
        isPanelVisible = true,
        status = status,
        isFieldFocused = true,
        isSearching = searching,
    )

    @Test
    fun resultsOnScreen_keepShowingThePlaceCountWhileANewerSearchRuns() {
        assertEquals(
            SearchStatusLine.RESULTS_COUNT,
            searchStatusLine(visibleState(results, searching = false)),
        )
        assertEquals(
            "the count must stay while a newer search runs",
            SearchStatusLine.RESULTS_COUNT,
            searchStatusLine(visibleState(results, searching = true)),
        )
    }

    @Test
    fun noResultsOnScreen_showsSearchingWhileANewerSearchRuns() {
        assertEquals(
            SearchStatusLine.SEARCHING,
            searchStatusLine(visibleState(SearchStatus.Idle, searching = true)),
        )
        assertEquals(
            SearchStatusLine.SEARCHING,
            searchStatusLine(visibleState(SearchStatus.NoResults, searching = true)),
        )
        assertEquals(
            SearchStatusLine.SEARCHING,
            searchStatusLine(visibleState(SearchStatus.Failed(SearchFailure.NETWORK), searching = true)),
        )
    }

    @Test
    fun settledStates_showTheirOwnLine() {
        assertEquals(
            SearchStatusLine.NO_RESULTS,
            searchStatusLine(visibleState(SearchStatus.NoResults, searching = false)),
        )
        assertEquals(
            SearchStatusLine.FAILED,
            searchStatusLine(visibleState(SearchStatus.Failed(SearchFailure.FALLBACK_DISABLED), searching = false)),
        )
    }

    @Test
    fun hiddenPanel_showsTheRestingLine() {
        val hidden = SearchUiState(
            query = "blue",
            isPanelVisible = false,
            status = results,
            isFieldFocused = false,
            isSearching = false,
        )
        assertEquals(SearchStatusLine.RESTING, searchStatusLine(hidden))
        assertEquals(SearchStatusLine.RESTING, searchStatusLine(SearchUiState()))
    }
}
