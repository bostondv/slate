package com.slate.tv.ui.touch

import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.remote.MISSING_FIELDS
import com.slate.tv.data.remote.PlaylistSetupSubmission
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.domain.SyncProgress
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchSetupFormTest {

    private val saved = mutableListOf<String>()
    private val progress = MutableStateFlow(SyncProgress())
    private val playlists = MutableStateFlow<List<PlaylistConfigEntity>>(emptyList())
    private var syncError: String? = null
    private var refusal: String? = null
    private var finished = 0

    /** Only the calls setup makes. */
    private val repository = Proxy.newProxyInstance(
        javaClass.classLoader,
        arrayOf(SlateRepositoryContract::class.java),
    ) { _, method, args ->
        when (method.name) {
            "saveXtreamPlaylist" -> PlaylistConfigEntity(id = 7, name = args!![0] as String, protocol = "XTREAM", host = "h", username = "u", password = "p").also {
                saved += "XTREAM"
            }
            "syncAll" -> Unit.also { progress.value = SyncProgress(error = syncError) }
            "getSyncProgress" -> progress
            "getAllPlaylists" -> playlists
            else -> error("unexpected ${method.name}")
        }
    } as SlateRepositoryContract

    private fun form() = TouchSetupForm(
        repository = repository,
        adapters = emptyList(),
        refuse = { refusal },
        device = "phone",
        scope = CoroutineScope(Dispatchers.Unconfined),
        onBusy = {},
        onFinished = { finished++ },
    )

    private fun TouchSetupForm.fillXtream() {
        set("host", "h")
        set("username", "u")
        set("password", "p")
    }

    @Test
    fun missingFieldsAreNamedAndNothingIsSaved() {
        val form = form()
        form.set("host", "h")
        form.submit()
        assertEquals(MISSING_FIELDS, form.problem)
        assertEquals(setOf("username", "password"), form.missing)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun anM3uAddressNeedsItsScheme() {
        val form = form()
        form.pick("M3U")
        form.set("m3u_url", "example.com/list.m3u")
        form.submit()
        assertEquals(NEEDS_SCHEME, form.problem)
    }

    @Test
    fun aRefusalIsShownInDeviceWords() {
        refusal = "Your plan allows one source on this TV. Remove it first."
        val form = form().apply { fillXtream() }
        form.submit()
        assertEquals("Your plan allows one source on this phone. Remove it first.", form.problem)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun aGoodPlaylistIsSavedLoadedAndFinishes() {
        val form = form().apply { fillXtream() }
        form.submit()
        assertNull(form.problem)
        assertEquals(listOf("XTREAM"), saved)
        assertEquals(1, finished)
    }

    @Test
    fun aPlaylistThatWillNotLoadKeepsTheFormWithTheReason() {
        syncError = "The server didn't answer."
        val form = form().apply { fillXtream() }
        form.submit()
        assertTrue(form.problem!!.contains("The server didn't answer."))
        assertEquals(0, finished)
        assertEquals("h", form.value("host"))
    }

    @Test
    fun anotherPlaylistFailingDoesNotHoldUpThisOne() {
        syncError = "Couldn't update all of Other"
        playlists.value = listOf(PlaylistConfigEntity(id = 7, name = "Mine", protocol = "XTREAM", host = "h", username = "u", password = "p", lastSyncEpochMs = 5))
        val form = form().apply { fillXtream() }
        form.submit()
        assertEquals(1, finished)
    }
}
