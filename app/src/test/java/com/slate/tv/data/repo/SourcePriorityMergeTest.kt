package com.slate.tv.data.repo

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TmdbCatalogEntity
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.CatalogMatcher
import com.slate.tv.domain.RawProviderVodEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SourcePriorityMergeTest {

    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        SlateDatabase::class.java,
    ).allowMainThreadQueries().build()

    @After
    fun close() = database.close()

    @Test
    fun `personal copies of a title outrank the IPTV copy, SMB first`() = runBlocking {
        // Added in the reverse of the expected order, all with no priority of their own
        val xtream = add(SourceProtocol.XTREAM)
        val plex = add(SourceProtocol.PLEX)
        val smb = add(SourceProtocol.SMB)
        val matcher = CatalogMatcher(listOf(dune()))
        val fresh = listOf(xtream, plex, smb).associateWith { id ->
            val entry = RawProviderVodEntry(
                streamId = "7",
                mediaType = "MOVIE",
                rawTitle = "Dune (2021)",
                containerExtension = "mkv",
                streamUrl = "http://source$id/7.mkv",
                streamIcon = "",
                categoryId = "films",
                categoryName = "Films",
            )
            VodSection(emptyList(), matcher.matchAndCollapse(id, listOf(entry), "EN"))
        }

        CatalogWriter(database).writeVod("MOVIE", fresh)

        val item = database.vodDao().getAllByType("MOVIE").single()
        assertEquals(smb, item.playlistId)
        assertEquals(3, item.sourceCount)
        assertEquals(
            listOf(smb, plex, xtream),
            database.vodDao().getSourcesForItem(item.itemKey).map { it.playlistId },
        )
    }

    private suspend fun add(protocol: String): Long = database.playlistDao().insertOrReplace(
        PlaylistConfigEntity(
            name = protocol,
            protocol = protocol,
            host = "http://$protocol.example",
            username = "u",
            password = "p",
        ),
    )

    private fun dune() = TmdbCatalogEntity(
        tmdbId = 438631,
        mediaType = "MOVIE",
        canonicalTitle = "Dune",
        normalizedTitle = "dune",
        releaseDate = "2021-10-22",
        latestReleaseDate = "2021-10-22",
        releaseYear = 2021,
        runtime = 155,
        popularity = 100f,
        voteAverage = 8f,
        voteCount = 1000,
        genreIdsCsv = "878",
        providerMask = 0,
        microGenreMask = 0,
        certification = "PG-13",
        posterPath = "/dune.jpg",
        backdropPath = "",
        recommendedIdsCsv = "",
    )
}
