package com.slate.tv.ui.touch

import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.ui.screens.GUIDE_FUTURE_HOURS
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* The time maths of the touch guides. Plain functions, so they can be tested without a screen. */

internal const val LIVE_SLOT_MS = 30L * 60_000L

private const val HOUR_MS = 60L * 60_000L

/** The stretch of time a guide covers, anchored on the half hour it was opened in. */
internal data class GuideSpan(val startMs: Long, val anchorMs: Long, val endMs: Long)

internal fun slotOf(ms: Long): Long = ms - ms.mod(LIVE_SLOT_MS)

internal fun guideSpan(nowMs: Long, pastMs: Long): GuideSpan {
    val anchor = slotOf(nowMs)
    return GuideSpan(anchor - pastMs, anchor, slotOf(nowMs + GUIDE_FUTURE_HOURS * HOUR_MS) + LIVE_SLOT_MS)
}

/**
 * The phone's time strip: every half hour of the span, with null ("Now") where the current half hour is.
 * Earlier times sit to its left.
 */
internal fun timeStrip(span: GuideSpan, nowMs: Long): List<Long?> {
    val current = slotOf(nowMs)
    val past = generateSequence(span.startMs) { it + LIVE_SLOT_MS }.takeWhile { it < current }.toList()
    val ahead = generateSequence(current + LIVE_SLOT_MS) { it + LIVE_SLOT_MS }.takeWhile { it < span.endMs }.toList()
    return past + listOf<Long?>(null) + ahead
}

/** A chosen time that has left the strip goes back to now. */
internal fun chosenTime(chosenMs: Long?, span: GuideSpan, nowMs: Long): Long? =
    chosenMs?.takeIf { it >= span.startMs && it < span.endMs && slotOf(it) != slotOf(nowMs) }

internal fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** The days the span touches, earliest first. */
internal fun spanDays(span: GuideSpan, zone: ZoneId): List<LocalDate> {
    val last = localDate(span.endMs - 1, zone)
    return generateSequence(localDate(span.startMs, zone)) { it.plusDays(1) }.takeWhile { it <= last }.toList()
}

/** The half hours of [day] the span can show. */
internal fun timesOfDay(span: GuideSpan, day: LocalDate, zone: ZoneId): List<Long> =
    generateSequence(span.startMs) { it + LIVE_SLOT_MS }
        .takeWhile { it < span.endMs }
        .filter { localDate(it, zone) == day }
        .toList()

internal fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern("EEE d", Locale.US))
}

internal fun GuideProgrammeModel.airsAt(ms: Long): Boolean = startMs <= ms && endMs > ms

internal fun programmeAt(programmes: List<GuideProgrammeModel>?, ms: Long): GuideProgrammeModel? =
    programmes?.firstOrNull { it.airsAt(ms) }

/** The next one to start after [current], or after [ms] when nothing is on. */
internal fun programmeAfter(programmes: List<GuideProgrammeModel>?, current: GuideProgrammeModel?, ms: Long): GuideProgrammeModel? {
    val from = current?.endMs ?: ms
    return programmes?.firstOrNull { it.startMs >= from }
}

internal fun airedFraction(programme: GuideProgrammeModel, nowMs: Long): Float =
    ((nowMs - programme.startMs).toFloat() / (programme.endMs - programme.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f)

/** How far along the grid [ms] sits, in the unit of [perHour]. */
internal fun gridOffset(ms: Long, startMs: Long, perHour: Float): Float = (ms - startMs) * perHour / HOUR_MS

// Words

private val SHORT = DateTimeFormatter.ofPattern("h:mm", Locale.US)
private val FULL = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.US)

private fun at(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone)

internal fun shortClock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = SHORT.format(at(ms, zone))

internal fun fullClock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = FULL.format(at(ms, zone))

/** A strip or ruler label: the weekday at midnight, since the past can reach back several days. */
internal fun slotLabel(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val time = at(ms, zone)
    return if (time.hour == 0 && time.minute == 0) WEEKDAY.format(time) else SHORT.format(time)
}

internal fun timeRange(startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    "${shortClock(startMs, zone)} – ${shortClock(endMs, zone)}"

/** "9:30 – 11:30 PM", with the weekday in front when it isn't today. */
internal fun whenLabel(startMs: Long, endMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val day = if (localDate(startMs, zone) == localDate(nowMs, zone)) "" else WEEKDAY.format(at(startMs, zone)) + " "
    return "$day${shortClock(startMs, zone)} – ${fullClock(endMs, zone)}"
}
