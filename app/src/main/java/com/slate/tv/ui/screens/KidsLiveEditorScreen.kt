package com.slate.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.slate.tv.domain.KidsLiveEditorModel
import com.slate.tv.domain.LiveCuration
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.SlateActionButton
import com.slate.tv.ui.components.SlateEmptyState
import com.slate.tv.ui.components.SlateFilterChip
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Parent picker for a Kids profile's Live TV: category chips over the programme guide.
 * Allow a whole category, or press OK on a row to allow single channels. Reached only via the PIN gate.
 */
@Composable
fun KidsLiveEditorScreen(
    profile: ProfileModel,
    repository: SlateRepositoryContract,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val type = SlateTheme.typography
    val scope = rememberCoroutineScope()
    var model by remember(profile.id) { mutableStateOf<KidsLiveEditorModel?>(null) }
    var selectedKey by remember(profile.id) { mutableStateOf<String?>(null) }
    val initialFocus = remember { FocusRequester() }

    LaunchedEffect(profile.id) {
        val loaded = repository.getKidsLiveEditor(profile.id)
        model = loaded
        selectedKey = loaded.categories.firstOrNull()?.key
    }
    // The chips (or Done, when there are none) attach a frame or two after the data arrives
    LaunchedEffect(model != null) {
        if (model == null) return@LaunchedEffect
        repeat(10) {
            delay(50)
            if (runCatching { initialFocus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }

    fun change(update: suspend () -> Unit) {
        scope.launch {
            update()
            model = repository.getKidsLiveEditor(profile.id)
        }
    }

    Column(modifier = modifier.fillMaxSize().background(colors.canvas).focusGroup()) {
        val current = model
        val categories = current?.categories.orEmpty()
        val allowlist = current?.allowlist
        val allowedCount = current?.channels?.count {
            it.channel.channelKey in current.allowlist.channelKeys || it.categoryKey in current.allowlist.categoryKeys
        } ?: 0

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = SlateSpace.s36, end = SlateSpace.s36, top = SlateSpace.s18),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            Box(
                Modifier
                    .size(SlateSize.savilleBlockWidth, SlateSize.savilleBlockHeight)
                    .background(colors.inkPrimary, SlateShapes.sm),
            )
            Text(text = "Live TV for ${profile.name}", style = type.rowHeading, color = colors.inkPrimary)
            Text(
                text = "$allowedCount allowed",
                style = type.metaTabular,
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f),
            )
            SlateActionButton(
                onClick = onDone,
                modifier = if (current != null && categories.isEmpty()) {
                    Modifier.focusRequester(initialFocus)
                } else {
                    Modifier
                },
            ) { ink ->
                Text(text = "Done", style = type.cardTitle, color = ink)
            }
        }

        if (current == null) {
            SlateLoadingState(message = "Loading channels…")
            return@Column
        }
        val selected = categories.firstOrNull { it.key == selectedKey }
        if (selected == null || allowlist == null) {
            SlateEmptyState(
                title = "No Channels to Add",
                subtitle = "Sync a playlist with Live TV channels first. Adult categories are never listed.",
            )
            return@Column
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth().focusGroup(),
            contentPadding = PaddingValues(horizontal = SlateSpace.s36, vertical = SlateSpace.s10),
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s10),
        ) {
            items(categories, key = { it.key }) { category ->
                val name = LiveCuration.cleanCategoryName(category.name)
                SlateFilterChip(
                    label = if (category.key in allowlist.categoryKeys) "✓ $name" else name,
                    selected = category.key == selected.key,
                    onClick = { selectedKey = category.key },
                    modifier = if (category.key == categories.first().key) {
                        Modifier.focusRequester(initialFocus)
                    } else {
                        Modifier
                    },
                )
            }
        }

        val categoryAllowed = selected.key in allowlist.categoryKeys
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = SlateSpace.s36),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            SlateActionButton(
                onClick = {
                    change {
                        repository.setKidsCategoryApproved(
                            profile.id,
                            selected.playlistId,
                            selected.categoryId,
                            !categoryAllowed,
                        )
                    }
                },
                primary = false,
            ) { ink ->
                Text(
                    text = if (categoryAllowed) "Remove category" else "Allow whole category",
                    style = type.cardTitle,
                    color = ink,
                )
            }
            Text(
                text = if (categoryAllowed) {
                    "Every channel here is allowed, including ones added by later syncs."
                } else {
                    "Press OK on a programme to allow or remove its channel."
                },
                style = type.metaTabular,
                color = colors.inkSecondary,
            )
        }

        val rows = remember(current.channels, selected.key) {
            current.channels.filter { it.categoryKey == selected.key }.map { it.channel }
        }
        GuideGrid(
            repository = repository,
            refreshNonce = 0,
            onPlayLive = {},
            onPlayRequest = {},
            selection = GuideSelection(
                channels = rows,
                statusOf = { key ->
                    when {
                        categoryAllowed -> "✓ In allowed category"
                        key in allowlist.channelKeys -> "✓ Allowed"
                        else -> "Not allowed"
                    }
                },
                isAllowed = { categoryAllowed || it in allowlist.channelKeys },
                onToggle = { key ->
                    // A whole-category allow is removed with the category button, not row by row
                    if (!categoryAllowed) {
                        change { repository.setKidsChannelApproved(profile.id, key, key !in allowlist.channelKeys) }
                    }
                },
            ),
        )
    }
}
