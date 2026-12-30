package com.slate.tv.data.download

import com.slate.tv.data.db.DownloadEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadNoticeTest {
    private fun row(id: Long, state: DownloadState, pause: DownloadPause? = null) = DownloadEntity(
        id = id, itemKey = "movie:$id", mediaType = "MOVIE", playlistId = 1, streamId = "$id", streamUrl = "",
        title = "Film $id", storageId = "internal", fileName = "$id.mp4", state = state.name,
        pauseReason = pause?.name ?: "", bytesDownloaded = 62, totalBytes = 100, createdAtMs = id,
    )

    @Test
    fun `shows the transfer under way with its progress and what follows`() {
        val notice = downloadNotice(listOf(row(1, DownloadState.QUEUED), row(2, DownloadState.DOWNLOADING)))
        assertEquals(2L, notice.id)
        assertEquals("Film 2", notice.title)
        assertEquals("Downloading 62% · 1 more queued", notice.text)
        assertEquals(62, notice.percent)
    }

    @Test
    fun `ignores what the viewer paused, and has nothing to cancel when nothing wants to run`() {
        val notice = downloadNotice(listOf(row(1, DownloadState.PAUSED, DownloadPause.USER), row(2, DownloadState.DOWNLOADED)))
        assertNull(notice.id)
        assertNull(notice.percent)
    }

    @Test
    fun `names nothing and offers no cancel for a download the profile may not see`() {
        val notice = downloadNotice(listOf(row(2, DownloadState.DOWNLOADING))) { false }
        assertNull(notice.id)
        assertEquals("Downloading", notice.title)
        assertEquals("", notice.text)
        assertEquals(62, notice.percent)
    }

    @Test
    fun `downloads wait for wi-fi unless the viewer says otherwise`() {
        assertEquals(true, DownloadSettings().wifiOnly)
    }
}
