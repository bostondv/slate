package com.slate.tv.data.db

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.slate.tv.core.ioDispatcher

/** Opens the database file at [path], creating it with the default profile. Keep one instance per process. */
fun openSlateDatabase(path: String): SlateDatabase = Room.databaseBuilder<SlateDatabase>(name = path)
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(ioDispatcher)
    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    .addCallback(
        object : RoomDatabase.Callback() {
            override fun onCreate(connection: SQLiteConnection) = SlateDatabase.seedDefaultProfile(connection)
        },
    )
    .build()

actual suspend fun <R> RoomDatabase.writeTransaction(block: suspend () -> R): R =
    useWriterConnection { connection -> connection.immediateTransaction { block() } }
