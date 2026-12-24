package com.slate.tv.player

import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveProgrammesTest {
    private val hour = 3_600_000L
    private fun show(title: String, startHour: Int, endHour: Int) =
        GuideProgrammeModel("epg", title, "", startHour * hour, endHour * hour)

    private val guide = listOf(show("Early", 1, 2), show("Before", 2, 3), show("Now", 3, 5), show("Next", 5, 6))

    private fun channel(catchUpDays: Int) = LiveCardModel(
        channelKey = "1:live:1", streamId = "1", channelNum = 1, channelName = "One", categoryId = "c",
        categoryName = "C", logoUrl = "", streamUrl = "", isFavorite = false, nowTitle = "Now",
        nowDescription = "", nextTitle = "", remainingLabel = "", progressFraction = 0f, qualityLabel = "",
        catchUpDays = catchUpDays,
    )

    @Test
    fun picksTheShowsEitherSideOfNow() {
        val live = liveProgrammes(guide, 4 * hour)
        assertEquals("Before", live.previous?.title)
        assertEquals("Now", live.current?.title)
        assertEquals("Next", live.next?.title)
        assertEquals(LiveSegment.entries.toList(), live.segments)
    }

    @Test
    fun noGuideLeavesOnlyTheCurrentSegment() {
        val live = liveProgrammes(emptyList(), 4 * hour)
        assertNull(live.current)
        assertEquals(listOf(LiveSegment.NOW), live.segments)
    }

    @Test
    fun replayNeedsCatchUpThatStillHoldsTheShow() {
        val before = guide[1]
        assertTrue(channel(catchUpDays = 1).canReplay(before, 4 * hour))
        assertFalse(channel(catchUpDays = 0).canReplay(before, 4 * hour))
        assertFalse(channel(catchUpDays = 1).canReplay(before, 27 * hour))
        assertFalse(channel(catchUpDays = 1).canReplay(null, 4 * hour))
    }
}
