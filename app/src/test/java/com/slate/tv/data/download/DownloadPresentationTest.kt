package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity
import com.slate.tv.domain.EpisodeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadPresentationTest {

    private fun row(state: DownloadState, pause: DownloadPause? = null, bytes: Long = 0, total: Long = 0) =
        DownloadEntity(
            itemKey = "k", mediaType = "MOVIE", playlistId = 1, streamId = "s", streamUrl = "u", title = "t",
            storageId = "internal", fileName = "f", state = state.name, pauseReason = pause?.name.orEmpty(),
            bytesDownloaded = bytes, totalBytes = total, createdAtMs = 0,
        )

    private fun episode(season: Int, number: Int, watched: Boolean = false) =
        EpisodeModel("$season-$number", season, number, "E$number", "", "", "", "", completed = watched)

    @Test
    fun `each state offers only what applies`() {
        assertEquals(listOf(DownloadChoice.DOWNLOAD), downloadChoices(null))
        assertEquals(listOf(DownloadChoice.PAUSE, DownloadChoice.CANCEL), downloadChoices(row(DownloadState.QUEUED)))
        assertEquals(
            listOf(DownloadChoice.RESUME, DownloadChoice.CANCEL),
            downloadChoices(row(DownloadState.PAUSED, DownloadPause.USER)),
        )
        assertEquals(
            listOf(DownloadChoice.PAUSE, DownloadChoice.CANCEL),
            downloadChoices(row(DownloadState.PAUSED, DownloadPause.WAITING_FOR_WIFI)),
        )
        assertEquals(listOf(DownloadChoice.RETRY, DownloadChoice.CANCEL), downloadChoices(row(DownloadState.FAILED)))
        assertEquals(listOf(DownloadChoice.DELETE), downloadChoices(row(DownloadState.DOWNLOADED)))
    }

    @Test
    fun `only fetching more needs Premium`() {
        assertEquals(
            listOf(DownloadChoice.DOWNLOAD, DownloadChoice.RESUME, DownloadChoice.RETRY),
            DownloadChoice.entries.filter { it.needsPremium },
        )
    }

    @Test
    fun `the state is named in words`() {
        assertEquals("Downloading 42%", downloadStatus(row(DownloadState.DOWNLOADING, bytes = 42, total = 100)))
        assertEquals("Downloading", downloadStatus(row(DownloadState.DOWNLOADING)))
        assertEquals("Paused while playing", downloadStatus(row(DownloadState.PAUSED, DownloadPause.IN_USE)))
        assertEquals("Paused · waiting for Wi-Fi", downloadStatus(row(DownloadState.PAUSED, DownloadPause.WAITING_FOR_WIFI)))
    }

    @Test
    fun `a series tile shows trouble before progress before what is done`() {
        val done = row(DownloadState.DOWNLOADED)
        val moving = row(DownloadState.DOWNLOADING, bytes = 1, total = 4)
        assertNull(tileMark(emptyList()))
        assertEquals(TileMark(DownloadBadge.DOWNLOADING, 0.25f, "Downloading 25%"), tileMark(listOf(done, moving)))
        assertEquals(DownloadBadge.FAILED, tileMark(listOf(done, moving, row(DownloadState.FAILED)))?.badge)
        assertEquals(TileMark(DownloadBadge.DOWNLOADED, 0f, "Downloaded"), tileMark(listOf(done)))
    }

    @Test
    fun `next unwatched starts at the episode to watch next`() {
        val seasons = mapOf(
            2 to listOf(episode(2, 1), episode(2, 2)),
            0 to listOf(episode(0, 1)),
            1 to listOf(episode(1, 1, watched = true), episode(1, 2), episode(1, 3, watched = true), episode(1, 4)),
        )
        assertEquals(listOf("1-2", "1-4", "2-1"), nextUnwatched(seasons, "").map { it.episodeId })
        assertEquals(listOf("1-4", "2-1", "2-2"), nextUnwatched(seasons, "1-4").map { it.episodeId })
    }
}
