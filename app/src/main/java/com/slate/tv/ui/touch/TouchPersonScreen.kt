package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.PersonDetailModel
import com.slate.tv.domain.ShelfCardStyle
import com.slate.tv.domain.ShelfRowModel
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.screens.PersonPhoto
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** Someone from a cast shelf, and what this playlist has of theirs. */
@Composable
fun TouchPersonScreen(env: TouchEnv, personId: Int, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val uiState by env.viewModel.uiState.collectAsState()
    var loading by remember(personId) { mutableStateOf(true) }
    var person by remember(personId) { mutableStateOf<PersonDetailModel?>(null) }
    LaunchedEffect(personId, uiState.refreshNonce) {
        loading = person == null
        person = env.repository.getPerson(personId)
        loading = false
    }
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(title = "", onBack = onBack)
        val model = person
        when {
            loading -> TouchLoading(Modifier.weight(1f).fillMaxWidth())
            model == null -> TouchEmptyState(
                title = "Not available",
                body = "There is nothing to show for this person.",
                modifier = Modifier.weight(1f),
                actionLabel = "Back",
                onAction = onBack,
            )
            else -> TouchPersonPage(model, env.viewModel::openDetail, onBack, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun TouchPersonPage(
    person: PersonDetailModel,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = SlateSpace.s24),
        verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        item(key = "header") { PersonHeader(person) }
        items(rows, key = { it.id }) { row ->
            TouchFeedShelf(row = row, onOpen = onOpen, onPlayVod = onOpen, onPlayLive = {})
        }
        if (rows.isEmpty()) {
            item(key = "empty") {
                Column(
                    Modifier.fillMaxWidth().padding(SlateSpace.s32),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Nothing else here", style = TouchType.section, color = SlateTheme.colors.inkPrimary)
                    Text("Your playlist has nothing of theirs yet.", style = TouchType.body, color = SlateTheme.colors.inkSecondary)
                    TouchSecondaryButton("Back", onBack)
                }
            }
        }
    }
}

@Composable
private fun PersonHeader(person: PersonDetailModel) {
    val colors = SlateTheme.colors
    val counts = listOfNotNull(
        person.films.size.takeIf { it > 0 }?.let { "${formatCount(it)} ${if (it == 1) "movie" else "movies"}" },
        person.series.size.takeIf { it > 0 }?.let { "${formatCount(it)} series" },
    ).joinToString(" · ")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = touchEdge(), vertical = SlateSpace.s8),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
    ) {
        PersonPhoto(
            name = person.name,
            photoUrl = person.photoUrl,
            modifier = Modifier.size(width = 96.dp, height = 144.dp).clip(SlateShapes.md).background(colors.cardElevated),
        )
        Column(Modifier.weight(1f)) {
            Text(
                person.name,
                style = TouchType.pageTitle,
                color = colors.inkPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (counts.isNotBlank()) Text(counts, style = TouchType.meta, color = colors.inkSecondary)
        }
    }
}
