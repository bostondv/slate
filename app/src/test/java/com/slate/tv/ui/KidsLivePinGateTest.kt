package com.slate.tv.ui

import android.app.Application
import com.slate.tv.data.repo.KidsLiveFixture
import com.slate.tv.domain.ProfileModel
import com.slate.tv.domain.SlateRepositoryContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class KidsLivePinGateTest {

    private val fx = KidsLiveFixture()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        fx.close()
        Dispatchers.resetMain()
    }

    private suspend fun viewModel(adultPin: String?, asKid: Boolean): Pair<SlateViewModel, ProfileModel> {
        fx.setUp(adultPin)
        if (asKid) assertTrue(fx.repository.switchProfile(fx.kid.id, null))
        // Skip startup sync so the test never touches the network
        val repository = object : SlateRepositoryContract by fx.repository {
            override suspend fun bootstrapInitialState() = Unit
        }
        val viewModel = SlateViewModel(repository)
        val activeId = if (asKid) fx.kid.id else 1L
        withTimeout(5_000) {
            viewModel.activeProfile.first { it?.id == activeId }
            viewModel.allProfiles.first { list -> list.size == 2 && list.any { !it.isKids && it.hasPin == (adultPin != null) } }
        }
        return viewModel to fx.kid
    }

    private suspend fun SlateViewModel.await(condition: (SlateUiState) -> Boolean) =
        withTimeout(5_000) { while (!condition(uiState.value)) delay(10) }

    @Test
    fun `the editor opens only after the parent PIN`() = runBlocking {
        val (viewModel, kid) = viewModel(adultPin = "1234", asKid = true)

        viewModel.requestEditKidsLive(kid)
        assertTrue(viewModel.uiState.value.pinPrompt is PinPromptState.EditKidsLive)
        assertNull(viewModel.uiState.value.kidsLiveEditor)

        viewModel.submitPinPrompt("9999")
        viewModel.await { it.pinErrorMessage != null }
        assertNull(viewModel.uiState.value.kidsLiveEditor)

        viewModel.submitPinPrompt("1234")
        viewModel.await { it.kidsLiveEditor != null }
        assertEquals(kid.id, viewModel.uiState.value.kidsLiveEditor?.id)
        assertNull(viewModel.uiState.value.pinPrompt)

        viewModel.closeKidsLiveEditor()
        assertNull(viewModel.uiState.value.kidsLiveEditor)
    }

    @Test
    fun `an adult with a PIN is still asked for it`() = runBlocking {
        val (viewModel, kid) = viewModel(adultPin = "1234", asKid = false)
        viewModel.requestEditKidsLive(kid)
        assertTrue(viewModel.uiState.value.pinPrompt is PinPromptState.EditKidsLive)
        assertNull(viewModel.uiState.value.kidsLiveEditor)
    }

    @Test
    fun `without any PIN a kid cannot open the editor`() = runBlocking {
        val (viewModel, kid) = viewModel(adultPin = null, asKid = true)
        viewModel.requestEditKidsLive(kid)
        assertNull(viewModel.uiState.value.pinPrompt)
        assertNull(viewModel.uiState.value.kidsLiveEditor)
    }

    @Test
    fun `without any PIN an adult opens the editor directly`() = runBlocking {
        val (viewModel, kid) = viewModel(adultPin = null, asKid = false)
        viewModel.requestEditKidsLive(kid)
        assertEquals(kid.id, viewModel.uiState.value.kidsLiveEditor?.id)
    }
}
