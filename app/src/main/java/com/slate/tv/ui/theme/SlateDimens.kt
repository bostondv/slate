package com.slate.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Spacing scale. Names are the dp value so call sites read like the design spec
 * (`SlateSpace.s16`); every padding and gap in the UI comes from this list.
 */
object SlateSpace {
    val s0 = 0.dp
    val s1 = 1.dp
    val s2 = 2.dp
    val s3 = 3.dp
    val s4 = 4.dp
    val s5 = 5.dp
    val s6 = 6.dp
    val s8 = 8.dp
    val s10 = 10.dp
    val s12 = 12.dp
    val s14 = 14.dp
    val s16 = 16.dp
    val s18 = 18.dp
    val s20 = 20.dp
    val s24 = 24.dp
    val s28 = 28.dp
    val s32 = 32.dp
    val s36 = 36.dp
    val s44 = 44.dp
    val s48 = 48.dp
}

/** Corner radii, smallest to largest. Cards and pills use [md]; chips and badges [sm]. */
object SlateRadius {
    val hairline = 1.5.dp
    val xs = 2.dp
    val xsPlus = 3.dp
    val sm = 4.dp
    val md = 6.dp
    val lg = 8.dp
    val xl = 10.dp
}

object SlateShapes {
    val hairline = RoundedCornerShape(SlateRadius.hairline)
    val xs = RoundedCornerShape(SlateRadius.xs)
    val xsPlus = RoundedCornerShape(SlateRadius.xsPlus)
    val sm = RoundedCornerShape(SlateRadius.sm)
    val md = RoundedCornerShape(SlateRadius.md)
    val lg = RoundedCornerShape(SlateRadius.lg)
    val xl = RoundedCornerShape(SlateRadius.xl)
}

/** Fixed layout sizes shared across screens. */
object SlateSize {
    val railCollapsed = 72.dp
    val railExpanded = 216.dp
    /** Left edge of all text and artwork, measured from the rail (or +[railCollapsed] on full-screen layers). */
    val edgeStart = 36.dp
    val edgeEnd = 48.dp
    val edgeTop = 28.dp
    val edgeBottom = 27.dp
    /** Gap between artwork and its focus ring. */
    val focusGap = 2.dp
    val focusBorder = 2.dp
    val hairline = 1.dp
    val subNavHeight = 54.dp
    val navItemHeight = 48.dp
    val activeIndicatorWidth = 3.dp
    val activeIndicatorHeight = 22.dp
    val savilleBlockWidth = 14.dp
    val savilleBlockHeight = 6.dp
    val posterWidth = 112.dp
    val posterGap = 12.dp
    val liveCardWidth = 208.dp
    val progressBarHeight = 2.dp
}
