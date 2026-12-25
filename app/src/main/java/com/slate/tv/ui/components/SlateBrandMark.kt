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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme

/**
 * Canonical SLATE brand lockup (Phosphor Triad + heavy condensed wordmark).
 *
 * - Collapsed (72dp rail): renders ONLY the 30x30dp Phosphor Triad centered on the rail's 35dp
 *   optical spine (x = 20dp..50dp, aligned with nav icons and the profile avatar).
 * - Expanded (216dp rail): keeps the EXACT same Phosphor Triad in the exact same position, size,
 *   and shape while smoothly revealing the SLATE wordmark to its right.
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
                    .size(width = 66.dp, height = 20.dp)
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

/** The wordmark on its 540 by 164 grid, letter for letter the path in `brand/slate-lockup-dark.svg`. */
internal const val WORDMARK_PATH =
    "M50.9 164.8Q40 164.8 30.9 162.6Q21.9 160.4 15 155Q8.1 149.7 4.1 140Q0 130.4 0 115.3Q0 114.6 0 112.9" +
    "Q0 111.3 0.2 110.4L34.7 110.4Q34.9 111.5 34.8 112.8Q34.7 114.1 34.7 115Q34.7 122.7 36.4 126.9" +
    "Q38.1 131.1 41.4 132.8Q44.7 134.6 49.5 134.6Q52.3 134.6 54.7 134Q57 133.4 58.7 132" +
    "Q60.5 130.6 61.6 128.6Q62.8 126.7 63.3 124Q63.7 121.3 63.7 117.8Q63.7 112.5 61.2 108.7" +
    "Q58.6 105 54.3 102.6Q50 100.1 44.4 97.7Q38.8 95.3 32.9 92.7Q27 90.1 21.6 86.7Q16.3 83.2 11.9 77.9" +
    "Q7.4 72.7 4.9 65.3Q2.3 57.8 2.3 47.6Q2.3 34.6 6.2 25.3Q10 16 16.9 10.1Q23.7 4.3 32.4 1.8" +
    "Q41.2 -0.8 50.7 -0.8Q60.9 -0.8 69.3 1.5Q77.7 3.9 84.1 9.2Q90.5 14.6 94 22.9Q97.4 31.3 97.4 43.9" +
    "L97.4 49.4L63.3 49.4L63.3 46.4Q63.3 41.1 62.3 37.3Q61.4 33.6 58.7 31.7Q56 29.7 51.2 29.7" +
    "Q47.2 29.7 44.4 31.2Q41.6 32.7 40.1 35.6Q38.6 38.5 38.6 43.2Q38.6 49 41.3 52.8Q44 56.7 48.5 59.4" +
    "Q53 62.2 58.4 64.6Q63.7 66.9 69.7 69.3Q75.6 71.8 80.9 75.3Q86.3 78.7 90.8 83.9Q95.3 89 98 96.3" +
    "Q100.7 103.6 100.7 113.6Q100.7 131.3 94.5 142.5Q88.4 153.6 77.1 159.2Q65.8 164.8 50.9 164.8Z" +
    "M113.7 162L113.7 2L149.5 2L149.5 131.1L200.4 131.1L200.4 162ZM207.4 162L243.7 2L292.6 2L328.8 162" +
    "L291.2 162L285.1 132.5L250 132.5L244 162ZM254.7 102.9L280.2 102.9L272.8 61.1Q272.3 59.2 271.9 56" +
    "Q271.4 52.7 270.7 49Q270 45.3 269.5 41.4Q269.1 37.6 268.6 34.6L266.7 34.6Q266.3 38.3 265.5 43.2" +
    "Q264.7 48 264 52.8Q263.3 57.6 262.6 61.1ZM361.5 162L361.5 33.2L326.8 33.2L326.8 2L431.5 2L431.5 33.2" +
    "L397.3 33.2L397.3 162ZM445.5 162L445.5 2L538 2L538 32.7L481.3 32.7L481.3 65.3L529.7 65.3L529.7 96.2" +
    "L481.3 96.2L481.3 131.3L539.2 131.3L539.2 162Z"

private const val WORDMARK_WIDTH = 540f
private const val WORDMARK_HEIGHT = 164f

/**
 * The SLATE wordmark: heavy, condensed capitals, drawn from the same open typeface (Archivo) as the big titles here and
 * on getslate.fyi, and spaced by hand. Keep the 540:164 shape when sizing it.
 */
@Composable
fun SlateWordmark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    val word = remember { PathParser().parsePathString(WORDMARK_PATH).toPath() }
    Canvas(modifier = modifier) {
        scale(size.width / WORDMARK_WIDTH, size.height / WORDMARK_HEIGHT, pivot = Offset.Zero) { drawPath(word, color) }
    }
}

/**
 * The three phosphor colours as one bar, as across the top of the TV banner. For the few places that carry the brand:
 * the open tab, "Who's watching?" and setup.
 */
@Composable
fun SlateRgbBar(modifier: Modifier = Modifier) {
    val colors = SlateTheme.colors
    Canvas(modifier) {
        val third = Size(size.width / 3f, size.height)
        listOf(colors.rgbRed, colors.rgbGreen, colors.rgbBlue).forEachIndexed { i, color ->
            drawRect(color, topLeft = Offset(third.width * i, 0f), size = third)
        }
    }
}
