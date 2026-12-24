package com.slate.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.PlaybackRequest
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.screens.GuideGrid
import com.slate.tv.ui.screens.GuideOverlay
import com.slate.tv.ui.screens.canReplay
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** The shows either side of now on the channel being watched. */
internal data class LiveProgrammes(
    val previous: GuideProgrammeModel? = null,
    val current: GuideProgrammeModel? = null,
    val next: GuideProgrammeModel? = null,
) {
    val segments: List<LiveSegment>
        get() = listOfNotNull(
            LiveSegment.PREVIOUS.takeIf { previous != null },
            LiveSegment.NOW,
            LiveSegment.NEXT.takeIf { next != null },
        )
}

/** [programmes] are one channel's guide entries in start order. */
internal fun liveProgrammes(programmes: List<GuideProgrammeModel>, nowMs: Long): LiveProgrammes {
    val current = programmes.firstOrNull { it.startMs <= nowMs && it.endMs > nowMs }
    return LiveProgrammes(
        previous = programmes.lastOrNull { it.endMs <= nowMs },
        current = current,
        next = programmes.firstOrNull { it.startMs >= (current?.endMs ?: nowMs) },
    )
}

/** Whether the provider's archive still holds [programme]. */
internal fun LiveCardModel.canReplay(programme: GuideProgrammeModel?, nowMs: Long): Boolean =
    programme != null && catchUpDays > 0 && programme.startMs >= nowMs - catchUpDays * 86_400_000L

internal data class ChannelGroup(val label: String, val subTab: LiveSubTab, val categoryId: String? = null)

internal suspend fun loadChannelGroups(repository: SlateRepositoryContract): List<ChannelGroup> =
    listOf(ChannelGroup("Favorites", LiveSubTab.FAVORITES), ChannelGroup("All channels", LiveSubTab.ALL)) +
        repository.getLiveCategories()
            .distinctBy { it.categoryId }
            .map { ChannelGroup(it.name, LiveSubTab.CATEGORIES, it.categoryId) } +
        ChannelGroup("Recent", LiveSubTab.RECENT)

@Composable
internal fun ChannelLogo(url: String, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(SlateShapes.md)
            .background(SlateTheme.colors.inkPrimary),
    ) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(SlateSpace.s4),
        )
    }
}

/** Channel identity and clock over a timeline of the previous, current and next show. */
@Composable
internal fun LiveLine(
    channel: LiveCardModel,
    programmes: LiveProgrammes,
    favorite: Boolean,
    engine: String?,
    nowMs: Long,
    segment: LiveSegment,
    focused: Boolean,
    onSegment: (LiveSegment) -> Unit,
) {
    val colors = SlateTheme.colors
    val clock = rememberWallClock()
    val current = programmes.current
    val number = channel.channelNum.takeIf { it > 0 }?.toString()
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = SlateSpace.s16),
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChannelLogo(url = channel.logoUrl, size = 58.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = current?.title ?: channel.nowTitle,
                style = playerTitleStyle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = listOfNotNull(listOfNotNull(number, channel.channelName).joinToString(" "), engine)
                        .joinToString(" · "),
                    style = playerText(17, FontWeight.Normal),
                    color = colors.inkSecondary,
                    maxLines = 1,
                )
                if (favorite) {
                    Icon(
                        Icons.Rounded.Star,
                        contentDescription = "Favorite channel",
                        tint = colors.inkPrimary,
                        modifier = Modifier.padding(start = SlateSpace.s8).size(16.dp),
                    )
                }
            }
        }
        Text(
            text = clock(nowMs),
            style = playerText(24, FontWeight.Bold),
            color = colors.inkPrimary,
            modifier = Modifier.align(Alignment.Bottom),
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
        val previousWeight = if (programmes.previous != null) 0.17f else 0f
        val nextWeight = if (programmes.next != null) 0.28f else 0f
        LiveSegment.entries.filter { it in programmes.segments }.forEach { item ->
            val programme = when (item) {
                LiveSegment.PREVIOUS -> programmes.previous
                LiveSegment.NOW -> current
                LiveSegment.NEXT -> programmes.next
            }
            val isNow = item == LiveSegment.NOW
            val isFocused = focused && item == segment
            val progress = if (isNow && current != null) {
                ((nowMs - current.startMs).toFloat() / (current.endMs - current.startMs)).coerceIn(0f, 1f)
            } else {
                0f
            }
            Column(
                modifier = Modifier
                    .weight(
                        when (item) {
                            LiveSegment.PREVIOUS -> previousWeight
                            LiveSegment.NOW -> 1f - previousWeight - nextWeight
                            LiveSegment.NEXT -> nextWeight
                        },
                    )
                    .focusWhen(isFocused)
                    .focusable()
                    .clickable { onSegment(item) },
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(20.dp)) {
                    val height = if (isFocused) 10.dp else 6.dp
                    val track = if (isFocused && !isNow) colors.inkPrimary else colors.inkPrimary.copy(alpha = 0.26f)
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxWidth()
                            .height(height)
                            .clip(CircleShape)
                            .background(track),
                    )
                    if (isNow && current != null) {
                        val thumb = if (isFocused) 20.dp else 14.dp
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .width(maxWidth * progress)
                                .height(height)
                                .clip(CircleShape)
                                .background(colors.stateLive),
                        )
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = maxWidth * progress - thumb / 2)
                                .size(thumb)
                                .clip(CircleShape)
                                .background(colors.stateLive),
                        )
                    }
                }
                Text(
                    text = programme?.let { "${clock(it.startMs)}  ${it.title}" } ?: "No guide information",
                    style = playerText(17, if (isFocused) FontWeight.Bold else FontWeight.Medium),
                    color = if (isFocused || isNow) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = SlateSpace.s6),
                )
            }
        }
    }
}

/** Channel cards under group tabs. Logos and programme data only: no second stream for thumbnails. */
@Composable
internal fun ChannelRail(
    groups: List<ChannelGroup>,
    channels: List<LiveCardModel>?,
    state: RemoteState,
    onTab: (Int) -> Unit,
    onChannel: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Column(modifier = modifier) {
        if (channels != null && channels.isEmpty()) {
            Text(
                text = "No channels in this group",
                style = playerText(17),
                color = colors.inkSecondary,
                modifier = Modifier.padding(start = SlateSpace.s36, bottom = SlateSpace.s16),
            )
        }
        PlayerRail(
            tabs = groups.map { it.label },
            cards = channels.orEmpty(),
            state = state,
            onTab = onTab,
            onCard = onChannel,
        ) { channel, focused ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(142.dp)
                    .clip(SlateShapes.md)
                    .background(colors.cardElevated)
                    .then(railCardBorder(focused)),
            ) {
                ChannelLogo(url = channel.logoUrl, size = 42.dp, modifier = Modifier.padding(SlateSpace.s12))
                Text(
                    text = channel.channelNum.takeIf { it > 0 }?.toString().orEmpty(),
                    style = playerText(16, FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(SlateSpace.s12),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = SlateSpace.s12, end = SlateSpace.s12, bottom = SlateSpace.s14),
                ) {
                    Text(
                        text = if (channel.hasGuide) channel.nowTitle else channel.channelName,
                        style = playerText(17, FontWeight.SemiBold),
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier
                            .padding(top = SlateSpace.s8)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(colors.inkPrimary.copy(alpha = 0.26f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(channel.progressFraction)
                                .height(3.dp)
                                .background(colors.stateLive),
                        )
                    }
                }
            }
        }
    }
}

/** The guide over the live picture, which keeps playing on its one connection. */
@Composable
internal fun PlayerGuide(
    repository: SlateRepositoryContract,
    channelKey: String?,
    isKidsProfile: Boolean,
    onPlayLive: (String) -> Unit,
    onPlayRequest: (PlaybackRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val clock = rememberWallClock()
    var focused by remember { mutableStateOf<Pair<GuideChannelModel, GuideProgrammeModel>?>(null) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.horizontalGradient(
                    0f to colors.canvas.copy(alpha = 0.9f),
                    0.45f to colors.canvas.copy(alpha = 0.72f),
                    0.8f to colors.canvas.copy(alpha = 0.1f),
                    1f to Color.Transparent,
                ),
            ),
    ) {
        focused?.let { (channel, programme) ->
            val now = System.currentTimeMillis()
            val hint = when {
                programme.endMs <= now -> "OK to watch again".takeIf { canReplay(channel, programme, now) }
                programme.startMs <= now -> "OK to watch"
                else -> "OK to watch the channel"
            }
            val number = channel.channelNum.takeIf { it > 0 }?.toString()
            Column(modifier = Modifier.padding(start = SlateSpace.s48, end = SlateSpace.s48, top = 84.dp)) {
                Text(
                    text = programme.title,
                    style = playerText(30, FontWeight.ExtraBold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        "${clock(programme.startMs)} – ${clock(programme.endMs)}",
                        listOfNotNull(number, channel.name).joinToString(" "),
                        hint,
                    ).joinToString(" · "),
                    style = playerText(16),
                    color = colors.inkSecondary,
                    maxLines = 1,
                )
            }
        }
        GuideGrid(
            repository = repository,
            refreshNonce = 0,
            onPlayLive = onPlayLive,
            onPlayRequest = onPlayRequest,
            isKidsProfile = isKidsProfile,
            overlay = remember(channelKey) { GuideOverlay(channelKey) { c, p -> focused = c to p } },
            modifier = Modifier.align(Alignment.BottomCenter).height(346.dp),
        )
    }
}
