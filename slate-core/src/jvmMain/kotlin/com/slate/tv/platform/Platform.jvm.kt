package com.slate.tv.platform

import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun normalizeNfkd(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD)

actual fun formatFixed(value: Double, decimals: Int): String = String.format(Locale.US, "%.${decimals}f", value)

private fun calendarAt(epochMs: Long): Calendar = Calendar.getInstance().apply { timeInMillis = epochMs }

actual fun addLocalDays(epochMs: Long, days: Int): Long =
    calendarAt(epochMs).apply { add(Calendar.DAY_OF_YEAR, days) }.timeInMillis

actual fun isLocalWeekend(epochMs: Long): Boolean {
    val day = calendarAt(epochMs).get(Calendar.DAY_OF_WEEK)
    return day == Calendar.SATURDAY || day == Calendar.SUNDAY
}

actual class Memo<V : Any> actual constructor() {
    private val values = ConcurrentHashMap<String, V>()
    actual fun getOrPut(key: String, value: () -> V): V = values.getOrPut(key, value)
}
