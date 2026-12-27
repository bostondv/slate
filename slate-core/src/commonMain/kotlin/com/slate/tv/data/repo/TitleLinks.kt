package com.slate.tv.data.repo

import com.slate.tv.data.db.writeTransaction
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TitleLinkEntity
import com.slate.tv.data.db.VodItemEntity

/**
 * Keeps history and saved titles attached to the right film or series whatever the catalogue calls it. Rows are keyed
 * by library title; a link says what each one is by name and year, so nothing depends on one source's ids.
 */
class TitleLinks(private val database: SlateDatabase) {
    private val dao = database.titleLinkDao()
    private val syncDao = database.syncDao()

    /** Call before the library changes: afterwards a title that left it can no longer be looked up. */
    suspend fun remember() = database.writeTransaction {
        dao.remember()
        dao.prune()
    }

    /** Call after the library changes: titles whose key is gone are found again by name and year. */
    suspend fun relink() {
        for ((mediaType, lost) in dao.getLost().filter { it.name.isNotBlank() && it.releaseYear > 0 }.groupBy { it.mediaType }) {
            val found = lost.map { it.name }.distinct().chunked(IN_LIMIT).flatMap { dao.getNamed(mediaType, it) }
                .groupBy { it.normalizedTitle to it.releaseYear }
            database.writeTransaction {
                for (link in lost) {
                    found[link.name to link.releaseYear]?.let(::pick)?.let { move(link.itemKey, it.itemKey) }
                }
            }
        }
    }

    /** The library title a [link] stands for, or null when it has none or cannot tell two apart. */
    suspend fun find(link: TitleLinkEntity): VodItemEntity? {
        if (link.name.isBlank() || link.releaseYear <= 0) return null
        return pick(dao.getNamed(link.mediaType, listOf(link.name)).filter { it.releaseYear == link.releaseYear })
    }

    suspend fun move(old: String, new: String) {
        syncDao.dropOlderHistory(old, new)
        syncDao.moveHistory(old, new)
        syncDao.dropHistory(old)
        syncDao.moveSaved(old, new)
        syncDao.dropSaved(old)
        syncDao.moveReminders(old, new)
        syncDao.dropReminders(old)
        syncDao.dropOlderVotes(old, new)
        syncDao.moveVotes(old, new)
        syncDao.dropVotes(old)
        dao.move(old, new)
    }

    /** Two known titles sharing a name and year are different films; unmatched copies of one are not. */
    private fun pick(items: List<VodItemEntity>): VodItemEntity? {
        val known = items.filter { it.tmdbId != null }
        return if (known.isEmpty()) items.maxByOrNull { it.sourceCount } else known.singleOrNull()
    }

    private companion object {
        const val IN_LIMIT = 900
    }
}
