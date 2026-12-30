package com.slate.tv.ui.touch

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slate.tv.player.LiveProgrammes
import com.slate.tv.player.LiveSegment
import com.slate.tv.player.formatTimecode
import com.slate.tv.ui.components.LockableIcon
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/** A control over the picture: icon and words; white fill while its list is open. */
@Composable
internal fun PlayerControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    picked: Boolean = false,
    locked: Boolean = false,
) {
    val colors = SlateTheme.colors
    val ink = if (picked) colors.ctaPrimaryInk else colors.inkPrimary
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(SlateShapes.md)
            .background(if (picked) colors.ctaPrimaryBg else Color.Transparent)
            .touchClickable(onClick = onClick)
            .semantics { if (picked) selected = true }
            .padding(horizontal = SlateSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s8),
    ) {
        LockableIcon(icon, contentDescription = null, tint = ink, size = 20.dp, locked = locked)
        Text(label, style = TouchType.meta.copy(fontWeight = FontWeight.Bold), color = ink, maxLines = 1)
    }
}

/** A large round control in the middle of the picture. */
@Composable
internal fun TransportButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(if (large) 72.dp else 56.dp)
            .clip(CircleShape)
            .touchClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = SlateTheme.colors.inkPrimary,
            modifier = Modifier.size(if (large) 52.dp else 34.dp),
        )
    }
}

/** Position, buffer and a thumb to drag. The stream is only moved when the finger lifts. */
@Composable
internal fun ScrubBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    onSeek: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    var dragged by remember { mutableStateOf<Float?>(null) }
    val duration by rememberUpdatedState(durationMs)
    val seek by rememberUpdatedState(onSeek)
    val scrubbing by rememberUpdatedState(onScrubbing)
    val played = dragged ?: if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shownMs = dragged?.let { scrubPositionMs(it, durationMs) } ?: positionMs
    val time = TouchType.meta.copy(fontWeight = FontWeight.SemiBold)
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s14),
    ) {
        Text(formatTimecode(shownMs), style = time, color = colors.inkPrimary)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .semantics {
                    contentDescription = "Playback position"
                    stateDescription = "${formatTimecode(shownMs)} of ${formatTimecode(durationMs)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(played, 0f..1f)
                    setProgress { fraction ->
                        seek(scrubPositionMs(fraction, duration))
                        true
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        seek(scrubPositionMs(scrubFraction(offset.x, size.width.toFloat()), duration))
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragged = scrubFraction(offset.x, size.width.toFloat())
                            scrubbing(true)
                        },
                        onDragEnd = {
                            dragged?.let { seek(scrubPositionMs(it, duration)) }
                            dragged = null
                            scrubbing(false)
                        },
                        onDragCancel = {
                            dragged = null
                            scrubbing(false)
                        },
                    ) { change, _ -> dragged = scrubFraction(change.position.x, size.width.toFloat()) }
                },
        ) {
            val track = Modifier.align(Alignment.CenterStart).height(4.dp).clip(CircleShape)
            val buffered = if (durationMs > 0L) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
            Box(track.fillMaxWidth().background(colors.inkPrimary.copy(alpha = 0.26f)))
            Box(track.width(maxWidth * buffered).background(colors.inkPrimary.copy(alpha = 0.26f)))
            Box(track.width(maxWidth * played).background(colors.inkPrimary))
            val thumb = if (dragged != null) 22.dp else 16.dp
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = maxWidth * played - thumb / 2)
                    .size(thumb)
                    .background(colors.inkPrimary, CircleShape),
            )
        }
        Text("−" + formatTimecode((durationMs - shownMs).coerceAtLeast(0L)), style = time, color = colors.inkPrimary)
    }
}

/** The previous, current and next show as one timeline. The previous one can be tapped where it can be replayed. */
@Composable
internal fun TouchLiveTimeline(
    programmes: LiveProgrammes,
    nowMs: Long,
    fallbackTitle: String,
    clock: (Long) -> String,
    onReplayPrevious: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SlateSpace.s4)) {
        programmes.segments.forEach { segment ->
            val programme = when (segment) {
                LiveSegment.PREVIOUS -> programmes.previous
                LiveSegment.NOW -> programmes.current
                LiveSegment.NEXT -> programmes.next
            }
            val isNow = segment == LiveSegment.NOW
            val replay = onReplayPrevious.takeIf { segment == LiveSegment.PREVIOUS }
            val label = programme?.let { "${clock(it.startMs)} ${it.title}" }
                ?: fallbackTitle.ifBlank { "No guide information" }
            Column(
                modifier = Modifier
                    .weight(if (isNow) 2.4f else 1f)
                    .then(
                        if (replay != null) {
                            Modifier.touchClickable(onClick = replay)
                                .semantics(mergeDescendants = true) { contentDescription = "Watch again, $label" }
                        } else {
                            Modifier
                        },
                    )
                    .heightIn(min = 48.dp),
            ) {
                val current = programmes.current
                val progress = if (isNow && current != null) {
                    ((nowMs - current.startMs).toFloat() / (current.endMs - current.startMs)).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Box(
                    Modifier
                        .padding(vertical = SlateSpace.s8)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.inkPrimary.copy(alpha = 0.26f)),
                ) {
                    Box(Modifier.fillMaxWidth(progress).height(4.dp).background(colors.stateLive))
                }
                Text(
                    label,
                    style = TouchType.caption.copy(fontWeight = if (isNow) FontWeight.Bold else FontWeight.Medium),
                    color = if (isNow) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Everything is ignored while locked. A tap shows the padlock; holding it unlocks, filling a ring as it
 * goes. A screen reader unlocks with the padlock's own action.
 */
@Composable
internal fun LockOverlay(lock: PlayerLock, onEvent: (LockEvent) -> Unit, alwaysShowPadlock: Boolean, modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    val haptics = LocalHapticFeedback.current
    val event by rememberUpdatedState(onEvent)
    var holding by remember { mutableStateOf(false) }
    var held by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(holding) {
        held = 0f
        if (!holding) return@LaunchedEffect
        // Frame time, not an animation: the device's animation scale must not shorten the hold
        val start = withFrameMillis { it }
        while (held < 1f) held = withFrameMillis { holdFraction(it - start) }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        event(LockEvent.HOLD_COMPLETE)
    }
    LaunchedEffect(lock.hintNonce, holding) {
        if (holding) return@LaunchedEffect
        kotlinx.coroutines.delay(LOCK_HINT_MS)
        event(LockEvent.HINT_TIMEOUT)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { event(LockEvent.TAP) } },
    ) {
        if (lock.hint || holding || alwaysShowPadlock) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(SlateSpace.s10),
            ) {
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .background(colors.surfaceOverlay, CircleShape)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    holding = true
                                    tryAwaitRelease()
                                    holding = false
                                },
                            )
                        }
                        .semantics {
                            contentDescription = "Screen locked"
                            role = Role.Button
                            onClick(label = "Unlock") {
                                event(LockEvent.HOLD_COMPLETE)
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        progress = { held },
                        modifier = Modifier.fillMaxSize().padding(SlateSpace.s4),
                        color = colors.inkPrimary,
                        trackColor = colors.hairlineRail,
                        strokeWidth = 4.dp,
                    )
                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(32.dp))
                }
                Text(
                    "Hold to unlock",
                    style = TouchType.meta.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    modifier = Modifier
                        .background(colors.surfaceOverlay, SlateShapes.md)
                        .padding(horizontal = SlateSpace.s10, vertical = SlateSpace.s6),
                )
            }
        }
    }
}

/** A list over the bottom of the picture (phone) or beside it (wide screens). Taps outside close it. */
@Composable
internal fun PlayerSheet(
    title: String,
    side: Boolean,
    onClose: () -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    tabs: (@Composable () -> Unit)? = null,
    scrollTo: Int = 0,
    content: LazyListScope.() -> Unit,
) {
    val colors = SlateTheme.colors
    val list = rememberLazyListState()
    LaunchedEffect(title, scrollTo) { list.scrollToItem(scrollTo.coerceAtLeast(0)) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } })
        val frame = if (side) {
            Modifier.align(Alignment.CenterEnd).width(340.dp.coerceAtMost(maxWidth * 0.6f)).fillMaxSize()
        } else {
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight * 0.75f)
        }
        Column(
            modifier = frame
                .clip(if (side) SlateShapes.md else SlateShapes.xl)
                .background(colors.rail)
                // Taps on the list's own space stay in it
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = SlateSpace.s4, end = SlateSpace.s4, top = SlateSpace.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) TouchIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
                Text(
                    title,
                    style = TouchType.section,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (onBack == null) SlateSpace.s16 else SlateSpace.s4)
                        .semantics { heading() },
                )
                TouchIconButton(Icons.Rounded.Close, "Close", onClose)
            }
            tabs?.invoke()
            LazyColumn(state = list, modifier = Modifier.weight(1f, fill = side), content = content)
        }
    }
}

/** One choice in a sheet, ticked when it is the one in use. */
@Composable
internal fun SheetChoice(label: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .touchClickable(onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .heightIn(min = 52.dp)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Box(Modifier.size(22.dp)) {
            if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.inkPrimary)
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = TouchType.button, color = colors.inkPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = TouchType.meta, color = colors.inkSecondary)
        }
    }
}

/** A row that opens another list, with what is chosen there now. */
@Composable
internal fun SheetLink(title: String, value: String, onClick: () -> Unit) {
    val colors = SlateTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .touchClickable(onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .heightIn(min = 52.dp)
            .padding(horizontal = SlateSpace.s16, vertical = SlateSpace.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
    ) {
        Text(title, style = TouchType.button, color = colors.inkPrimary)
        Text(
            value,
            style = TouchType.body,
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.inkMuted)
    }
}

/** A question or failure that takes the whole screen until it is answered. */
@Composable
internal fun PlayerPrompt(
    title: String,
    body: String,
    seeThrough: Boolean,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (seeThrough) colors.canvas.copy(alpha = 0.82f) else colors.canvas)
            .pointerInput(Unit) { detectTapGestures {} },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .verticalScroll(rememberScrollState())
                .padding(SlateSpace.s16),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(SlateSpace.s8),
        ) {
            Text(title, style = TouchType.pageTitle, color = colors.inkPrimary, textAlign = TextAlign.Center)
            Text(body, style = TouchType.body, color = colors.inkSecondary, textAlign = TextAlign.Center)
            actions()
        }
    }
}
