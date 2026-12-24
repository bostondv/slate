package com.slate.tv.data.repo

import com.slate.tv.data.db.SlateDatabase
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps what a screen last read from the catalogue and hands it back while the database is unchanged.
 * Screens reload every time they open; re-reading tens of thousands of rows for the same answer made
 * them stutter on slow TVs.
 */
internal class ScreenReads(
    private val database: SlateDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val inputs: List<Any?>, val changes: Long, val builtAtMs: Long, val value: Any)

    class Read<T>(val value: T, val builtAtMs: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    /**
     * The value kept under [name] if nothing has been written since it was built, [inputs] (what it
     * depends on outside the database) are equal and it is younger than [maxAgeMs]; else [build]'s.
     * [keep] says whether a fresh value may be kept.
     */
    suspend fun <T : Any> read(
        name: String,
        inputs: List<Any?>,
        maxAgeMs: Long,
        keep: (T) -> Boolean = { true },
        build: suspend () -> T,
    ): Read<T> {
        // Taken before the build, so a write that lands while it runs is not missed
        val changes = changeCount()
        val startedMs = now()
        entries[name]?.let { kept ->
            if (kept.changes == changes && kept.inputs == inputs && startedMs - kept.builtAtMs in 0 until maxAgeMs) {
                @Suppress("UNCHECKED_CAST")
                return Read(kept.value as T, kept.builtAtMs)
            }
        }
        val value = build()
        if (keep(value)) entries[name] = Entry(inputs, changes, startedMs, value) else entries.remove(name)
        return Read(value, startedMs)
    }

    fun clear() = entries.clear()

    /**
     * Rows written through the database's writing connection so far, by anyone. Inside a transaction
     * so it is that connection which answers; SQLite counts per connection.
     */
    private fun changeCount(): Long = database.runInTransaction(
        Callable {
            database.query("SELECT total_changes()", null).use { cursor ->
                cursor.moveToFirst()
                cursor.getLong(0)
            }
        },
    )
}
