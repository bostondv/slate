package com.slate.tv.ui.screens

// Where D-pad focus goes on Search: the mic, one row of keys under it, then history or results.

enum class SearchZone { MIC, KEYS, LIST }

enum class SearchDirection { UP, DOWN, LEFT, RIGHT, OK }

sealed interface SearchKey {
    data class Letter(val char: Char) : SearchKey
    data object Space : SearchKey
    /** Switches between letters and digits. */
    data object Numbers : SearchKey
    data object Delete : SearchKey
}

data class SearchFocus(
    val zone: SearchZone = SearchZone.MIC,
    val key: Int = 0,
    val group: Int = 0,
    val item: Int = 0,
    val numbers: Boolean = false,
)

/**
 * [showingResults] is true once there is text, so the list under the keys is result groups
 * ([groupSizes], empty groups left out) rather than [historySize] recent searches. Before that, the rows
 * of picks ([pickSizes]) follow the recent searches: [SearchFocus.group] 0 is those, 1 the first row.
 */
data class SearchContext(
    val showingResults: Boolean,
    val groupSizes: List<Int> = emptyList(),
    val historySize: Int = 0,
    val pickSizes: List<Int> = emptyList(),
)

sealed interface SearchAction {
    data object Voice : SearchAction
    data class Press(val key: SearchKey) : SearchAction
    data class OpenResult(val group: Int, val item: Int) : SearchAction
    data class RunHistory(val index: Int) : SearchAction
    data class OpenPick(val row: Int, val item: Int) : SearchAction
    data object ClearHistory : SearchAction
}

/** [handled] is false when the key should move focus out of the screen (to the rail). */
data class SearchOutcome(val focus: SearchFocus, val action: SearchAction? = null, val handled: Boolean = true)

internal const val HISTORY_COLUMN = 6
internal const val SEARCH_MIN_QUERY = 2

sealed interface SearchContentState {
    data object EmptyHistory : SearchContentState
    data object History : SearchContentState
    data object TooShort : SearchContentState
    data object Loading : SearchContentState
    data class Error(val message: String) : SearchContentState
    data class NoMatches(val query: String) : SearchContentState
    data object Results : SearchContentState
}

/** Which content area Search should display below the key row. */
fun searchContentState(
    query: String,
    hasHistory: Boolean,
    isLoading: Boolean,
    hasResults: Boolean,
    errorMessage: String? = null,
    minQuery: Int = SEARCH_MIN_QUERY,
): SearchContentState {
    if (query.isEmpty()) {
        return if (hasHistory) SearchContentState.History else SearchContentState.EmptyHistory
    }
    val trimmed = query.trim()
    if (trimmed.length < minQuery) return SearchContentState.TooShort
    if (!errorMessage.isNullOrBlank()) return SearchContentState.Error(errorMessage)
    if (isLoading) return SearchContentState.Loading
    return if (hasResults) SearchContentState.Results else SearchContentState.NoMatches(trimmed)
}

enum class VoiceErrorKind {
    NO_MATCH,
    PERMISSION,
    BUSY,
    NETWORK,
    UNAVAILABLE,
}

/** Returns the first non-blank recognized phrase, trimmed, or null if none. */
fun extractSpokenQuery(results: List<String>?): String? =
    results?.firstOrNull { it.isNotBlank() }?.trim()

/** User-facing message for an in-app speech recognition error, or null when silent is best. */
fun voiceErrorMessage(kind: VoiceErrorKind): String? = when (kind) {
    VoiceErrorKind.NO_MATCH -> null
    VoiceErrorKind.PERMISSION -> "Allow microphone access in Settings to use voice search."
    VoiceErrorKind.BUSY -> "Voice search is busy. Try again in a moment."
    VoiceErrorKind.NETWORK -> "Couldn't reach voice search. Check your connection or use the letters below."
    VoiceErrorKind.UNAVAILABLE -> "Voice search isn't available on this device. Use the letters below."
}

fun searchKeys(numbers: Boolean): List<SearchKey> =
    (if (numbers) "1234567890" else "abcdefghijklmnopqrstuvwxyz").map { SearchKey.Letter(it) } +
        listOf(SearchKey.Space, SearchKey.Numbers, SearchKey.Delete)

fun searchMove(focus: SearchFocus, direction: SearchDirection, context: SearchContext): SearchOutcome =
    when (focus.zone) {
        SearchZone.MIC -> onMic(focus, direction)
        SearchZone.KEYS -> onKeys(focus, direction, context)
        SearchZone.LIST -> if (context.showingResults) {
            onResults(focus, direction, context)
        } else if (focus.group > 0 && context.pickSizes.isNotEmpty()) {
            onPicks(focus, direction, context)
        } else {
            onHistory(focus, direction, context)
        }
    }

private val toRail = { focus: SearchFocus -> SearchOutcome(focus, handled = false) }

private fun onMic(focus: SearchFocus, direction: SearchDirection) = when (direction) {
    SearchDirection.OK -> SearchOutcome(focus, SearchAction.Voice)
    SearchDirection.DOWN -> SearchOutcome(focus.copy(zone = SearchZone.KEYS))
    SearchDirection.LEFT -> toRail(focus)
    else -> SearchOutcome(focus)
}

private fun onKeys(focus: SearchFocus, direction: SearchDirection, context: SearchContext): SearchOutcome {
    val keys = searchKeys(focus.numbers)
    val index = focus.key.coerceIn(0, keys.lastIndex)
    return when (direction) {
        SearchDirection.UP -> SearchOutcome(focus.copy(zone = SearchZone.MIC))
        SearchDirection.LEFT -> if (index == 0) toRail(focus) else SearchOutcome(focus.copy(key = index - 1))
        SearchDirection.RIGHT -> SearchOutcome(focus.copy(key = (index + 1).coerceAtMost(keys.lastIndex)))
        SearchDirection.DOWN -> {
            val first = when {
                context.showingResults -> 0.takeIf { context.groupSizes.isNotEmpty() }
                context.historySize > 0 -> 0
                else -> 1.takeIf { context.pickSizes.isNotEmpty() }
            }
            SearchOutcome(if (first != null) focus.copy(zone = SearchZone.LIST, group = first, item = 0) else focus)
        }
        SearchDirection.OK -> {
            val key = keys[index]
            // The toggle stays focused: it sits at a different position in each layout
            val next = if (key == SearchKey.Numbers) {
                focus.copy(numbers = !focus.numbers, key = searchKeys(!focus.numbers).indexOf(SearchKey.Numbers))
            } else {
                focus
            }
            SearchOutcome(next, SearchAction.Press(key).takeUnless { key == SearchKey.Numbers })
        }
    }
}

private fun onResults(focus: SearchFocus, direction: SearchDirection, context: SearchContext): SearchOutcome {
    val sizes = context.groupSizes
    if (sizes.isEmpty()) return SearchOutcome(focus.copy(zone = SearchZone.KEYS, group = 0, item = 0))
    val group = focus.group.coerceIn(0, sizes.lastIndex)
    val item = focus.item.coerceIn(0, sizes[group] - 1)
    val here = focus.copy(group = group, item = item)
    return when (direction) {
        SearchDirection.LEFT -> if (item == 0) toRail(here) else SearchOutcome(here.copy(item = item - 1))
        SearchDirection.RIGHT -> SearchOutcome(here.copy(item = (item + 1).coerceAtMost(sizes[group] - 1)))
        SearchDirection.DOWN ->
            SearchOutcome(if (group < sizes.lastIndex) here.copy(group = group + 1, item = 0) else here)
        SearchDirection.UP -> SearchOutcome(
            if (group > 0) here.copy(group = group - 1, item = 0) else here.copy(zone = SearchZone.KEYS, item = 0),
        )
        SearchDirection.OK -> SearchOutcome(here, SearchAction.OpenResult(group, item))
    }
}

/** Two columns of six, newest at top left; "Clear history" is one past the last entry. */
private fun onHistory(focus: SearchFocus, direction: SearchDirection, context: SearchContext): SearchOutcome {
    val size = context.historySize
    if (size == 0) return SearchOutcome(focus.copy(zone = SearchZone.KEYS, group = 0, item = 0))
    val item = focus.item.coerceIn(0, size)
    val onClear = item == size
    fun at(target: Int) = SearchOutcome(focus.copy(item = target))
    val bottomOfColumn = item % HISTORY_COLUMN == HISTORY_COLUMN - 1
    return when (direction) {
        SearchDirection.UP -> when {
            onClear -> at(minOf(HISTORY_COLUMN, size) - 1)
            item % HISTORY_COLUMN != 0 -> at(item - 1)
            else -> SearchOutcome(focus.copy(zone = SearchZone.KEYS, item = 0))
        }
        SearchDirection.DOWN -> when {
            onClear && context.pickSizes.isNotEmpty() -> SearchOutcome(focus.copy(group = 1, item = 0))
            else -> at(if (onClear || bottomOfColumn) size else item + 1)
        }
        SearchDirection.LEFT -> if (!onClear && item >= HISTORY_COLUMN) at(item - HISTORY_COLUMN) else toRail(focus)
        SearchDirection.RIGHT ->
            if (!onClear && item < HISTORY_COLUMN && size > HISTORY_COLUMN) {
                at(minOf(size - 1, item + HISTORY_COLUMN))
            } else {
                at(item)
            }
        SearchDirection.OK -> SearchOutcome(
            focus.copy(item = item),
            if (onClear) SearchAction.ClearHistory else SearchAction.RunHistory(item),
        )
    }
}

private fun onPicks(focus: SearchFocus, direction: SearchDirection, context: SearchContext): SearchOutcome {
    val sizes = context.pickSizes
    val group = focus.group.coerceIn(1, sizes.size)
    val size = sizes[group - 1]
    val item = focus.item.coerceIn(0, size - 1)
    val here = focus.copy(group = group, item = item)
    return when (direction) {
        SearchDirection.LEFT -> if (item == 0) toRail(here) else SearchOutcome(here.copy(item = item - 1))
        SearchDirection.RIGHT -> SearchOutcome(here.copy(item = (item + 1).coerceAtMost(size - 1)))
        SearchDirection.DOWN -> SearchOutcome(if (group < sizes.size) here.copy(group = group + 1, item = 0) else here)
        SearchDirection.UP -> SearchOutcome(
            when {
                group > 1 -> here.copy(group = group - 1, item = 0)
                // Back up onto "Clear history", under the recent searches
                context.historySize > 0 -> here.copy(group = 0, item = context.historySize)
                else -> here.copy(zone = SearchZone.KEYS, group = 0, item = 0)
            },
        )
        SearchDirection.OK -> SearchOutcome(here, SearchAction.OpenPick(group - 1, item))
    }
}
