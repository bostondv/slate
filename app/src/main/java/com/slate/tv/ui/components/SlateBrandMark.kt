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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * Canonical SLATE brand lockup (Phosphor Triad + custom Archival Grotesk wordmark).
 *
 * - Collapsed (72dp rail): renders ONLY the 30x30dp Phosphor Triad centered on the rail's 35dp
 *   optical spine (x = 20dp..50dp, aligned with nav icons and the profile avatar).
 * - Expanded (216dp rail): keeps the EXACT same Phosphor Triad in the exact same position, size,
 *   and shape while smoothly revealing the custom vectorized condensed SLATE wordmark to its right.
 * - Zero vertical or horizontal jump on rail expansion/collapse.
 *
 * Canonical SVG masters live in `/brand/` at the repository root.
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
            modifier = Modifier.padding(start = SlateSpace.s20),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SlateRgbMark(
                modifier = Modifier.size(30.dp),
            )

            Spacer(modifier = Modifier.width(SlateSpace.s10))

            SlateWordmark(
                color = colors.inkPrimary,
                modifier = Modifier
                    .size(width = 58.dp, height = 21.dp)
                    .graphicsLayer {
                        alpha = wordmarkProgress
                        translationX = (1f - wordmarkProgress) * -6.dp.toPx()
                    },
            )
        }
    }
}

/**
 * SLATE Phosphor Triad mark: three identical 45°-rotated RGB squares (#E5483B, #22C55E, #3B82F6)
 * nested into a right-pointing broadcast triad with an implicit Play silhouette.
 *
 * Normalized on a 256x256 square grid (`brand/slate-symbol-color.svg`). Pass [monochromeColor]
 * for single-color reversed or dark-on-light contexts.
 */
@Composable
fun SlateRgbMark(
    modifier: Modifier = Modifier,
    monochromeColor: Color? = null,
) {
    val colors = SlateTheme.colors
    val red = monochromeColor ?: colors.rgbRed
    val green = monochromeColor ?: colors.rgbGreen
    val blue = monochromeColor ?: colors.rgbBlue

    Canvas(modifier = modifier) {
        val sx = size.width / 256f
        val sy = size.height / 256f

        fun drawDiamond(cx: Float, cy: Float, r: Float, color: Color) {
            val diamond = Path().apply {
                moveTo(cx * sx, (cy - r) * sy)
                lineTo((cx + r) * sx, cy * sy)
                lineTo(cx * sx, (cy + r) * sy)
                lineTo((cx - r) * sx, cy * sy)
                close()
            }
            drawPath(path = diamond, color = color)
        }

        // Red top-left, Green nested right-center, Blue bottom-left (half-diagonal r = 52u)
        drawDiamond(cx = 95f, cy = 68f, r = 52f, color = red)
        drawDiamond(cx = 155f, cy = 128f, r = 52f, color = green)
        drawDiamond(cx = 95f, cy = 188f, r = 52f, color = blue)
    }
}

/**
 * Custom narrow condensed uppercase SLATE wordmark drawn as pure vector paths (zero 3P IP,
 * zero external font dependency). Archival Grotesk with optically raised uniform-weight S
 * (y_mid = 124 on the 256u master grid) and crossbarless chevron A echoing the Phosphor Triad.
 *
 * Normalized on a 450x164 unit grid (2.744:1 aspect ratio, matching `brand/slate-lockup-dark.svg`).
 */
@Composable
fun SlateWordmark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val sx = size.width / 450f
        val sy = size.height / 164f

        fun Path.m(x: Float, y: Float) = moveTo(x * sx, y * sy)
        fun Path.l(x: Float, y: Float) = lineTo(x * sx, y * sy)
        fun Path.c(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
            cubicTo(x1 * sx, y1 * sy, x2 * sx, y2 * sy, x3 * sx, y3 * sy)

        val wordPath = Path().apply {
            // S (x = 0..76, y = 0..164 with ±2u optical overshoot, uniform 21.5u spine)
            m(75f, 40f)
            l(51f, 40f)
            l(51f, 30f)
            c(51f, 22f, 46f, 19f, 38f, 19f)
            c(30f, 19f, 24f, 23f, 24f, 32f)
            l(24f, 42f)
            c(24f, 54f, 29f, 61f, 40f, 67f)
            l(50f, 72f)
            c(68f, 81f, 76f, 92f, 76f, 111f)
            l(76f, 132f)
            c(76f, 152f, 61f, 164f, 38f, 164f)
            c(15f, 164f, 1f, 152f, 1f, 132f)
            l(1f, 120f)
            l(25f, 120f)
            l(25f, 132f)
            c(25f, 141f, 30f, 144f, 38f, 144f)
            c(46f, 144f, 52f, 140f, 52f, 131f)
            l(52f, 114f)
            c(52f, 102f, 47f, 95f, 36f, 89f)
            l(26f, 84f)
            c(8f, 75f, 0f, 64f, 0f, 45f)
            l(0f, 32f)
            c(0f, 12f, 15f, 0f, 38f, 0f)
            c(61f, 0f, 75f, 12f, 75f, 32f)
            close()

            // L (x = 98..166)
            m(98f, 2f)
            l(122f, 2f)
            l(122f, 141f)
            l(166f, 141f)
            l(166f, 162f)
            l(98f, 162f)
            close()

            // A — crossbarless chevron (x = 178..272)
            m(211f, 2f)
            l(239f, 2f)
            l(272f, 162f)
            l(246f, 162f)
            l(225f, 46f)
            l(204f, 162f)
            l(178f, 162f)
            close()

            // T (x = 280..360)
            m(280f, 2f)
            l(360f, 2f)
            l(360f, 23f)
            l(332f, 23f)
            l(332f, 162f)
            l(308f, 162f)
            l(308f, 23f)
            l(280f, 23f)
            close()

            // E (x = 380..450)
            m(380f, 2f)
            l(450f, 2f)
            l(450f, 23f)
            l(404f, 23f)
            l(404f, 71f)
            l(440f, 71f)
            l(440f, 91f)
            l(404f, 91f)
            l(404f, 141f)
            l(450f, 141f)
            l(450f, 162f)
            l(380f, 162f)
            close()
        }

        drawPath(path = wordPath, color = color)
    }
}
