package com.slate.tv.ui

import android.app.Application
import com.slate.tv.data.db.CategoryKey
import com.slate.tv.data.repo.KidsLiveFixture
import com.slate.tv.domain.ChannelListRef
import com.slate.tv.domain.LiveSubTab
import com.slate.tv.domain.OWN_GROUP_PLAYLIST_ID
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ChannelZapOrderTest {

    private val fx = KidsLiveFixture()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        fx.close()
        Dispatchers.resetMain()
    }

    private suspend fun SlateViewModel.playing(streamId: String) = withTimeout(5_000) {
        while (uiState.value.activePlayback?.liveChannel?.channelKey != fx.key(streamId)) delay(10)
    }

    private suspend fun viewModel(): SlateViewModel {
        fx.setUp()
        listOf("1", "2", "3").forEach { fx.repository.toggleFavoriteChannel(fx.key(it)) }
        fx.repository.orderFavorites(listOf("3", "1", "2").map(fx::key))
        // Skip startup sync so the test never touches the network
        return SlateViewModel(
            object : SlateRepositoryContract by fx.repository {
                override suspend fun bootstrapInitialState() = Unit
            },
        )
    }

    @Test
    fun `channel up and down follow the favorites they were picked from`() = runBlocking {
        val viewModel = viewModel()
        viewModel.playFavorite(fx.key("3"))
        viewModel.playing("3")
        viewModel.zapLiveChannel(1)
        viewModel.playing("1")
        // Reloaded after a change, from the same list
        viewModel.forgetChannelOrder()
        viewModel.zapLiveChannel(1)
        viewModel.playing("2")
        assertEquals(LiveSubTab.FAVORITES, viewModel.channelList.subTab)
    }

    @Test
    fun `an own group zaps in its order, and a channel outside it goes back to every channel`() = runBlocking {
        val viewModel = viewModel()
        val id = fx.repository.createOwnGroup("Mine")!!
        listOf("4", "2").forEach { fx.repository.setInOwnGroup(id, fx.key(it), true) }
        val list = ChannelListRef(LiveSubTab.CATEGORIES, CategoryKey.of(OWN_GROUP_PLAYLIST_ID, "$id"))
        viewModel.updateCachedLiveChannels(fx.repository.getLiveChannels(list.subTab, list.categoryKey), list)
        viewModel.playLive(fx.key("4"))
        viewModel.playing("4")
        viewModel.zapLiveChannel(1)
        viewModel.playing("2")

        viewModel.playLive(fx.key("1"))
        viewModel.playing("1")
        assertEquals(ChannelListRef(LiveSubTab.ALL), viewModel.channelList)
        viewModel.zapLiveChannel(1)
        viewModel.playing("2")
    }
}
