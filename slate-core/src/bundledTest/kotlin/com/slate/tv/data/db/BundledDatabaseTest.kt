package com.slate.tv.data.db

import com.slate.tv.data.repo.CatalogWriter
import com.slate.tv.platform.currentTimeMillis
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** The database as Apple apps open it: bundled SQLite, no Android. */
class BundledDatabaseTest {
    @Test
    fun opensSeedsAndWritesTheSearchIndex() = runBlocking {
        val path = Path(SystemTemporaryDirectory, "slate-${currentTimeMillis()}-${Random.nextInt()}.db")
        val database = openSlateDatabase(path.toString())
        try {
            assertNotNull(database.profileDao().get(ProfileEntity.DEFAULT_ID))
            val writer = CatalogWriter(database)
            val entry = SearchIndexFts("MOVIE:tmdb:1", "MOVIE", "Heat", "1995 · Movie")
            writer.writeSearchIndex(listOf(entry))
            writer.moveUserData(mapOf("MOVIE:raw:1:1" to "MOVIE:tmdb:1"), emptyMap())
            assertEquals(listOf("MOVIE:tmdb:1"), database.searchDao().getRows().map { it.itemKey })
        } finally {
            database.close()
            listOf("", "-wal", "-shm", ".lck").forEach {
                SystemFileSystem.delete(Path(path.toString() + it), mustExist = false)
            }
        }
    }
}
