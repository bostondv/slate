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
class KidsLiveMigrationTest {

    @Test
    fun `migrating to v4 keeps existing Kids channel approvals`() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        createVersion3(context.getDatabasePath(NAME)) { db ->
            db.execSQL(
                "INSERT INTO profiles (id, name, isKids, pinHash, accentHex, createdAtMs) VALUES " +
                    "(1, 'Home', 0, '', 0, 0), (2, 'Kid', 1, '', 0, 0)",
            )
            db.execSQL(
                "INSERT INTO channel_prefs (profileId, channelKey, isFavorite, lastWatchedAtMs, watchCount) VALUES " +
                    "(1, '1:live:1', 1, 0, 0), (2, '1:live:2', 1, 0, 0), (2, '1:live:3', 0, 9, 1)",
            )
        }

        val migrated = Room.databaseBuilder(context, SlateDatabase::class.java, NAME).build()
        try {
            val entries = migrated.kidsLiveAllowDao().getAllEntries()
            assertEquals(listOf(KidsLiveAllowEntity(2, KidsLiveAllowEntity.CHANNEL, "1:live:2")), entries)
        } finally {
            migrated.close()
        }
    }

    /** Builds the previous schema from Room's exported JSON. */
    private fun createVersion3(file: File, seed: (SQLiteDatabase) -> Unit) {
        val schema = JSONObject(File("../slate-core/schemas/${SlateDatabase::class.java.name}/3.json").readText())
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
            db.version = 3
        }
    }

    private companion object {
        const val NAME = "kids-migration.db"
    }
}
