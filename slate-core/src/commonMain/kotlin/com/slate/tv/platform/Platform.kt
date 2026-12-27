package com.slate.tv.platform

/** What the shared code needs from each platform. */
expect fun currentTimeMillis(): Long

/** Unicode NFKD: splits accents from letters and folds compatibility forms. */
expect fun normalizeNfkd(text: String): String

/** [value] with [decimals] decimal places and a `.` separator. */
expect fun formatFixed(value: Double, decimals: Int): String

/** The same time of day [days] later in the device's time zone. */
expect fun addLocalDays(epochMs: Long, days: Int): Long

/** True when [epochMs] falls on a Saturday or Sunday in the device's time zone. */
expect fun isLocalWeekend(epochMs: Long): Boolean

/** A thread-safe cache for values worked out from a string. */
expect class Memo<V : Any>() {
    fun getOrPut(key: String, value: () -> V): V
}
