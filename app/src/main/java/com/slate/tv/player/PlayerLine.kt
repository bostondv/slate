package com.slate.tv.player

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slate.tv.ui.components.LockableIcon
import com.slate.tv.ui.components.focusWhen
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import com.slate.tv.ui.theme.SlateTitleFont
import java.util.Date

// The Line design: title, one timeline, one row of controls, and the paused badge. Sizes are dp on 960x540.

internal val playerTitleStyle = TextStyle(
    fontFamily = SlateTitleFont,
    fontSize = 32.sp,
    lineHeight = 36.sp,
    fontWeight = FontWeight.ExtraBold,
)

internal fun playerText(size: Int, weight: FontWeight = FontWeight.Medium) = TextStyle(
    fontSize = size.sp,
    lineHeight = (size * 1.3f).sp,
    fontWeight = weight,
    fontFeatureSettings = "tnum",
)

@Composable
internal fun rememberWallClock(): (Long) -> String {
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    return { ms -> format.format(Date(ms)) }
}

/** Bottom gradient that keeps the line readable. */
@Composable
internal fun PlayerScrim(height: Dp, modifier: Modifier = Modifier) {
    val canvas = SlateTheme.colors.canvas
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.42f to canvas.copy(alpha = 0.66f),
                    1f to canvas.copy(alpha = 0.96f),
                ),
            ),
    )
}

@Composable
internal fun LineTitle(title: String, detail: String) {
    val colors = SlateTheme.colors
    Column(modifier = Modifier.padding(bottom = SlateSpace.s16)) {
        Text(title, style = playerTitleStyle, color = colors.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail.isNotBlank()) {
            Text(detail, style = playerText(14, FontWeight.Normal), color = colors.inkSecondary, maxLines = 1)
        }
    }
}

/** Movies, series and catch-up: one timeline, the position under the playhead and the end time. */
@Composable
internal fun VodLine(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    speed: Float,
    seekSeconds: Int,
    focused: Boolean,
    onClick: () -> Unit,
) {
    val colors = SlateTheme.colors
    val clock = rememberWallClock()
    val played = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val buffered = if (durationMs > 0L) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .semantics { contentDescription = "Timeline" }
            .focusWhen(focused)
            .focusable()
            .clickable(onClick = onClick),
    ) {
        val track = (if (focused) 8.dp else 6.dp).toPx()
        val top = (size.height - track) / 2f
        val corner = CornerRadius(track / 2f)
        fun bar(fraction: Float, color: Color) {
            drawRoundRect(color, Offset(0f, top), Size(size.width * fraction, track), corner)
        }
        bar(1f, colors.inkPrimary.copy(alpha = 0.26f))
        bar(buffered, colors.inkPrimary.copy(alpha = 0.34f))
        bar(played, colors.inkPrimary)
        drawCircle(
            color = colors.inkPrimary,
            radius = (if (focused) 11.dp else 7.dp).toPx(),
            center = Offset(size.width * played, size.height / 2f),
        )
    }
    Box(modifier = Modifier.padding(top = SlateSpace.s14).fillMaxWidth().height(26.dp)) {
        Row(
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0))
                val width = constraints.maxWidth
                // Under the playhead, but never past the line's left end or into "Ends"
                val center = (width * played).toInt().coerceAtMost(width - 200.dp.roundToPx())
                layout(width, placeable.height) {
                    placeable.place((center - placeable.width / 2).coerceAtLeast(0), 0)
                }
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SlateSpace.s12),
        ) {
            Text(formatTimecode(positionMs), style = playerText(18, FontWeight.Bold), color = colors.inkPrimary)
            if (seekSeconds != 0) {
                Text(seekLabel(seekSeconds), style = playerText(14), color = colors.inkSecondary)
            }
        }
        if (durationMs > 0L) {
            val endsAt = System.currentTimeMillis() + ((durationMs - positionMs).coerceAtLeast(0L) / speed).toLong()
            Text(
                text = "Ends ${clock(endsAt)}",
                style = playerText(15),
                color = colors.inkSecondary,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

internal val PLAYER_CONTROLS_INSET = 37.dp
private val CONTROL_WIDTH = 46.dp
private val CONTROL_HEIGHT = 44.dp

private enum class Cluster { LEFT, CENTER, RIGHT }

private fun PlayerControl.cluster() = when (this) {
    PlayerControl.START_OVER, PlayerControl.GUIDE, PlayerControl.CHANNELS, PlayerControl.LAST_CHANNEL -> Cluster.LEFT
    PlayerControl.EPISODES, PlayerControl.SUBTITLES, PlayerControl.AUDIO, PlayerControl.SOURCE -> Cluster.RIGHT
    else -> Cluster.CENTER
}

private fun PlayerControl.icon(paused: Boolean, favorite: Boolean): ImageVector = when (this) {
    PlayerControl.START_OVER -> Icons.AutoMirrored.Rounded.Undo
    PlayerControl.GUIDE -> Icons.Outlined.CalendarMonth
    PlayerControl.CHANNELS -> Icons.Outlined.Tv
    PlayerControl.LAST_CHANNEL -> Icons.AutoMirrored.Rounded.Undo
    PlayerControl.PREVIOUS_EPISODE -> Icons.Outlined.SkipPrevious
    PlayerControl.BACK_10 -> Icons.Outlined.Replay10
    PlayerControl.PLAY_PAUSE -> if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause
    PlayerControl.FORWARD_10 -> Icons.Outlined.Forward10
    PlayerControl.NEXT_EPISODE -> Icons.Outlined.SkipNext
    PlayerControl.LIVE_START_OVER -> Icons.Outlined.History
    PlayerControl.RECORD -> Icons.Outlined.FiberManualRecord
    PlayerControl.FAVORITE -> if (favorite) Icons.Rounded.Star else Icons.Outlined.StarBorder
    PlayerControl.EPISODES -> Icons.Outlined.ViewCarousel
    PlayerControl.SUBTITLES -> Icons.Outlined.ClosedCaption
    PlayerControl.AUDIO -> Icons.Outlined.GraphicEq
    PlayerControl.SOURCE -> Icons.Outlined.Tune
}

/** Left group, center group (Play/Pause on the screen's center line) and right group. */
@Composable
internal fun ControlsRow(
    controls: List<PlayerControl>,
    focused: PlayerControl?,
    paused: Boolean,
    favorite: Boolean,
    recording: Boolean = false,
    recordLocked: Boolean = false,
    reserveEpisodeSlots: Boolean,
    label: (PlayerControl) -> String,
    onClick: (PlayerControl) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val button: @Composable (PlayerControl) -> Unit = { control ->
        ControlButton(
            icon = control.icon(paused, favorite),
            label = label(control),
            focused = control == focused,
            iconTintOverride = if (control == PlayerControl.RECORD && recording) colors.stateLive else null,
            locked = control == PlayerControl.RECORD && recordLocked,
            iconSize = if (control == PlayerControl.PLAY_PAUSE) 26.dp else 22.dp,
            labelAlignment = when (control) {
                controls.first() -> Alignment.Start
                controls.last() -> Alignment.End
                else -> Alignment.CenterHorizontally
            },
            onClick = { onClick(control) },
        )
    }
    val spacing = Arrangement.spacedBy(SlateSpace.s6)
    Box(modifier = modifier.fillMaxWidth().height(CONTROL_HEIGHT)) {
        Row(Modifier.align(Alignment.CenterStart), horizontalArrangement = spacing) {
            controls.filter { it.cluster() == Cluster.LEFT }.forEach { button(it) }
        }
        Row(Modifier.align(Alignment.Center), horizontalArrangement = spacing) {
            val center = controls.filter { it.cluster() == Cluster.CENTER }
            // A missing first/last episode button keeps its slot so Play/Pause stays centered
            if (reserveEpisodeSlots && PlayerControl.PREVIOUS_EPISODE !in center) Spacer(Modifier.width(CONTROL_WIDTH))
            center.forEach { button(it) }
            if (reserveEpisodeSlots && PlayerControl.NEXT_EPISODE !in center) Spacer(Modifier.width(CONTROL_WIDTH))
        }
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = spacing) {
            controls.filter { it.cluster() == Cluster.RIGHT }.forEach { button(it) }
        }
    }
}

@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    focused: Boolean,
    locked: Boolean,
    iconSize: Dp,
    labelAlignment: Alignment.Horizontal,
    onClick: () -> Unit,
    iconTintOverride: Color? = null,
) {
    val colors = SlateTheme.colors
    Box(modifier = Modifier.size(CONTROL_WIDTH, CONTROL_HEIGHT)) {
        Box(
            modifier = Modifier
                .size(CONTROL_WIDTH, CONTROL_HEIGHT)
                .clip(SlateShapes.md)
                .background(if (focused) colors.ctaPrimaryBg else Color.Transparent)
                .focusWhen(focused)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            LockableIcon(
                icon = icon,
                contentDescription = label,
                tint = when {
                    focused && iconTintOverride != null -> iconTintOverride
                    focused -> colors.ctaPrimaryInk
                    iconTintOverride != null -> iconTintOverride
                    else -> colors.inkPrimary
                },
                size = iconSize,
                locked = locked,
            )
        }
        if (focused) {
            Text(
                text = label,
                style = playerText(12, FontWeight.SemiBold),
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .align(
                        when (labelAlignment) {
                            Alignment.Start -> Alignment.BottomStart
                            Alignment.End -> Alignment.BottomEnd
                            else -> Alignment.BottomCenter
                        },
                    )
                    .wrapContentWidth(labelAlignment, unbounded = true)
                    .offset(y = 21.dp),
            )
        }
    }
}

/** Large pause mark floating slightly above center, readable on any picture. */
@Composable
internal fun PauseBadge(modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Box(
        modifier = modifier
            .size(112.dp)
            .clip(CircleShape)
            .background(colors.canvas.copy(alpha = 0.6f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Pause, contentDescription = "Paused", tint = colors.inkPrimary, modifier = Modifier.size(60.dp))
    }
}
