package com.slate.tv.ui.touch

import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.ui.screens.guideSlots
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchLiveTimeTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private fun at(day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(2030, 1, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private val now = at(10, 20, 14)
    private val hour = 60L * 60_000L

    private fun show(start: Long, end: Long, title: String = "Show") = GuideProgrammeModel("c", title, "", start, end)

    @Test
    fun theSpanRunsFromTheHalfHourBackByThePastAndTwelveHoursOn() {
        val span = guideSpan(now, 6 * hour)
        assertEquals(at(10, 20, 0), span.anchorMs)
        assertEquals(at(10, 14, 0), span.startMs)
        assertEquals(at(11, 8, 30), span.endMs)
    }

    @Test
    fun theStripPutsNowWhereTheCurrentHalfHourIs() {
        val strip = timeStrip(guideSpan(now, hour), now)
        assertEquals(listOf(at(10, 19, 0), at(10, 19, 30), null, at(10, 20, 30)), strip.take(4))
        assertEquals(at(11, 8, 0), strip.last())
    }

    @Test
    fun nowMovesAlongTheStripAsTimePasses() {
        val span = guideSpan(now, 0)
        val strip = timeStrip(span, at(10, 20, 40))
        assertEquals(listOf(at(10, 20, 0), null, at(10, 21, 0)), strip.take(3))
    }

    @Test
    fun aChosenTimeThatIsNowOrOutsideTheSpanReadsAsNow() {
        val span = guideSpan(now, hour)
        assertEquals(at(10, 21, 0), chosenTime(at(10, 21, 0), span, now))
        assertNull(chosenTime(at(10, 20, 0), span, now))
        assertNull(chosenTime(at(10, 2, 0), span, now))
        assertNull(chosenTime(null, span, now))
    }

    @Test
    fun daysAndTheirTimesStayInsideTheSpan() {
        val span = guideSpan(now, 24 * hour)
        assertEquals((9..11).map { LocalDate.of(2030, 1, it) }, spanDays(span, zone))
        assertEquals(at(9, 20, 0), timesOfDay(span, LocalDate.of(2030, 1, 9), zone).first())
        assertEquals(at(11, 8, 0), timesOfDay(span, LocalDate.of(2030, 1, 11), zone).last())
        val today = LocalDate.of(2030, 1, 10)
        assertEquals(
            listOf("Yesterday", "Today", "Tomorrow"),
            spanDays(span, zone).map { dayName(it, today) },
        )
    }

    @Test
    fun theProgrammeOnAtATimeAndTheOneAfter() {
        val list = listOf(show(at(10, 19), at(10, 20), "a"), show(at(10, 20), at(10, 21), "b"), show(at(10, 22), at(10, 23), "c"))
        assertEquals("b", programmeAt(list, at(10, 20))?.title)
        assertNull(programmeAt(list, at(10, 21, 30)))
        assertEquals("c", programmeAfter(list, programmeAt(list, at(10, 20)), at(10, 20))?.title)
        assertEquals("c", programmeAfter(list, null, at(10, 21, 30))?.title)
    }

    @Test
    fun airedFractionAndGridPosition() {
        assertEquals(0.5f, airedFraction(show(at(10, 20), at(10, 21)), at(10, 20, 30)), 0.001f)
        assertEquals(1f, airedFraction(show(at(10, 18), at(10, 19)), now), 0f)
        assertEquals(0f, airedFraction(show(at(10, 22), at(10, 23)), now), 0f)
        assertEquals(504f, gridOffset(at(10, 21, 30), at(10, 20), 336f), 0.001f)
    }

    @Test
    fun midnightNamesTheDay() {
        assertEquals("Fri", slotLabel(at(11, 0), zone))
        assertEquals("12:30", slotLabel(at(11, 0, 30), zone))
        assertEquals("9:30 – 11:30 PM", whenLabel(at(10, 21, 30), at(10, 23, 30), now, zone))
        assertEquals("Fri 1:00 – 2:00 AM", whenLabel(at(11, 1), at(11, 2), now, zone))
    }

    @Test
    fun rowsClipOverlapsAndDropWhatCatchUpCannotReach() {
        val list = listOf(show(at(9, 1), at(9, 2), "old"), show(at(10, 19), at(10, 21), "a"), show(at(10, 20, 30), at(10, 22), "b"))
        val slots = guideSlots(list, at(10, 19, 30), at(10, 21, 30), catchUpDays = 1, nowMs = now)
        assertEquals(listOf("a", "b"), slots.map { it.prog.title })
        assertEquals(at(10, 19, 30), slots[0].startMs)
        assertEquals(at(10, 21, 0), slots[1].startMs)
        assertEquals(at(10, 21, 30), slots[1].endMs)
    }
}
