package com.slate.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * SLATE rail brand lockup (BOZ-23).
 *
 * - Collapsed (72dp rail): renders ONLY the stepped 3-square RGB broadcast mark centered cleanly
 *   at x = 18dp inside the 72dp rail.
 * - Expanded (216dp rail): keeps the EXACT same RGB mark in the exact same position and size,
 *   while smoothly revealing the custom vectorized condensed SLATE wordmark to its right.
 * - Zero vertical or horizontal jump on rail expansion/collapse.
 */
@Composable
fun SlateBrandMark(
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val reducedMotion = SlateTheme.isReducedMotion

    val wordmarkProgress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 160,
            easing = FastOutSlowInEasing,
        ),
        label = "SlateWordmarkReveal",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clipToBounds()
            .semantics { contentDescription = "SLATE" },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.padding(start = SlateSpace.s18),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SlateRgbMark(
                modifier = Modifier.size(width = 36.dp, height = 16.dp),
            )

            Spacer(modifier = Modifier.width(SlateSpace.s12))

            SlateWordmark(
                color = colors.inkPrimary,
                modifier = Modifier
                    .size(width = 51.dp, height = 17.dp)
                    .graphicsLayer {
                        alpha = wordmarkProgress
                        translationX = (1f - wordmarkProgress) * -6.dp.toPx()
                    },
            )
        }
    }
}

/**
 * Precision-cut 3-square RGB broadcast registration mark (#E5483B, #22C55E, #3B82F6).
 * Subtle stepped vertical cadence (Red -> Green -> Blue) with razor-sharp top specular
 * highlight and bottom grounding edge inside a fixed 36x16 coordinate grid.
 */
@Composable
fun SlateRgbMark(
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val topHighlight = Color.White.copy(alpha = 0.24f)
    val bottomEdge = colors.canvas.copy(alpha = 0.40f)

    Canvas(modifier = modifier) {
        val sx = size.width / 36f
        val sy = size.height / 16f

        val squareW = 10f * sx
        val squareH = 10f * sy
        val highlightH = (1f * sy).coerceAtLeast(1f)
        val shadowH = (0.75f * sy).coerceAtLeast(1f)

        val blocks = listOf(
            Triple(0f, 5f, colors.rgbRed),
            Triple(13f, 3f, colors.rgbGreen),
            Triple(26f, 1f, colors.rgbBlue),
        )

        blocks.forEach { (gx, gy, blockColor) ->
            val left = gx * sx
            val top = gy * sy
            // Main archival color block
            drawRect(
                color = blockColor,
                topLeft = Offset(left, top),
                size = Size(squareW, squareH),
            )
            // Crisp top inner specular hairline
            drawRect(
                color = topHighlight,
                topLeft = Offset(left, top),
                size = Size(squareW, highlightH),
            )
            // Grounding bottom registration edge
            drawRect(
                color = bottomEdge,
                topLeft = Offset(left, top + squareH - shadowH),
                size = Size(squareW, shadowH),
            )
        }
    }
}

/**
 * Custom condensed geometric grotesque SLATE wordmark drawn as pure vector paths (zero 3P IP,
 * zero external font dependency). Normalized on a 72x24 unit grid (3:1 aspect ratio).
 */
@Composable
fun SlateWordmark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 72f
        val sy = size.height / 24f

        fun Path.m(x: Float, y: Float) = moveTo(x * sx, y * sy)
        fun Path.l(x: Float, y: Float) = lineTo(x * sx, y * sy)

        val wordPath = Path().apply {
            fillType = PathFillType.EvenOdd

            // S (x = 0..12)
            m(1.4f, 0f)
            l(10.6f, 0f)
            l(12f, 1.4f)
            l(12f, 6.2f)
            l(8.6f, 6.2f)
            l(8.6f, 3.4f)
            l(3.4f, 3.4f)
            l(3.4f, 9.8f)
            l(10.6f, 9.8f)
            l(12f, 11.2f)
            l(12f, 22.6f)
            l(10.6f, 24f)
            l(1.4f, 24f)
            l(0f, 22.6f)
            l(0f, 17.8f)
            l(3.4f, 17.8f)
            l(3.4f, 20.6f)
            l(8.6f, 20.6f)
            l(8.6f, 13.2f)
            l(1.4f, 13.2f)
            l(0f, 11.8f)
            l(0f, 1.4f)
            close()

            // L (x = 15.5..26.5)
            m(15.5f, 0f)
            l(18.9f, 0f)
            l(18.9f, 20.6f)
            l(26.5f, 20.6f)
            l(26.5f, 24f)
            l(15.5f, 24f)
            close()

            // A outer (x = 29.0..42.6)
            m(33.8f, 0f)
            l(37.8f, 0f)
            l(42.6f, 24f)
            l(39.1f, 24f)
            l(38.0f, 18.2f)
            l(33.6f, 18.2f)
            l(32.5f, 24f)
            l(29.0f, 24f)
            close()

            // A inner counter (EvenOdd cutout)
            m(35.8f, 4.6f)
            l(37.5f, 14.8f)
            l(34.1f, 14.8f)
            close()

            // T (x = 44.6..57.0)
            m(44.6f, 0f)
            l(57.0f, 0f)
            l(57.0f, 3.4f)
            l(52.5f, 3.4f)
            l(52.5f, 24f)
            l(49.1f, 24f)
            l(49.1f, 3.4f)
            l(44.6f, 3.4f)
            close()

            // E (x = 60.5..72.0)
            m(60.5f, 0f)
            l(72.0f, 0f)
            l(72.0f, 3.4f)
            l(63.9f, 3.4f)
            l(63.9f, 10.1f)
            l(70.4f, 10.1f)
            l(70.4f, 13.5f)
            l(63.9f, 13.5f)
            l(63.9f, 20.6f)
            l(72.0f, 20.6f)
            l(72.0f, 24f)
            l(60.5f, 24f)
            close()
        }

        drawPath(path = wordPath, color = color)
    }
}
