package com.slate.tv.ui.touch

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.repo.RepoHarness
import com.slate.tv.domain.DvrRepeatRule
import com.slate.tv.domain.GuideChannelModel
import com.slate.tv.domain.GuideProgrammeModel
import com.slate.tv.domain.LiveCardModel
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.ui.theme.SlateTheme
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The phone and tablet guides over invented channels; each test also leaves a picture in build/touch-captures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = PHONE)
class TouchLiveScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val harness = RepoHarness()

    private val now = LocalDateTime.of(2030, 1, 10, 20, 14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val anchor = slotOf(now)
    private val played = mutableListOf<String>()

    private val names = listOf("Meridian One", "Meridian Two", "Kestrel News", "Harbour 24", "Arena Field", "Arena Court", "Velodrome", "Cinema Nocturne", "Atlas Wild")
    private val guideChannels = names.mapIndexed { i, name ->
        GuideChannelModel("k$i", "e$i", 101 + i, name, "", i == 0, if (i == 0) 1 else 0)
    }
    private val titles = listOf("The Late Table", "Studio Nine", "The Evening Report", "The Long Read", "The Touchline", "Centre Court Replay", "Stage Highlights", "Salt Arithmetic", "Estuary")

    private fun shows(i: Int): List<GuideProgrammeModel> {
        val minute = 60_000L
        val start = anchor - (30 + 30 * (i % 3)) * minute
        val end = anchor + (30 + 60 * (i % 2)) * minute
        return listOf(
            GuideProgrammeModel("e$i", "Morning ${i + 1}", "", start - 120 * minute, start),
            GuideProgrammeModel("e$i", titles[i], "An invented programme.", start, end),
            GuideProgrammeModel("e$i", "Winter Index ${i + 1}", "A librarian catalogues the last winter.", end, end + 90 * minute),
            GuideProgrammeModel("e$i", "Night Migrations", "", end + 90 * minute, end + 200 * minute),
        )
    }

    private val cards = guideChannels.mapIndexed { i, c ->
        LiveCardModel(
            channelKey = c.channelKey, streamId = "$i", channelNum = c.channelNum, channelName = c.name,
            categoryId = "1", categoryName = "News", logoUrl = "", streamUrl = "", isFavorite = i == 0,
            nowTitle = titles[i], nowDescription = "", nextTitle = "Winter Index ${i + 1}",
            remainingLabel = "20m left", progressFraction = 0.6f, qualityLabel = "", hasGuide = true, epgChannelId = "e$i",
        )
    }

    private val repository = object : SlateRepositoryContract by harness.repository {
        override fun cachedLiveChannels(): List<LiveCardModel>? = null
        override suspend fun getLiveCategories() = emptyList<LiveCategoryEntity>()
        override suspend fun getGuideChannels() = guideChannels
        override suspend fun getLiveChannels(subTab: LiveSubTab, categoryId: String?) =
            if (subTab == LiveSubTab.FAVORITES) cards.take(3) else cards
        override suspend fun getGuideProgrammes(epgChannelIds: List<String>, startMs: Long, endMs: Long) =
            epgChannelIds.associateWith { id -> shows(id.drop(1).toInt()).filter { it.endMs > startMs && it.startMs < endMs } }
    }

    @After
    fun tearDown() = harness.close()

    private fun show(form: FormFactor, kids: Boolean = false, recording: LiveRecording? = null, onLocked: () -> Unit = {}) {
        val actions = LiveActions(
            playLive = { played += it },
            openTitle = {},
            playRequest = {},
            channelsUpdated = { _, _ -> },
            banner = {},
            groupsChanged = {},
            manageKids = null,
            requireRecording = onLocked,
        )
        compose.setContent {
            SlateTheme {
                CompositionLocalProvider(LocalFormFactor provides form) {
                    TouchLiveContent(repository, actions, recording, kids, syncKey = 1, clock = { now })
                }
            }
        }
        compose.waitForIdle()
    }

    /** Draws the newest window (a sheet has its own) into a bitmap. */
    private fun capture(name: String) {
        compose.waitForIdle()
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        val view = (roots.last().root as ViewRootForTest).view.rootView
        compose.runOnUiThread {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val file = File("build/touch-captures/$name.png").apply { parentFile?.mkdirs() }
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun hold(text: String) =
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnLongClick)

    @Test
    fun aPhoneRowPlaysItsChannelAndALaterTimeOpensDetails() {
        show(FormFactor.PHONE)
        capture("phone-guide")
        compose.onNodeWithText("The Late Table").performClick()
        assertEquals(listOf("k0"), played)

        compose.onNodeWithText("9:30").performClick()
        compose.waitForIdle()
        capture("phone-guide-later")
        compose.onNodeWithText("Winter Index 1").performClick()
        compose.waitForIdle()
        capture("phone-details")
        assertEquals(listOf("k0"), played)
        compose.onNodeWithText("Watch Meridian One").performClick()
        assertEquals(listOf("k0", "k0"), played)
    }

    @Test
    fun holdingAPhoneRowOpensTheChannelMenu() {
        show(FormFactor.PHONE)
        hold("The Late Table")
        compose.waitForIdle()
        capture("phone-menu")
        compose.onNodeWithText("Add to group…").assertExists()
        compose.onNodeWithText("Remove from favorites").assertExists()
    }

    @Test
    fun aLockedRecordButtonCarriesAPadlockAndAsksToUnlock() {
        var asked = 0
        val never = object : LiveRecorder {
            override suspend fun recordNow(channel: LiveCardModel): String = error("locked")
            override fun stop(recordingId: Long) = error("locked")
            override suspend fun scheduleChannel(channel: LiveCardModel, delayMin: Int, durationMin: Int, repeat: DvrRepeatRule): String =
                error("locked")
            override suspend fun scheduleProgramme(
                channelKey: String,
                programme: GuideProgrammeModel,
                endPaddingMin: Int,
                repeat: DvrRepeatRule,
            ): String? = error("locked")
            override suspend fun cancel(scheduleId: Long) = error("locked")
        }
        val locked = LiveRecording(allowed = false, emptyList(), emptyList(), endPaddingMin = 5, recorder = never)
        show(FormFactor.PHONE, recording = locked, onLocked = { asked++ })
        compose.onNodeWithText("9:30").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Winter Index 1").performClick()
        compose.waitForIdle()
        capture("phone-details-locked")
        compose.onNodeWithText("Record").performClick()
        compose.waitForIdle()
        assertEquals(1, asked)
    }

    @Test
    fun aKidsProfileHasNoHoldMenuOrGroups() {
        show(FormFactor.PHONE, kids = true)
        compose.onNodeWithText("The Late Table").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        assertEquals(0, compose.onAllNodesWithContentDescription("Manage channel groups").fetchSemanticsNodes().size)
    }

    @Test
    fun favoritesCanBeMoved() {
        show(FormFactor.PHONE)
        compose.onNodeWithText("Favorites").performClick()
        compose.waitForIdle()
        capture("phone-favorites")
        hold("The Late Table")
        compose.waitForIdle()
        compose.onNodeWithText("Move").performClick()
        compose.waitForIdle()
        capture("phone-move")
        compose.onNodeWithContentDescription("Drag Meridian One").assertExists()
        compose.onNodeWithContentDescription("Done moving").performClick()
        compose.waitForIdle()
    }

    @Test
    fun aPhoneOnItsSideStillShowsChannels() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xhdpi")
        show(FormFactor.PHONE)
        capture("phone-landscape")
        compose.onNodeWithText("The Late Table").assertExists()
    }

    @Test
    fun aTabletGridPlaysWhatIsOnAndShowsDetailsForWhatIsNot() {
        RuntimeEnvironment.setQualifiers("w1192dp-h800dp-land-mdpi")
        show(FormFactor.TABLET)
        compose.onNodeWithText("The Late Table").performClick()
        assertEquals(listOf("k0"), played)
        compose.onNodeWithText("Winter Index 8").performClick()
        compose.waitForIdle()
        capture("tablet-guide")
        assertEquals(listOf("k0"), played)
        compose.onNodeWithContentDescription("Close details").assertExists()
        compose.onNodeWithText("Watch Cinema Nocturne").assertExists()
    }

    @Test
    fun aTabletUprightShowsDetailsInASheet() {
        RuntimeEnvironment.setQualifiers("w712dp-h1280dp-port-mdpi")
        show(FormFactor.TABLET)
        capture("tablet-portrait")
        compose.onNodeWithText("Winter Index 1").performClick()
        compose.waitForIdle()
        capture("tablet-portrait-details")
        compose.onNodeWithText("Watch Meridian One").assertExists()
    }
}

private const val PHONE = "w412dp-h915dp-port-xhdpi"
