package com.slate.tv.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How far to scroll so a focused item is in view: nothing when it already is, otherwise just enough, with
 * [before] and [after] kept clear around it.
 */
internal fun calmScrollDistance(offset: Float, size: Float, container: Float, before: Float = 0f, after: Float = 0f): Float {
    val start = offset - before
    val end = offset + size + after
    return when {
        start >= 0f && end <= container -> 0f
        // Taller than the page: its top matters more
        end - start > container -> start
        start < 0f -> start
        else -> end - container
    }
}

@OptIn(ExperimentalFoundationApi::class)
private class CalmScrollSpec(private val before: Float, private val after: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        calmScrollDistance(offset, size, containerSize, before, after)
}

/** A focused button inside asks for all of this to be shown, so the page never stops halfway through it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bringWhole(): Modifier {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val whole = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())

            override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
        }
    }
    return bringIntoViewResponder(whole).onSizeChanged { size = it }
}

/** What a TV does by default: the focused item settles a third of the way in. Sideways rows keep it. */
@OptIn(ExperimentalFoundationApi::class)
private val LocalRowScrollSpec = staticCompositionLocalOf<BringIntoViewSpec?> { null }

/**
 * Pages scroll only when the focused thing isn't fully on screen. Android TV's default moves the page on every
 * focus change, so even left and right between two buttons made it jump.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CalmScroll(before: Dp = 0.dp, after: Dp = 0.dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, before, after) {
        with(density) { CalmScrollSpec(before.toPx(), after.toPx()) }
    }
    val rowSpec = LocalRowScrollSpec.current ?: LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, LocalRowScrollSpec provides rowSpec, content = content)
}

/** Around a sideways row inside [CalmScroll]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RowScroll(content: @Composable () -> Unit) {
    val spec = LocalRowScrollSpec.current ?: LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
