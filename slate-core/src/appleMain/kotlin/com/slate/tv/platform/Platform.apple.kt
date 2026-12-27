@file:OptIn(BetaInteropApi::class)

package com.slate.tv.platform

import kotlinx.cinterop.BetaInteropApi
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSDate
import platform.Foundation.NSLocale
import platform.Foundation.NSLock
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.decomposedStringWithCompatibilityMapping
import platform.Foundation.stringWithFormat
import platform.Foundation.timeIntervalSince1970

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

actual fun normalizeNfkd(text: String): String =
    NSString.create(string = text).decomposedStringWithCompatibilityMapping

// Without a locale, stringWithFormat always uses a `.` separator
actual fun formatFixed(value: Double, decimals: Int): String = NSString.stringWithFormat("%.${decimals}f", value)

private fun dateAt(epochMs: Long): NSDate = NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0)

actual fun addLocalDays(epochMs: Long, days: Int): Long {
    val date = NSCalendar.currentCalendar.dateByAddingUnit(NSCalendarUnitDay, days.toLong(), dateAt(epochMs), 0u)
    return (checkNotNull(date).timeIntervalSince1970 * 1000).toLong()
}

actual fun isLocalWeekend(epochMs: Long): Boolean {
    // Sunday is 1, Saturday is 7
    val day = NSCalendar.currentCalendar.component(platform.Foundation.NSCalendarUnitWeekday, dateAt(epochMs))
    return day == 1L || day == 7L
}

actual class Memo<V : Any> actual constructor() {
    private val values = HashMap<String, V>()
    private val lock = NSLock()

    actual fun getOrPut(key: String, value: () -> V): V {
        lock.lock()
        try {
            return values.getOrPut(key, value)
        } finally {
            lock.unlock()
        }
    }
}
