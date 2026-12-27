package com.slate.tv.data.db

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SourceConfigMigrationTest {

    @Test
    fun `migrating to v11 keeps playlists and gives them an empty source config`() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        createVersion10(context.getDatabasePath(NAME)) { db ->
            db.execSQL(
                "INSERT INTO playlists (id, name, protocol, host, username, password, m3uUrl, xmltvUrl, " +
                    "preferredLanguage, isActive, lastSyncEpochMs, vodCount, seriesCount, liveCount, priority, syncId) " +
                    "VALUES (1, 'Home', 'XTREAM', 'http://tv.example', 'u', 'p', '', '', 'EN', 1, 5, 0, 0, 0, 0, 'abc')",
            )
        }

        val migrated = Room.databaseBuilder(context, SlateDatabase::class.java, NAME).build()
        try {
            val playlist = migrated.playlistDao().getAll().single()
            assertEquals("Home", playlist.name)
            assertEquals("abc", playlist.syncId)
            assertEquals("", playlist.extraConfigJson)
        } finally {
            migrated.close()
        }
    }

    /** Builds the previous schema from Room's exported JSON. */
    private fun createVersion10(file: File, seed: (SQLiteDatabase) -> Unit) {
        val schema = JSONObject(File("../slate-core/schemas/${SlateDatabase::class.java.name}/10.json").readText())
            .getJSONObject("database")
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
                run(entity.getString("createSql"))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) run(indices.getJSONObject(j).getString("createSql"))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            seed(db)
            db.version = 10
        }
    }

    private companion object {
        const val NAME = "source-migration.db"
    }
}
