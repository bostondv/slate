package com.slate.tv.ui.screens

import com.slate.tv.ui.screens.SearchDirection.DOWN
import com.slate.tv.ui.screens.SearchDirection.LEFT
import com.slate.tv.ui.screens.SearchDirection.OK
import com.slate.tv.ui.screens.SearchDirection.RIGHT
import com.slate.tv.ui.screens.SearchDirection.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SearchRemoteTest {
    private val history = SearchContext(showingResults = false, historySize = 12)
    private val results = SearchContext(showingResults = true, groupSizes = listOf(9, 1, 2))

    private fun walk(context: SearchContext, vararg keys: SearchDirection, from: SearchFocus = SearchFocus()) =
        keys.fold(from) { focus, key -> searchMove(focus, key, context).focus }

    @Test
    fun opensOnTheMicWhichOnlyListensOnOk() {
        assertEquals(SearchZone.MIC, SearchFocus().zone)
        assertEquals(SearchAction.Voice, searchMove(SearchFocus(), OK, history).action)
        assertNull(searchMove(SearchFocus(), DOWN, history).action)
    }

    @Test
    fun downReachesKeysThenHistoryAndUpGoesBack() {
        assertEquals(SearchZone.KEYS, walk(history, DOWN).zone)
        assertEquals(SearchFocus(zone = SearchZone.LIST), walk(history, DOWN, DOWN))
        assertEquals(SearchZone.MIC, walk(history, DOWN, DOWN, UP, UP).zone)
    }

    @Test
    fun downStaysOnKeysWhenNothingIsBelow() {
        val nothing = SearchContext(showingResults = true)
        assertEquals(SearchZone.KEYS, walk(nothing, DOWN, DOWN).zone)
    }

    @Test
    fun leftFromTheFirstKeyLeavesForTheRail() {
        assertFalse(searchMove(SearchFocus(zone = SearchZone.KEYS), LEFT, history).handled)
        assertFalse(searchMove(SearchFocus(), LEFT, history).handled)
    }

    @Test
    fun keysTypeAndTheNumbersToggleKeepsFocus() {
        val typed = searchMove(walk(history, DOWN, RIGHT), OK, history)
        assertEquals(SearchAction.Press(SearchKey.Letter('b')), typed.action)

        val toggle = searchKeys(false).indexOf(SearchKey.Numbers)
        val numbers = searchMove(SearchFocus(zone = SearchZone.KEYS, key = toggle), OK, history).focus
        assertEquals(true, numbers.numbers)
        assertEquals(SearchKey.Numbers, searchKeys(true)[numbers.key])
    }

    @Test
    fun historyIsTwoColumnsOfSixWithClearBelow() {
        val top = SearchFocus(zone = SearchZone.LIST)
        assertEquals(6, walk(history, RIGHT, from = top).item)
        assertEquals(0, walk(history, RIGHT, LEFT, from = top).item)
        assertEquals(12, walk(history, DOWN, DOWN, DOWN, DOWN, DOWN, DOWN, from = top).item)
        assertEquals(5, walk(history, UP, from = top.copy(item = 12)).item)
        assertEquals(SearchAction.RunHistory(6), searchMove(top.copy(item = 6), OK, history).action)
        assertEquals(SearchAction.ClearHistory, searchMove(top.copy(item = 12), OK, history).action)
    }

    @Test
    fun rightFromALongerLeftColumnLandsOnTheLastEntry() {
        val eight = SearchContext(showingResults = false, historySize = 8)
        assertEquals(7, walk(eight, RIGHT, from = SearchFocus(zone = SearchZone.LIST, item = 4)).item)
    }

    @Test
    fun downAndUpMoveBetweenResultGroups() {
        val first = SearchFocus(zone = SearchZone.LIST, item = 3)
        assertEquals(SearchFocus(zone = SearchZone.LIST, group = 1), walk(results, DOWN, from = first))
        assertEquals(2, walk(results, DOWN, DOWN, DOWN, from = first).group)
        assertEquals(0, walk(results, DOWN, UP, from = first).group)
        assertEquals(SearchZone.KEYS, walk(results, UP, from = first).zone)
        assertEquals(SearchAction.OpenResult(0, 3), searchMove(first, OK, results).action)
    }

    @Test
    fun contentStateShowsLoadingBeforeResultsOrNoMatches() {
        assertEquals(
            SearchContentState.EmptyHistory,
            searchContentState(query = "", hasHistory = false, isLoading = false, hasResults = false),
        )
        assertEquals(
            SearchContentState.History,
            searchContentState(query = "", hasHistory = true, isLoading = false, hasResults = false),
        )
        assertEquals(
            SearchContentState.TooShort,
            searchContentState(query = "a", hasHistory = true, isLoading = false, hasResults = false),
        )
        assertEquals(
            SearchContentState.Loading,
            searchContentState(query = "bat", hasHistory = true, isLoading = true, hasResults = false),
        )
        assertEquals(
            SearchContentState.Loading,
            searchContentState(query = "batman", hasHistory = true, isLoading = true, hasResults = true),
        )
        assertEquals(
            SearchContentState.Results,
            searchContentState(query = "batman", hasHistory = true, isLoading = false, hasResults = true),
        )
        assertEquals(
            SearchContentState.NoMatches("zzzz"),
            searchContentState(query = " zzzz ", hasHistory = true, isLoading = false, hasResults = false),
        )
        assertEquals(
            SearchContentState.Error("Couldn't search right now. Try again."),
            searchContentState(
                query = "batman",
                hasHistory = true,
                isLoading = false,
                hasResults = false,
                errorMessage = "Couldn't search right now. Try again.",
            ),
        )
        assertEquals(
            SearchContentState.History,
            searchContentState(query = "", hasHistory = true, isLoading = false, hasResults = false),
        )
    }

    @Test
    fun extractSpokenQueryReturnsFirstNonBlankTrimmedPhrase() {
        assertNull(extractSpokenQuery(null))
        assertNull(extractSpokenQuery(emptyList()))
        assertNull(extractSpokenQuery(listOf("", "   ")))
        assertEquals("the matrix", extractSpokenQuery(listOf("  ", "  the matrix  ", "matrix")))
    }

    @Test
    fun voiceErrorMessagesAreSilentForNoMatchAndHelpfulOtherwise() {
        assertNull(voiceErrorMessage(VoiceErrorKind.NO_MATCH))
        assertNotNull(voiceErrorMessage(VoiceErrorKind.PERMISSION))
        assertNotNull(voiceErrorMessage(VoiceErrorKind.BUSY))
        assertNotNull(voiceErrorMessage(VoiceErrorKind.NETWORK))
        assertNotNull(voiceErrorMessage(VoiceErrorKind.UNAVAILABLE))
    }
}
