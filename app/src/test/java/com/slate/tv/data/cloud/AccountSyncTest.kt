package com.slate.tv.data.cloud

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.data.db.CustomGroupChannelEntity
import com.slate.tv.data.db.CustomGroupEntity
import com.slate.tv.data.db.KidsLiveAllowEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.TitleLinkEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.repo.TitleLinks
import com.slate.tv.data.db.VodItemEntity
import com.slate.tv.data.db.VodSourceEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.sync.Collections
import com.slate.tv.data.sync.SyncActions
import com.slate.tv.data.sync.SyncStore
import com.slate.tv.domain.RowEngine
import com.slate.tv.domain.SavedTasteShelf
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TastePicks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.slate.tv.core.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AccountSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val cloud = FakeCloud()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tvs = ArrayList<Tv>()

    /** One TV: its own database, secrets and clock, which may be wrong. */
    private inner class Tv(
        val name: String,
        var clockError: Long = 0,
        playStore: Boolean = false,
        ignoreLimits: Boolean = false,
        secrets: SecretStore = MemorySecretStore(),
    ) {
        val db = Room.inMemoryDatabaseBuilder(context, SlateDatabase::class.java).allowMainThreadQueries().build()
        val settings = HashMap<String, String>()
        val actions = object : SyncActions {
            override suspend fun deletePlaylist(id: Long) = db.playlistDao().deleteById(id)
            override suspend fun deleteProfile(id: Long) {
                db.profileDao().delete(id)
                db.tasteDao().deleteForProfile(id)
            }
            override fun settings() = settings.toMap()
            override suspend fun applySetting(name: String, value: String) {
                settings[name] = value
            }
            override suspend fun onDataChanged(playlistsChanged: Boolean) = Unit
        }
        val account = DefaultAccountRepository(
            config = CloudConfig("https://account.example", cloud.publicKeys, playStore, "1", "TV", "android-$name", ignoreLimits),
            transport = cloud.transport(),
            secrets = secrets,
            prefs = context.getSharedPreferences("account_$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            database = db,
            actions = actions,
            scope = scope,
            clock = { cloud.now + clockError },
        )
        val now get() = cloud.now + clockError

        suspend fun link() {
            account.startLinking(name)
            val waiting = withTimeout(5_000) { account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
            cloud.approve(waiting.code)
            withTimeout(5_000) { account.linking.first { it is LinkingState.Linked } }
            // Linking starts a first sync of its own
            withTimeout(5_000) { account.syncStatus.first { it.lastSyncMs > 0 } }
        }

        suspend fun sync() {
            cloud.now += 1_000
            account.syncNow()
            assertNull("sync failed on $name", account.syncStatus.value.error)
        }

        suspend fun addPlaylist(user: String, label: String = user, loaded: Boolean = true) = db.playlistDao().insertOrReplace(
            PlaylistConfigEntity(
                name = label, protocol = "XTREAM", host = "http://tv.example:8080", username = user, password = "pw-$user",
                lastSyncEpochMs = if (loaded) 1L else 0L,
            ),
        )

        suspend fun watch(key: String, position: Long, profile: Long = 1) = db.watchHistoryDao().upsert(
            WatchHistoryEntity(
                profileId = profile, itemKey = key, mediaType = "MOVIE", title = key, posterUrl = "", backdropUrl = "",
                positionMs = position, durationMs = 1000, progressFraction = position / 1000f, completed = false,
                lastWatchedAtMs = now,
            ),
        )

        suspend fun save(key: String, profile: Long = 1) =
            db.savedItemDao().insert(SavedItemEntity(profile, key, "MOVIE", now))

        suspend fun position(key: String, profile: Long = 1) = db.watchHistoryDao().getForItem(profile, key)?.positionMs
        suspend fun saved(key: String, profile: Long = 1) = db.savedItemDao().isSaved(profile, key)
        suspend fun playlists() = db.playlistDao().getAll().map { "${it.name}:${it.syncId}" }.sorted()

        suspend fun source(playlist: Long, streamId: String, itemKey: String) = db.vodDao().insertSources(
            listOf(
                VodSourceEntity(
                    sourceId = "$playlist:MOVIE:$streamId", itemKey = itemKey, playlistId = playlist, streamId = streamId,
                    containerExtension = "mp4", rawTitle = "x", streamUrl = "u", languageTag = "EN",
                    qualityLabel = "HD", isCam = false, sourceRank = 0,
                ),
            ),
        )
    }

    private fun rawItem(key: String, playlist: Long, streamId: String) = VodItemEntity(
        itemKey = key, playlistId = playlist, mediaType = "MOVIE", tmdbId = null, matchConfidence = 0, title = "Raw",
        normalizedTitle = "raw", releaseYear = 0, releaseDate = "", latestReleaseDate = "", categoryId = "1",
        categoryName = "c", posterUrl = "", backdropUrl = "", voteAverage = 0f, voteCount = 0, popularity = 0f,
        runtime = 0, genreIdsCsv = "", providerMask = 0, microGenreMask = 0, recommendedIdsCsv = "",
        bestSourceId = "$playlist:MOVIE:$streamId", bestQualityLabel = "HD", sourceCount = 1, allSourcesAreCam = false,
        qualityScore = 0f, addedEpochSec = 0,
    )

    private fun tv(name: String, clockError: Long = 0, playStore: Boolean = false, ignoreLimits: Boolean = false) =
        Tv(name, clockError, playStore, ignoreLimits).also { tvs += it }

    private suspend fun seedProfile(tv: Tv, name: String = "Home", id: Long = 1) =
        tv.db.profileDao().upsert(
            ProfileEntity(id = id, name = name, isKids = false, pinHash = "", accentHex = 1, createdAtMs = 1),
        )

    @After
    fun tearDown() {
        scope.cancel()
        tvs.forEach { it.db.close() }
    }

    @Test
    fun `a kids character chosen on one TV shows on the other, with its colour`() = runBlocking {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        first.link()
        second.link()
        first.db.profileDao().upsert(first.db.profileDao().get(1)!!.copy(isKids = true, accentHex = 7, character = "OWL"))
        first.sync()
        second.sync()
        val synced = second.db.profileDao().get(1)!!
        assertEquals("OWL" to 7L, synced.character to synced.accentHex)
    }

    @Test
    fun `a saved title the other TV lacks travels with its name`() = runBlocking {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        first.save("MOVIE:tmdb:901")
        first.db.titleLinkDao().put(TitleLinkEntity("MOVIE:tmdb:901", "MOVIE:tmdb:901", "MOVIE", "raw", 2027))
        first.link()
        second.link()
        second.sync()
        assertTrue(second.saved("MOVIE:tmdb:901"))
        val link = second.db.titleLinkDao().getLost().single()
        assertEquals("raw" to 2027, link.name to link.releaseYear)

        // The second TV unsaves it; the first then gets the film. That must not bring the save back
        second.db.savedItemDao().delete(1, "MOVIE:tmdb:901")
        second.sync()
        first.db.vodDao().insertItems(listOf(rawItem("MOVIE:tmdb:901", 1, "9")))
        first.sync()
        assertFalse(first.saved("MOVIE:tmdb:901"))
    }

    @Test
    fun `a reminder and its dismissal travel to the other TV`() = runBlocking {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        val reminder = ReminderEntity(1, "MOVIE:tmdb:901", "MOVIE", "Raw", "p", "2027-01-02", 2027, 0, 5)
        first.db.reminderDao().upsert(reminder)
        first.link()
        second.link()
        second.sync()
        assertEquals(reminder.title, second.db.reminderDao().get(1, "MOVIE:tmdb:901")?.title)
        assertFalse(second.saved("MOVIE:tmdb:901"))

        second.db.reminderDao().delete(1, "MOVIE:tmdb:901")
        second.sync()
        first.sync()
        assertTrue(first.db.reminderDao().getAllEntries().isEmpty())
    }

    @Test
    fun `linking shows the code and, in the play build, neither price nor purchase link`() = runBlocking<Unit> {
        val direct = tv("direct")
        val play = tv("play", playStore = true)
        for (it in listOf(direct, play)) it.account.refresh()
        assertEquals(Price("$3", null, "$40"), direct.account.plan.value.price)
        assertEquals(14, direct.account.plan.value.trialDays)
        assertNull(play.account.plan.value.price)
        assertNull(play.account.plan.value.trialDays)
        assertNull(play.account.plan.value.accountUrl)

        play.account.startLinking("Den")
        val waiting = withTimeout(5_000) { play.account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
        assertTrue(waiting.qrContent.endsWith("&s=play"))
        assertEquals("account.example/link#s=play", waiting.typedUrl)
        cloud.approve(waiting.code)
        withTimeout(5_000) { play.account.linking.first { it is LinkingState.Linked } }
        assertEquals(AccountState.Linked("b***@g***.com"), play.account.account.value)
        assertTrue(play.account.plan.value.premium)
        assertEquals("https://account.example/link#h=${CloudCrypto.b64(cloud.household)}&s=play", play.account.addAnotherTvUrl())
    }

    @Test
    fun `a link that cannot be finished gives its place on the account back`() = runBlocking<Unit> {
        val a = tv("a")
        cloud.garbleKey = true
        a.account.startLinking("Den")
        val waiting = withTimeout(5_000) { a.account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
        cloud.approve(waiting.code)
        withTimeout(5_000) { a.account.linking.first { it is LinkingState.Failed } }
        assertEquals(setOf("token-dev-1"), cloud.revokedTokens)
        assertTrue(a.account.account.value is AccountState.SignedOut)

        cloud.garbleKey = false
        seedProfile(a)
        a.link()
        assertEquals(setOf("token-dev-1"), cloud.revokedTokens)
    }

    @Test
    fun `two TVs converge through conflicts, deletions, an offline spell and a wrong clock`() = runBlocking<Unit> {
        cloud.pageSize = 3 // every exchange pages
        val a = tv("a")
        val b = tv("b", clockError = 3L * 86_400_000) // three days fast
        seedProfile(a)
        seedProfile(b)

        // The same account was added on both, under different local ids
        val pa = a.addPlaylist("sam", "Sam on A")
        b.addPlaylist("other", "Only B")
        val pb = b.addPlaylist("sam", "Sam on B")
        assertFalse(pa == pb)
        a.source(pa, "7", "MOVIE:raw:7")
        a.db.vodDao().insertItems(listOf(rawItem("MOVIE:raw:7", pa, "7")))
        val kid = seedProfile(a, "Kid", id = 5)
        a.db.kidsLiveAllowDao().insert(KidsLiveAllowEntity(5, KidsLiveAllowEntity.CHANNEL, "$pa:live:100"))
        a.watch("MOVIE:tmdb:1", 100)
        a.watch("MOVIE:raw:7", 70)
        a.save("MOVIE:tmdb:2")
        a.settings["audio_language"] = "fr"
        b.settings["audio_language"] = "en"
        cloud.now += 10_000
        b.watch("MOVIE:tmdb:1", 200) // later than A's
        b.save("MOVIE:tmdb:3")

        a.link()
        b.link()
        a.sync()
        b.sync()

        // Nothing lost on either side, one copy of the shared playlist, the newer position everywhere
        assertEquals(listOf("Only B", "Sam on A"), a.db.playlistDao().getAll().map { it.name.replace(" on B", " on A") }.sorted())
        assertEquals(a.playlists().map { it.substringAfter(':') }, b.playlists().map { it.substringAfter(':') })
        for (it in listOf(a, b)) {
            assertEquals(200L, it.position("MOVIE:tmdb:1"))
            assertTrue(it.saved("MOVIE:tmdb:2"))
            assertTrue(it.saved("MOVIE:tmdb:3"))
            assertEquals("fr", it.settings["audio_language"])
        }
        // Kid's allow list follows B's ids
        val bKid = b.db.profileDao().getAll().single { it.name == "Kid" }
        assertEquals("$pb:live:100", b.db.kidsLiveAllowDao().getForProfile(bKid.id).single().targetKey)
        assertNotNull(kid)

        // B has not fetched that title yet: it waits, and lands once the catalogue arrives
        assertNull(b.position("MOVIE:raw:7"))
        b.source(pb, "7", "MOVIE:raw:7")
        b.db.vodDao().insertItems(listOf(rawItem("MOVIE:raw:7", pb, "7")))
        b.sync()
        assertEquals(70L, b.position("MOVIE:raw:7"))

        // A deletion travels
        a.db.savedItemDao().delete(1, "MOVIE:tmdb:2")
        a.sync()
        b.sync()
        assertFalse(b.saved("MOVIE:tmdb:2"))
        assertTrue(a.saved("MOVIE:tmdb:3"))

        // B offline: its edit is older than A's later one and loses; its other edit survives
        cloud.offline = true
        cloud.now += 60_000
        b.watch("MOVIE:tmdb:1", 300)
        b.save("MOVIE:tmdb:4")
        b.account.syncNow()
        assertNotNull(b.account.syncStatus.value.error)
        cloud.offline = false
        cloud.now += 60_000
        a.watch("MOVIE:tmdb:1", 400)
        a.sync()
        b.sync()
        a.sync()
        for (it in listOf(a, b)) {
            assertEquals(400L, it.position("MOVIE:tmdb:1"))
            assertTrue(it.saved("MOVIE:tmdb:4"))
        }

        // Once in step, nothing more is sent
        val before = cloud.recordCount
        a.sync()
        b.sync()
        assertEquals(before, cloud.recordCount)

        // Removing the playlist removes it from the other TV, and only that one
        a.db.playlistDao().deleteById(pa)
        a.sync()
        b.sync()
        assertEquals(listOf("Only B"), b.db.playlistDao().getAll().map { it.name })
        assertEquals(listOf("Only B"), a.db.playlistDao().getAll().map { it.name })
    }

    @Test
    fun `TVs whose catalogues number a title differently share one history`() = runBlocking<Unit> {
        val a = tv("a")
        val b = tv("b")
        seedProfile(a)
        seedProfile(b)
        val pa = a.addPlaylist("sam")
        val pb = b.addPlaylist("sam")
        suspend fun library(tv: Tv, playlist: Long, key: String, tmdbId: Int?) {
            tv.source(playlist, "7", key)
            tv.db.vodDao().insertItems(
                listOf(rawItem(key, playlist, "7").copy(tmdbId = tmdbId, normalizedTitle = "heat", releaseYear = 1995)),
            )
        }
        library(a, pa, "MOVIE:tmdb:5", 5)
        library(b, pb, "MOVIE:tmdb:5", 5)
        a.watch("MOVIE:tmdb:5", 100)
        a.save("MOVIE:tmdb:5")
        a.link()
        b.link()
        assertEquals(100L, b.position("MOVIE:tmdb:5"))

        // A's catalogue changes to one without the film
        val links = TitleLinks(a.db)
        links.remember()
        a.db.vodDao().deleteItems(listOf("MOVIE:tmdb:5"))
        library(a, pa, "MOVIE:raw:7", null)
        links.relink()
        assertEquals(100L, a.position("MOVIE:raw:7"))
        a.sync()
        b.sync()
        assertEquals(100L, b.position("MOVIE:tmdb:5"))
        assertTrue(b.saved("MOVIE:tmdb:5"))

        // Both keep writing the same record
        cloud.now += 10_000
        b.watch("MOVIE:tmdb:5", 200)
        b.sync()
        a.sync()
        assertEquals(200L, a.position("MOVIE:raw:7"))
        assertNull(a.position("MOVIE:tmdb:5"))
        cloud.now += 10_000
        a.watch("MOVIE:raw:7", 300)
        a.sync()
        b.sync()
        assertEquals(300L, b.position("MOVIE:tmdb:5"))

        // A new TV with A's catalogue finds it by name
        val c = tv("c")
        seedProfile(c)
        library(c, c.addPlaylist("sam"), "MOVIE:raw:7", null)
        c.link()
        assertEquals(300L, c.position("MOVIE:raw:7"))
        assertTrue(c.saved("MOVIE:raw:7"))

        val before = cloud.recordCount
        for (it in listOf(a, b, c, a, b, c)) it.sync()
        assertEquals(before, cloud.recordCount)

        a.db.savedItemDao().delete(1, "MOVIE:raw:7")
        for (it in listOf(a, b, c)) it.sync()
        assertFalse(b.saved("MOVIE:tmdb:5"))
        assertFalse(c.saved("MOVIE:raw:7"))
        assertEquals(300L, b.position("MOVIE:tmdb:5"))
    }

    @Test
    fun `a removal from Continue Watching and a thumbs vote travel, and an older app's record keeps the removal`() =
        runBlocking<Unit> {
            val a = tv("a")
            val b = tv("b")
            seedProfile(a)
            seedProfile(b)
            a.watch("MOVIE:tmdb:5", 100)
            a.db.titleVoteDao().upsert(TitleVoteEntity(1, "MOVIE:tmdb:5", "MOVIE", -1, a.now))
            a.link()
            b.link()
            assertEquals(-1, b.db.titleVoteDao().get(1, "MOVIE:tmdb:5"))

            suspend fun row(tv: Tv) = tv.db.watchHistoryDao().getForItem(1, "MOVIE:tmdb:5")!!
            cloud.now += 10_000
            a.db.watchHistoryDao().upsert(row(a).copy(continueHiddenAtMs = a.now))
            a.sync()
            b.sync()
            assertFalse(RowEngine.isInContinueWatching(row(b)))

            // What an app from before the field does: same record, without it
            val older = JSONObject().put("mediaType", "MOVIE").put("position", 100).put("duration", 1000)
                .put("lastWatched", row(b).lastWatchedAtMs)
            val store = SyncStore(b.db, b.actions)
            store.apply(Collections.PROGRESS, "default\u001fm:5", older, deleted = false)
            assertFalse(RowEngine.isInContinueWatching(row(b)))
            // Watched again on that TV: newer than the removal, so it is back
            store.apply(Collections.PROGRESS, "default\u001fm:5", older.put("lastWatched", a.now + 1), deleted = false)
            assertTrue(RowEngine.isInContinueWatching(row(b)))

            cloud.now += 10_000
            a.db.titleVoteDao().delete(1, "MOVIE:tmdb:5")
            a.sync()
            b.sync()
            assertNull(b.db.titleVoteDao().get(1, "MOVIE:tmdb:5"))
            val before = cloud.recordCount
            for (it in listOf(a, b, a, b)) it.sync()
            assertEquals(before, cloud.recordCount)
        }

    @Test
    fun `a vote follows its title to a new key`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        val playlist = a.addPlaylist("sam")
        val heat = rawItem("MOVIE:tmdb:5", playlist, "7").copy(tmdbId = 5, normalizedTitle = "heat", releaseYear = 1995)
        a.db.vodDao().insertItems(listOf(heat))
        a.db.titleVoteDao().upsert(TitleVoteEntity(1, "MOVIE:tmdb:5", "MOVIE", 1, 10))
        val links = TitleLinks(a.db)
        links.remember()
        a.db.vodDao().deleteItems(listOf("MOVIE:tmdb:5"))
        a.db.vodDao().insertItems(listOf(heat.copy(itemKey = "MOVIE:raw:7", tmdbId = null)))
        links.relink()
        assertEquals(1, a.db.titleVoteDao().get(1, "MOVIE:raw:7"))
        assertNull(a.db.titleVoteDao().get(1, "MOVIE:tmdb:5"))
    }

    @Test
    fun `a title both TVs come to know keeps its history`() = runBlocking<Unit> {
        val a = tv("a")
        val b = tv("b")
        val playlists = listOf(a, b).associateWith { seedProfile(it); it.addPlaylist("sam") }
        for ((tv, playlist) in playlists) {
            tv.source(playlist, "7", "MOVIE:raw:7")
            tv.db.vodDao().insertItems(listOf(rawItem("MOVIE:raw:7", playlist, "7")))
        }
        a.watch("MOVIE:raw:7", 100)
        a.link()
        b.link()
        assertEquals(100L, b.position("MOVIE:raw:7"))
        for ((tv, playlist) in playlists) {
            tv.source(playlist, "7", "MOVIE:tmdb:5")
            tv.db.vodDao().insertItems(listOf(rawItem("MOVIE:tmdb:5", playlist, "7").copy(tmdbId = 5)))
            tv.db.vodDao().deleteItems(listOf("MOVIE:raw:7"))
            TitleLinks(tv.db).move("MOVIE:raw:7", "MOVIE:tmdb:5")
        }
        for (it in listOf(a, b, a, b)) it.sync()
        assertEquals(100L, a.position("MOVIE:tmdb:5"))
        assertEquals(100L, b.position("MOVIE:tmdb:5"))
    }

    @Test
    fun `after a resync what was deleted long ago stays deleted and unsent changes are kept`() = runBlocking<Unit> {
        val a = tv("a")
        val b = tv("b")
        seedProfile(a)
        seedProfile(b)
        a.save("MOVIE:tmdb:1")
        a.save("MOVIE:tmdb:2")
        a.link()
        b.link()
        a.db.savedItemDao().delete(1, "MOVIE:tmdb:1")
        a.sync()
        cloud.forgetDeletions()
        b.save("MOVIE:tmdb:3")
        b.sync()
        assertFalse(b.saved("MOVIE:tmdb:1"))
        assertTrue(b.saved("MOVIE:tmdb:2"))
        a.sync()
        assertTrue(a.saved("MOVIE:tmdb:3"))
        assertFalse(a.saved("MOVIE:tmdb:1"))
    }

    @Test
    fun `a server that lost its data is refilled and never empties a TV`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        a.addPlaylist("one")
        a.save("MOVIE:tmdb:1")
        a.watch("MOVIE:tmdb:2", 500)
        a.link()
        a.sync()
        val before = cloud.recordCount
        assertTrue(before > 0)

        cloud.loseEverything()
        a.sync()
        assertEquals(1, a.db.playlistDao().getAll().size)
        assertTrue(a.saved("MOVIE:tmdb:1"))
        assertEquals(500L, a.position("MOVIE:tmdb:2"))
        assertEquals("everything is sent again", before, cloud.recordCount)

        val b = tv("b")
        seedProfile(b)
        b.link()
        assertEquals(a.playlists(), b.playlists())
    }

    @Test
    fun `losing the account keeps everything, and a lapsed plan only pauses sync`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        a.save("MOVIE:tmdb:1")
        a.link()

        cloud.limitsEnforced = true
        cloud.premium = false
        a.account.syncNow()
        assertEquals(SyncStatus.Phase.PAUSED, a.account.syncStatus.value.phase)

        cloud.revokedTokens += "token-dev-1"
        a.account.syncNow()
        assertEquals(AccountState.SignedOut(removedRemotely = true), a.account.account.value)
        assertTrue(a.saved("MOVIE:tmdb:1"))
        assertNull(a.account.addAnotherTvUrl())
    }

    @Test
    fun `changes are pushed by themselves once they settle`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        a.account.start(quietMs = 100, maxWaitMs = 1_000)
        a.link()
        a.save("MOVIE:tmdb:9")
        withTimeout(10_000) { while (cloud.recordsIn("saved") == 0) delay(50) }
    }

    @Test
    fun `a playlist that never loaded does not use up the free one`() = runBlocking<Unit> {
        cloud.limitsEnforced = true
        val a = tv("a")
        a.addPlaylist("typo", loaded = false)
        a.account.refresh()
        assertNull(a.account.refusalFor("tv.example:8080", "right", ""))
        a.addPlaylist("right")
        assertNotNull(a.account.refusalFor("tv.example:8080", "another", ""))
    }

    @Test
    fun `a development build ignores the free limits`() = runBlocking<Unit> {
        cloud.limitsEnforced = true
        val a = tv("a", ignoreLimits = true)
        a.addPlaylist("one")
        a.account.refresh()
        assertNull(a.account.refusalFor("tv.example:8080", "another", ""))
        assertTrue(a.account.canAddPlaylist())
    }

    @Test
    fun `paying lifts the free plan on the next sync, not the next day`() = runBlocking<Unit> {
        cloud.limitsEnforced = true
        cloud.premium = false
        val a = tv("a")
        a.addPlaylist("one")
        a.account.refresh()
        a.account.startLinking("a")
        val waiting = withTimeout(5_000) { a.account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
        cloud.approve(waiting.code)
        withTimeout(5_000) { a.account.syncStatus.first { it.phase == SyncStatus.Phase.PAUSED } }
        assertFalse(a.account.plan.value.premium)

        cloud.premium = true
        cloud.now += 60_000
        a.account.syncNow()
        assertTrue(a.account.plan.value.premium)
        assertTrue(a.account.canAddPlaylist())
    }

    @Test
    fun `broken secure storage skips the free check instead of crashing`() = runBlocking<Unit> {
        val crashes = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            val broken = object : SecretStore {
                override fun get(name: String): String? = null
                override fun put(name: String, value: String?) = throw java.security.KeyStoreException("no key")
            }
            val a = Tv("broken", secrets = broken).also { tvs += it }
            a.addPlaylist("one")
            cloud.limitsEnforced = true
            a.account.onForeground()
            delay(1_000)
            assertEquals(emptyList<Throwable>(), crashes.toList())
            assertNull(a.account.limitPrompt.value)
            assertEquals(1, a.db.playlistDao().getActivePlaylists().size)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun `free limits apply only while enforced and never remove a playlist`() = runBlocking<Unit> {
        val a = tv("a")
        a.addPlaylist("one")
        assertTrue(a.account.canAddPlaylist())
        a.account.onForeground()
        delay(300)
        assertTrue("no check while limits are off", cloud.freeChecks.isEmpty())

        cloud.limitsEnforced = true
        cloud.activeElsewhere = true
        cloud.now += 10 * 60_000
        a.account.setPlaybackActive(true)
        a.account.onForeground()
        delay(300)
        assertTrue("never during playback", cloud.freeChecks.isEmpty())
        a.account.setPlaybackActive(false)
        a.account.onForeground()
        val prompt = withTimeout(5_000) { a.account.limitPrompt.first { it != null } }
        assertTrue(prompt is LimitPrompt.ActiveElsewhere)
        a.account.useOnThisTv()
        assertNull(a.account.limitPrompt.value)
        assertTrue(cloud.freeChecks.last().getBoolean("move"))

        assertNull("re-saving is allowed", a.account.refusalFor("tv.example:8080", "one", ""))
        assertNotNull(a.account.refusalFor("tv.example:8080", "two", ""))
        assertEquals(LimitPrompt.PlaylistLimit(1), a.account.limitPrompt.value)
        assertEquals(1, a.db.playlistDao().getAll().size)
    }

    private suspend fun Tv.favorite(key: String, order: Int = 0) =
        db.channelPrefsDao().upsert(ChannelPrefsEntity(1, key, isFavorite = true, favoriteOrder = order))

    private suspend fun Tv.order(key: String) = db.channelPrefsDao().get(1, key)?.favoriteOrder

    @Test
    fun `favorite order syncs and an older app writing 0 does not wipe it`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        val pa = a.addPlaylist("sam")
        a.favorite("$pa:live:1", 2)
        a.favorite("$pa:live:2", 1)
        a.link()

        val b = tv("b")
        seedProfile(b)
        b.link()
        val pb = b.db.playlistDao().getAll().single().id
        assertEquals(2, b.order("$pb:live:1"))
        assertEquals(1, b.order("$pb:live:2"))

        // What a TV on an older version sends: the same favorite with 0
        b.favorite("$pb:live:1", 0)
        b.sync()
        a.sync()
        assertEquals(2, a.order("$pa:live:1"))
        // ...and the account gets the place back
        b.sync()
        assertEquals(2, b.order("$pb:live:1"))

        a.sync()
        b.sync()
        assertTrue(a.db.syncDao().dirty().isEmpty())
        assertTrue(b.db.syncDao().dirty().isEmpty())
    }

    @Test
    fun `own channel groups sync with their name, order, channels and deletion`() = runBlocking<Unit> {
        val a = tv("a")
        seedProfile(a)
        val pa = a.addPlaylist("sam")
        val groups = a.db.customGroupDao()
        val id = groups.insert(CustomGroupEntity(profileId = 1, name = "Sports", sortOrder = 2, createdAtMs = 1, syncId = "g1"))
        groups.insertChannels(listOf("3", "1", "2").mapIndexed { i, s -> CustomGroupChannelEntity(id, "$pa:live:$s", i) })
        a.link()

        val b = tv("b")
        seedProfile(b)
        b.link()
        val pb = b.db.playlistDao().getAll().single().id
        suspend fun Tv.group() = db.customGroupDao().getAll(1).singleOrNull()
        suspend fun Tv.channels() = group()?.let { g -> db.customGroupDao().getChannels(g.id).map { it.channelKey } }
        assertEquals("Sports" to 2, b.group()?.let { it.name to it.sortOrder })
        assertEquals(listOf("$pb:live:3", "$pb:live:1", "$pb:live:2"), b.channels())

        // A channel of a playlist this TV doesn't know stays in the record through an edit here
        val bGroup = b.group()!!
        b.db.customGroupDao().insertChannels(listOf(CustomGroupChannelEntity(bGroup.id, "?elsewhere:live:9", 3)))
        b.db.customGroupDao().update(bGroup.copy(name = "Sport"))
        b.sync()
        a.sync()
        assertEquals("Sport", a.group()?.name)
        assertEquals(listOf("$pa:live:3", "$pa:live:1", "$pa:live:2", "?elsewhere:live:9"), a.channels())

        a.db.customGroupDao().deleteChannels(id)
        a.db.customGroupDao().delete(id)
        a.sync()
        b.sync()
        assertNull(b.group())
    }

    @Test
    fun `one-scan checkout link encodes next and plan on direct builds, never on play`() = runBlocking<Unit> {
        val direct = tv("direct")
        direct.account.startLinking("Living Room", afterLinkPlan = "yearly")
        val directWaiting = withTimeout(5_000) {
            direct.account.linking.first { it is LinkingState.Waiting }
        } as LinkingState.Waiting
        assertTrue(directWaiting.qrContent.contains("&next=upgrade&plan=yearly"))
        direct.account.cancelLinking()

        // Unknown plan names are ignored instead of injected into the QR fragment
        direct.account.startLinking("Living Room", afterLinkPlan = "bogus")
        val bogusWaiting = withTimeout(5_000) {
            direct.account.linking.first { it is LinkingState.Waiting }
        } as LinkingState.Waiting
        assertFalse(bogusWaiting.qrContent.contains("next=upgrade"))
        direct.account.cancelLinking()

        val play = tv("play", playStore = true)
        play.account.startLinking("Den", afterLinkPlan = "yearly")
        val playWaiting = withTimeout(5_000) {
            play.account.linking.first { it is LinkingState.Waiting }
        } as LinkingState.Waiting
        assertTrue(playWaiting.qrContent.endsWith("&s=play"))
        assertFalse(playWaiting.qrContent.contains("next=upgrade"))
        assertFalse(playWaiting.qrContent.contains("plan="))
        play.account.cancelLinking()
    }

    @Test
    fun `pollForPremium detects upgrade on account refresh and starts syncing`() = runBlocking<Unit> {
        cloud.limitsEnforced = true
        cloud.premium = false
        val a = tv("a")
        seedProfile(a)
        a.account.refresh()
        a.account.startLinking("Living Room")
        val waiting = withTimeout(5_000) { a.account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
        cloud.approve(waiting.code)
        withTimeout(5_000) { a.account.linking.first { it is LinkingState.Linked } }
        withTimeout(5_000) { a.account.syncStatus.first { it.phase == SyncStatus.Phase.PAUSED } }
        assertFalse(a.account.plan.value.premium)

        // Flip account to Premium on the server shortly after polling starts
        val beforeSyncPosts = cloud.syncPosts
        val flipJob = launch(Dispatchers.Default) {
            delay(60)
            cloud.premium = true
        }
        try {
            withTimeout(5_000) { a.account.pollForPremium(intervalMs = 20L) }
        } finally {
            flipJob.cancel()
        }
        assertTrue(a.account.plan.value.premium)
        assertTrue(cloud.syncPosts > beforeSyncPosts)
        assertEquals(SyncStatus.Phase.IDLE, a.account.syncStatus.value.phase)
    }

    @Test
    fun `taste picks sync across two TVs with the same rows`() = runBlocking<Unit> {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        val builtAt = cloud.now
        val picks = TastePicks(
            builtAtMs = builtAt,
            shelves = listOf(
                SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(10, 11, 12, 13, 14)),
                SavedTasteShelf(TasteKind.BECAUSE, 99, "Arrival", listOf(20, 21, 22, 23)),
            ),
        )
        first.db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, picks.encode())))
        first.link()
        second.link()
        second.sync()

        val synced = second.db.tasteDao().get(1, "MOVIE")
        assertNotNull(synced)
        assertEquals(0L, synced!!.resetAtMs)
        assertEquals(picks, TastePicks.decode(synced.record))
        assertTrue(second.db.syncDao().dirty().isEmpty())
    }

    @Test
    fun `both TVs building picks at once settle on the later build`() = runBlocking<Unit> {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        val earlier = TastePicks(
            builtAtMs = cloud.now - 5_000,
            shelves = listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(1, 2, 3, 4))),
        )
        val later = TastePicks(
            builtAtMs = cloud.now,
            shelves = listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(5, 6, 7, 8))),
        )
        first.db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, earlier.encode())))
        second.db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, later.encode())))

        first.link()
        second.link()
        first.sync()
        second.sync()

        val onFirst = TastePicks.decode(first.db.tasteDao().get(1, "MOVIE")!!.record)
        val onSecond = TastePicks.decode(second.db.tasteDao().get(1, "MOVIE")!!.record)
        assertEquals(later, onFirst)
        assertEquals(later, onSecond)
    }

    @Test
    fun `resetting recommendations syncs and older picks do not come back`() = runBlocking<Unit> {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it) }
        val initial = TastePicks(
            builtAtMs = cloud.now - 10_000,
            shelves = listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(1, 2, 3, 4))),
        )
        first.db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, initial.encode())))
        first.link()
        second.link()
        second.sync()
        assertEquals(initial, TastePicks.decode(second.db.tasteDao().get(1, "MOVIE")!!.record))

        // First TV resets recommendations
        val resetAt = cloud.now + 5_000
        cloud.now = resetAt
        first.db.tasteDao().upsert(
            listOf(
                TastePicksEntity(1, "MOVIE", resetAt, ""),
                TastePicksEntity(1, "SERIES", resetAt, ""),
            ),
        )
        // Second TV rebuilds picks without knowing about the reset (resetAtMs still 0)
        val staleBuild = TastePicks(
            builtAtMs = resetAt + 1_000,
            shelves = listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(9, 10, 11, 12))),
        )
        second.db.tasteDao().upsert(listOf(TastePicksEntity(1, "MOVIE", 0L, staleBuild.encode())))

        first.sync()
        second.sync()
        first.sync()
        second.sync()

        assertEquals(resetAt, first.db.tasteDao().get(1, "MOVIE")!!.resetAtMs)
        assertEquals("", first.db.tasteDao().get(1, "MOVIE")!!.record)
        assertEquals(resetAt, second.db.tasteDao().get(1, "MOVIE")!!.resetAtMs)
        assertEquals("", second.db.tasteDao().get(1, "MOVIE")!!.record)
        assertEquals(resetAt, second.db.tasteDao().get(1, "SERIES")!!.resetAtMs)
    }

    @Test
    fun `deleting a profile deletes its synced picks records`() = runBlocking<Unit> {
        val first = tv("first")
        val second = tv("second")
        listOf(first, second).forEach { seedProfile(it, "Home", 1) }
        seedProfile(first, "Kids", 2)
        val picks = TastePicks(
            builtAtMs = cloud.now,
            shelves = listOf(SavedTasteShelf(TasteKind.PICKS, 0, "", listOf(1, 2, 3, 4))),
        )
        first.db.tasteDao().upsert(
            listOf(
                TastePicksEntity(2, "MOVIE", 0L, picks.encode()),
                TastePicksEntity(2, "SERIES", 0L, picks.encode()),
            ),
        )
        first.link()
        second.link()
        second.sync()
        assertEquals(2, second.db.tasteDao().getAll(2).size)

        first.actions.deleteProfile(2)
        first.sync()
        second.sync()
        assertTrue(second.db.tasteDao().getAll(2).isEmpty())
        assertTrue(
            first.db.syncDao().states().filter { it.collection == Collections.PICKS }.all { it.deleted },
        )
    }

    @Test
    fun `syncForPicks is a no-op when unlinked or on a free plan`() = runBlocking<Unit> {
        val unlinked = tv("unlinked")
        val beforeUnlinked = cloud.syncPosts
        unlinked.account.syncForPicks()
        assertEquals(beforeUnlinked, cloud.syncPosts)

        cloud.limitsEnforced = true
        cloud.premium = false
        val free = tv("free")
        seedProfile(free)
        free.account.refresh()
        free.account.startLinking("Living Room")
        val waiting = withTimeout(5_000) { free.account.linking.first { it is LinkingState.Waiting } } as LinkingState.Waiting
        cloud.approve(waiting.code)
        withTimeout(5_000) { free.account.linking.first { it is LinkingState.Linked } }
        withTimeout(5_000) { free.account.syncStatus.first { it.phase == SyncStatus.Phase.PAUSED } }

        val beforeFree = cloud.syncPosts
        free.account.syncForPicks()
        assertEquals(beforeFree, cloud.syncPosts)
    }
}

