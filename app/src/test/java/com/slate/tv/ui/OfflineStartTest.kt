package com.slate.tv.ui

import android.app.Application
import com.slate.tv.data.repo.KidsLiveFixture
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class OfflineStartTest {

    private val fx = KidsLiveFixture()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        fx.close()
        Dispatchers.resetMain()
    }

    private suspend fun start(
        online: Boolean,
        canOpenOffline: Boolean = true,
        adultPin: String? = null,
    ): SlateViewModel {
        fx.setUp(adultPin)
        val repository = object : SlateRepositoryContract by fx.repository {
            override suspend fun bootstrapInitialState() {
                activeProfile.first { it != null && it.hasPin == (adultPin != null) }
                allProfiles.first { it.size == 2 }
            }
        }
        return SlateViewModel(
            repository = repository,
            isOnline = MutableStateFlow(online),
            canOpenOffline = canOpenOffline,
        ).also { vm -> vm.await { !it.isBootstrapping } }
    }

    private suspend fun SlateViewModel.await(condition: (SlateUiState) -> Boolean) =
        withTimeout(5_000) { while (!condition(uiState.value)) delay(10) }

    @Test
    fun `cold start offline lands on Library Offline without setup screen`() = runBlocking {
        val viewModel = start(online = false, canOpenOffline = true)
        val state = viewModel.uiState.value
        assertEquals(NavDestination.LIBRARY, state.activeDestination)
        assertTrue(state.openLibraryOffline)
        assertFalse(state.showQrSetup)
    }

    @Test
    fun `cold start online lands on Home`() = runBlocking {
        val viewModel = start(online = true, canOpenOffline = true)
        val state = viewModel.uiState.value
        assertEquals(NavDestination.HOME, state.activeDestination)
        assertFalse(state.openLibraryOffline)
    }

    @Test
    fun `cold start offline without saving support stays on Home`() = runBlocking {
        val viewModel = start(online = false, canOpenOffline = false)
        val state = viewModel.uiState.value
        assertEquals(NavDestination.HOME, state.activeDestination)
        assertFalse(state.openLibraryOffline)
    }

    @Test
    fun `openDownloads routes to Library Offline and clears detail stack`() = runBlocking {
        val viewModel = start(online = true, canOpenOffline = true)
        viewModel.openDetail("movie:1")
        assertEquals(listOf("movie:1"), viewModel.uiState.value.detailStack)

        viewModel.openDownloads()
        val state = viewModel.uiState.value
        assertEquals(NavDestination.LIBRARY, state.activeDestination)
        assertTrue(state.openLibraryOffline)
        assertTrue(state.detailStack.isEmpty())

        viewModel.consumeOpenLibraryOffline()
        assertFalse(viewModel.uiState.value.openLibraryOffline)
    }

    @Test
    fun `offline cold start still respects profile PIN lock`() = runBlocking {
        val viewModel = start(online = false, canOpenOffline = true, adultPin = "1234")
        assertTrue(viewModel.uiState.value.startLocked)
        assertEquals(NavDestination.LIBRARY, viewModel.uiState.value.activeDestination)
        assertTrue(viewModel.uiState.value.openLibraryOffline)

        viewModel.submitPinPrompt("1234")
        viewModel.await { !it.startLocked }
        assertEquals(NavDestination.LIBRARY, viewModel.uiState.value.activeDestination)
        assertTrue(viewModel.uiState.value.openLibraryOffline)
    }
}
