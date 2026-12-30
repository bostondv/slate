package com.slate.tv.data.db

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DataKeptOnMigrationTest {

    @Test
    fun `migrating from 14 keeps every row, and nothing saved has an owner`() = keepsEveryRow(from = 14) { migrated ->
        assertNull(migrated.downloadDao().getAll().single().ownerProfileId)
        val db = migrated.openHelper.writableDatabase
        for (table in listOf("dvr_recordings", "dvr_schedules")) {
            db.query("SELECT ownerProfileId FROM $table").use {
                assertTrue(it.moveToFirst() && it.isNull(0))
            }
        }
    }

    @Test
    fun `migrating from 8 keeps every row, and no profile has a character yet`() = keepsEveryRow(from = 8) { migrated ->
        assertEquals("", migrated.profileDao().get(1)!!.character)
    }

    @Test
    fun `migrating from 5 keeps every row in every table`() = keepsEveryRow(from = 5) {}

    @Test
    fun `migrating from 4 keeps every row in every table`() = keepsEveryRow(from = 4) { migrated ->
        migrated.syncDao().assignPlaylistIds()
        migrated.syncDao().assignProfileIds()
        assertTrue(migrated.playlistDao().getAll().single().syncId.length == 32)
        assertEquals("default", migrated.profileDao().get(1)!!.syncId)
        assertEquals("", migrated.watchHistoryDao().getAllEntries().single().nextEpisodeId)
    }

    @Test
    fun `migrating from 11 reminds of what was saved before the library had it`() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val file = context.getDatabasePath(NAME)
        createFilledDatabase(file, 11)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("UPDATE upcoming_titles SET mediaType = 'MOVIE', tmdbId = 7, releaseDate = '2027-01-02'")
            db.execSQL("UPDATE saved_items SET itemKey = 'MOVIE:tmdb:7', mediaType = 'MOVIE'")
        }

        val migrated = Room.databaseBuilder(context, SlateDatabase::class.java, NAME).build()
        try {
            val reminder = migrated.reminderDao().getAllEntries().single()
            assertEquals("MOVIE:tmdb:7" to "2027-01-02", reminder.itemKey to reminder.releaseDate)
            assertTrue(migrated.savedItemDao().isSaved(1, "MOVIE:tmdb:7"))
        } finally {
            migrated.close()
        }
    }

    private fun keepsEveryRow(from: Int, alsoCheck: suspend (SlateDatabase) -> Unit) = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val file = context.getDatabasePath(NAME)
        val before = createFilledDatabase(file, from)

        val migrated = Room.databaseBuilder(context, SlateDatabase::class.java, NAME).build()
        try {
            val db = migrated.openHelper.writableDatabase // runs the migration and validates the schema
            for ((table, rows) in before) {
                val columns = rows.first().keys.joinToString { "`$it`" }
                db.query("SELECT $columns FROM `$table`").use { cursor ->
                    val after = generateSequence { if (cursor.moveToNext()) cursor else null }
                        .map { c -> rows.first().keys.withIndex().associate { (i, name) -> name to c.getString(i) } }
                        .toList()
                    assertEquals(table, rows, after)
                }
            }
            if (from < 6) {
                assertEquals("", migrated.tmdbCatalogDao().getByMediaType("tmdb_catalog-mediaType").single().imdbId)
            }
            alsoCheck(migrated)
        } finally {
            migrated.close()
        }
    }

    /** Builds an old version from Room's exported schema with one row in every table. */
    private fun createFilledDatabase(file: File, version: Int): Map<String, List<Map<String, String?>>> {
        val schema = JSONObject(File("../slate-core/schemas/${SlateDatabase::class.java.name}/$version.json").readText())
            .getJSONObject("database")
        file.parentFile?.mkdirs()
        val written = LinkedHashMap<String, List<Map<String, String?>>>()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
                run(entity.getString("createSql"))
                entity.optJSONArray("indices")?.let { indices ->
                    for (j in 0 until indices.length()) run(indices.getJSONObject(j).getString("createSql"))
                }
                val fields = entity.getJSONArray("fields")
                val row = LinkedHashMap<String, String?>()
                for (j in 0 until fields.length()) {
                    val field = fields.getJSONObject(j)
                    val name = field.getString("columnName")
                    row[name] = if (field.getString("affinity") == "TEXT") "$table-$name" else "1"
                }
                db.execSQL(
                    "INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) " +
                        "VALUES (${row.keys.joinToString { "?" }})",
                    row.values.toTypedArray(),
                )
                written[table] = listOf(row)
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
        }
        assertTrue("every table is covered", written.size >= 15)
        return written
    }

    private companion object {
        const val NAME = "old-version.db"
    }
}
