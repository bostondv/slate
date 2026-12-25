package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonDetailModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.arriving
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

private val PersonEdge = SlateSize.railCollapsed + SlateSize.edgeStart
private val PhotoHeight = 144.dp
private val HeaderHeight = SlateSize.edgeTop + PhotoHeight + SlateSpace.s8

/** Someone from a cast shelf, and what this playlist has of theirs. */
@Composable
fun PersonScreen(
    personId: Int,
    repository: SlateRepositoryContract,
    refreshNonce: Int,
    onBack: () -> Unit,
    onOpenTitle: (itemKey: String) -> Unit,
    /** Coming back from a title, its item key. */
    restoreKey: String?,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var isLoading by remember(personId) { mutableStateOf(true) }
    var person by remember(personId) { mutableStateOf<PersonDetailModel?>(null) }

    LaunchedEffect(personId, refreshNonce) {
        isLoading = person == null
        person = repository.getPerson(personId)
        isLoading = false
    }

    Box(modifier = modifier.fillMaxSize().background(colors.canvas)) {
        val model = person
        when {
            isLoading -> SlateLoadingState(modifier = Modifier.padding(start = SlateSize.railCollapsed))
            model == null -> SlateEmptyState(
                title = "Not available",
                subtitle = "There is nothing to show for this person.",
                actionLabel = "Back",
                onAction = onBack,
                modifier = Modifier.padding(start = SlateSize.railCollapsed),
            )
            else -> PersonShelves(model, onBack, onOpenTitle, restoreKey)
        }
    }
}

@Composable
private fun PersonShelves(
    person: PersonDetailModel,
    onBack: () -> Unit,
    onOpenTitle: (String) -> Unit,
    restoreKey: String?,
) {
    val listState = rememberLazyListState()
    val targetRequester = remember { FocusRequester() }
    val rows = remember(person) {
        listOf(
            Triple("person_movies", "Movies", MediaType.MOVIE) to person.films,
            Triple("person_series", "Series", MediaType.SERIES) to person.series,
        ).filter { it.second.isNotEmpty() }.map { (row, cards) ->
            ShelfRowModel(
                id = row.first,
                title = row.second,
                mediaType = row.third,
                accentHex = 0L,
                sortCue = "",
                cardStyle = ShelfCardStyle.POSTER_2_3,
                vodItems = cards,
            )
        }
    }
    val rowStates = remember(rows) { rows.map { LazyListState() } }
    val targetKey = remember(rows) {
        restoreKey?.takeIf { key -> rows.any { row -> row.vodItems.any { it.itemKey == key } } }
            ?: rows.firstOrNull()?.vodItems?.first()?.itemKey
    }
    val shown = rows.arriving(key = person.personId, whole = restoreKey != null)

    LaunchedEffect(person.personId) {
        val rowIndex = rows.indexOfFirst { row -> row.vodItems.any { it.itemKey == targetKey } }
        if (rowIndex < 0) return@LaunchedEffect
        withFrameNanos { }
        if (rowIndex > 0) listState.scrollToItem(rowIndex + 1)
        rowStates[rowIndex].scrollToItem(rows[rowIndex].vodItems.indexOfFirst { it.itemKey == targetKey })
        repeat(6) {
            withFrameNanos { }
            if (runCatching { targetRequester.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    if (rows.isEmpty()) {
        Column(modifier = Modifier.fillMaxSize()) {
            PersonHeader(person)
            SlateEmptyState(
                title = "Nothing else here",
                subtitle = "Your playlist has nothing of theirs yet.",
                actionLabel = "Back",
                onAction = onBack,
                modifier = Modifier.padding(start = SlateSize.railCollapsed).weight(1f),
            )
        }
        return
    }

    CalmScroll(after = SlateSpace.s18) { LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        item(key = "header", contentType = "header") { PersonHeader(person) }
        shown.forEachIndexed { index, row ->
            item(key = row.id, contentType = "shelf") {
                ShelfRowSection(
                    row = row,
                    onVodClick = { onOpenTitle(it.itemKey) },
                    onLiveClick = {},
                    rowListState = rowStates[index],
                    cardFocusRequesterForKey = { key -> targetRequester.takeIf { key == targetKey } },
                    startPadding = PersonEdge,
                    // The first shelf keeps the name and photo above it in view
                    topMargin = if (index == 0) HeaderHeight + SlateSpace.s8 else SlateSize.edgeTop,
                )
            }
        }
    } }
}

@Composable
private fun PersonHeader(person: PersonDetailModel) {
    val colors = SlateTheme.colors
    val counts = listOfNotNull(
        person.films.size.takeIf { it > 0 }?.let { "${formatCount(it)} ${if (it == 1) "movie" else "movies"}" },
        person.series.size.takeIf { it > 0 }?.let { "${formatCount(it)} series" },
    ).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(HeaderHeight)
            .padding(start = PersonEdge, end = SlateSize.edgeEnd, top = SlateSize.edgeTop, bottom = SlateSpace.s8),
        verticalAlignment = Alignment.Bottom,
    ) {
        PersonPhoto(
            name = person.name,
            photoUrl = person.photoUrl,
            modifier = Modifier.size(width = 96.dp, height = PhotoHeight).clip(SlateShapes.md).background(colors.cardElevated),
        )
        Spacer(Modifier.width(SlateSpace.s24))
        Column {
            Text(
                text = person.name,
                style = SlateTheme.typography.displayHero,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (counts.isNotBlank()) {
                Spacer(Modifier.height(SlateSpace.s8))
                Text(text = counts, style = SlateTheme.typography.metaTabular, color = colors.inkSecondary)
            }
        }
    }
}
