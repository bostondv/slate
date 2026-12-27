package com.slate.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.slate.tv.domain.HeroStageModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.MediaCardModel
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.ServiceFeed
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.StreamingProvider
import com.slate.tv.domain.SyncProgress
import com.slate.tv.ui.components.ActionLabel
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.HeroStage
import com.slate.tv.ui.components.LocalRailFocusRequester
import com.slate.tv.ui.components.ShelfRowSection
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateSpinner
import com.slate.tv.ui.components.SteadyRows
import com.slate.tv.ui.components.bringWhole
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.components.formatCount
import com.slate.tv.ui.components.rememberCarouselScrollStates
import com.slate.tv.ui.components.stateFor
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** One service's page beside the list of services. [serviceRequester] is its entry in that list. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ServicePane(
    mediaType: MediaType,
    provider: StreamingProvider,
    repository: SlateRepositoryContract,
    syncProgress: SyncProgress,
    refreshNonce: Int,
    serviceRequester: FocusRequester,
    onOpenDetail: (String) -> Unit,
    onPlayVod: (String) -> Unit,
) {
    var feed by remember { mutableStateOf<ServiceFeed?>(null) }
    var hero by remember { mutableStateOf<HeroStageModel?>(null) }
    val heroFocused = remember { mutableStateOf(false) }
    val steady = remember { SteadyRows() }
    val listState = rememberLazyListState()
    val carouselStates = rememberCarouselScrollStates(pageKey = provider.id)
    var browsingAll by remember { mutableStateOf(false) }
    // Opening or closing the full grid removes what had focus
    var focusGrid by remember { mutableStateOf(false) }
    var focusBrowse by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val entry = remember { FocusRequester() }
    val onVodClick = remember(onOpenDetail) { { card: MediaCardModel -> onOpenDetail(card.itemKey) } }
    val onLiveClick = remember { { _: LiveCardModel -> } }

    LaunchedEffect(syncProgress.lastSyncMs, refreshNonce) {
        val latest = repository.buildServiceFeed(mediaType, provider.bit)
        steady.update(latest.shelves, refreshNonce)
        // Featured never changes under the viewer's finger
        if (!heroFocused.value) hero = latest.hero
        feed = latest
    }

    val all = feed?.all
    val shelves = steady.rows
    if (all == null || shelves == null) {
        SlateSpinner()
        return
    }
    if (all.isEmpty() && shelves.isEmpty()) {
        Text(
            text = "Nothing here yet",
            style = SlateTheme.typography.bodySynopsis,
            color = SlateTheme.colors.inkSecondary,
            modifier = Modifier.padding(start = SlateSpace.s8, top = SlateSpace.s12),
        )
        return
    }

    BackHandler(enabled = browsingAll) {
        browsingAll = false
        focusBrowse = hasFocus
    }
    val watchFocus = Modifier.onFocusChanged { hasFocus = it.hasFocus }
    if (browsingAll) {
        PosterGrid(
            cards = all,
            gridKey = provider.id,
            onOpenDetail = onOpenDetail,
            modifier = watchFocus.fillMaxSize(),
            focusFirst = focusGrid,
            onFirstFocused = { focusGrid = false },
        )
        return
    }

    // Left from anything here goes back to this service, not to whatever happens to lie further left
    val leftToService = Modifier
        .focusProperties { exit = { if (it == FocusDirection.Left) serviceRequester else FocusRequester.Default } }
        .focusGroup()
    val featured = hero
    CompositionLocalProvider(LocalRailFocusRequester provides serviceRequester) {
        CalmScroll(after = SlateSpace.s18) {
            LazyColumn(
                state = listState,
                modifier = watchFocus
                    .fillMaxSize()
                    .onFocusChanged { steady.onCardsFocusChanged(it.hasFocus) }
                    // Coming in at the top of the page starts with its first thing. Not for a plain focus request,
                    // which names the card it wants.
                    .focusProperties {
                        enter = {
                            val arriving = it == FocusDirection.Right || it == FocusDirection.Down
                            if (arriving && listState.firstVisibleItemIndex == 0) entry else FocusRequester.Default
                        }
                    }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
                contentPadding = PaddingValues(bottom = SlateSize.edgeBottom),
            ) {
                if (featured != null) {
                    item(key = "featured", contentType = "featured") {
                        HeroStage(
                            hero = featured,
                            height = ServiceHeroHeight,
                            startPadding = SlateSpace.s8,
                            onPlayClick = { onPlayVod(featured.itemKey) },
                            onSourcesClick = { onOpenDetail(featured.itemKey) },
                            playModifier = Modifier.focusRequester(entry),
                            modifier = Modifier
                                .bringWhole()
                                .onFocusChanged { heroFocused.value = it.hasFocus }
                                .then(leftToService),
                        )
                    }
                }
                items(shelves, key = { it.id }, contentType = { it.cardStyle }) { row ->
                    val first = featured == null && row.id == shelves.first().id
                    Box((if (first) Modifier.focusRequester(entry) else Modifier).then(leftToService)) {
                        ShelfRowSection(
                            row = row,
                            onVodClick = onVodClick,
                            onLiveClick = onLiveClick,
                            rowListState = carouselStates.stateFor(row.id),
                            topMargin = SlateSpace.s8,
                            startPadding = SlateSpace.s8,
                        )
                    }
                }
                if (all.isNotEmpty()) {
                    item(key = "browse_all", contentType = "browse_all") {
                        val first = featured == null && shelves.isEmpty()
                        Box(
                            (if (first) Modifier.focusRequester(entry) else Modifier)
                                .then(leftToService)
                                .padding(start = SlateSpace.s8, top = SlateSpace.s8),
                        ) {
                            SlateActionButton(
                                onClick = {
                                    focusGrid = true
                                    browsingAll = true
                                },
                                modifier = Modifier
                                    .focusWhen(focusBrowse)
                                    .onFocusChanged { if (it.isFocused) focusBrowse = false },
                            ) { ink -> ActionLabel(browseAllLabel(all.size, mediaType), ink, Icons.Rounded.GridView) }
                        }
                    }
                }
            }
        }
    }
}

private val ServiceHeroHeight = 184.dp

internal fun browseAllLabel(count: Int, mediaType: MediaType): String {
    val noun = when {
        mediaType == MediaType.SERIES -> "series"
        count == 1 -> "movie"
        else -> "movies"
    }
    return "Browse all ${formatCount(count)} $noun"
}
