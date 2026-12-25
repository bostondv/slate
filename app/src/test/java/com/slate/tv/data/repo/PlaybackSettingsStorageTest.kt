package com.slate.tv.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.domain.PlaybackSettings
import com.slate.tv.domain.SubtitleSize
import com.slate.tv.domain.SubtitleStyle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackSettingsStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, SlateDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    private val changed = PlaybackSettings(
        askStillWatching = false,
        matchFrameRate = true,
        subtitleSize = SubtitleSize.EXTRA_LARGE,
        subtitleStyle = SubtitleStyle.YELLOW,
    )

    @After
    fun tearDown() = database.close()

    @Test
    fun `new playback settings survive a restart`() = runBlocking {
        SlateRepository(context, database).updatePlaybackSettings(changed)
        assertEquals(changed, SlateRepository(context, database).playbackSettings.value)
    }

    @Test
    fun `a restored backup brings the settings but leaves this TV's frame rate choice`() = runBlocking {
        val repository = SlateRepository(context, database)
        repository.updatePlaybackSettings(changed)
        val backup = repository.exportEncryptedBackup("passphrase")
        repository.updatePlaybackSettings(PlaybackSettings())

        assertTrue(repository.importEncryptedBackup(backup, "passphrase"))
        assertEquals(changed.copy(matchFrameRate = false), repository.playbackSettings.value)
    }
}
