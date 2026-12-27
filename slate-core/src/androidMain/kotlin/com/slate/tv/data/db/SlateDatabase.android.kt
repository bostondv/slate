package com.slate.tv.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase

@Volatile
private var instance: SlateDatabase? = null
private val lock = Any()

/**
 * The app's one database, on the framework's SQLite (no bundled driver), so `openHelper`, `runInTransaction`
 * and raw queries work on databases already on devices.
 */
fun SlateDatabase.Companion.getInstance(context: Context): SlateDatabase = instance ?: synchronized(lock) {
    instance ?: Room.databaseBuilder(context.applicationContext, SlateDatabase::class.java, DATABASE_NAME)
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .addCallback(
            object : RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) = seedDefaultProfile(db)
            },
        )
        .build()
        .also { instance = it }
}

fun SlateDatabase.Companion.seedDefaultProfile(db: SupportSQLiteDatabase) = db.execSQL(defaultProfileSql)

actual suspend fun <R> RoomDatabase.writeTransaction(block: suspend () -> R): R = withTransaction(block)
