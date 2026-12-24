package com.slate.tv.ui

import android.app.Application
import com.slate.tv.data.repo.KidsLiveFixture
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
import org.junit.Assert.assertFalse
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
class StartLockTest {

    private val fx = KidsLiveFixture()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        fx.close()
        Dispatchers.resetMain()
    }

    /** A start of the app on the adult profile, without the startup sync. */
    private suspend fun start(adultPin: String?): SlateViewModel {
        fx.setUp(adultPin)
        val repository = object : SlateRepositoryContract by fx.repository {
            override suspend fun bootstrapInitialState() {
                activeProfile.first { it != null && it.hasPin == (adultPin != null) }
                allProfiles.first { it.size == 2 }
            }
        }
        return SlateViewModel(repository).also { vm -> vm.await { !it.isBootstrapping } }
    }

    private suspend fun SlateViewModel.await(condition: (SlateUiState) -> Boolean) =
        withTimeout(5_000) { while (!condition(uiState.value)) delay(10) }

    @Test
    fun `starting on a locked profile asks for its PIN`() = runBlocking {
        val viewModel = start(adultPin = "1234")
        assertTrue(viewModel.uiState.value.startLocked)
        assertEquals(1L, viewModel.uiState.value.pinPrompt?.verifyProfileId)

        viewModel.submitPinPrompt("9999")
        viewModel.await { it.pinErrorMessage != null }
        assertTrue(viewModel.uiState.value.startLocked)

        viewModel.submitPinPrompt("1234")
        viewModel.await { !it.startLocked }
        val state = viewModel.uiState.value
        assertNull(state.pinPrompt)
        assertFalse(state.showProfiles)
        assertNull(state.bannerMessage)
    }

    @Test
    fun `leaving the PIN pad does not unlock the profile`() = runBlocking {
        val viewModel = start(adultPin = "1234")
        viewModel.dismissPinPrompt()
        viewModel.closeProfiles()
        assertTrue(viewModel.uiState.value.startLocked)
        assertTrue(viewModel.uiState.value.showProfiles)

        viewModel.requestSwitchProfile(viewModel.activeProfile.value!!)
        assertTrue(viewModel.uiState.value.startLocked)
        assertEquals(1L, viewModel.uiState.value.pinPrompt?.verifyProfileId)
    }

    @Test
    fun `a PIN reset goes back to the pad, still locked`() = runBlocking {
        val viewModel = start(adultPin = "1234")
        viewModel.requestPinReset()
        assertEquals(1L, viewModel.uiState.value.pinResetFor?.id)
        viewModel.onPinReset(99L)
        assertEquals(1L, viewModel.uiState.value.pinResetFor?.id)

        viewModel.onPinReset(1L)
        val state = viewModel.uiState.value
        assertNull(state.pinResetFor)
        assertTrue(state.startLocked)
        assertEquals("PIN changed. Enter the new one.", state.pinPrompt?.subtitle)
    }

    @Test
    fun `another profile without a PIN can be picked instead`() = runBlocking {
        val viewModel = start(adultPin = "1234")
        viewModel.dismissPinPrompt()
        viewModel.requestSwitchProfile(fx.kid)
        viewModel.await { !it.startLocked }
        assertEquals(fx.kid.id, viewModel.activeProfile.value?.id)
    }

    @Test
    fun `a profile without a PIN starts straight away`() = runBlocking {
        val viewModel = start(adultPin = null)
        assertFalse(viewModel.uiState.value.startLocked)
        assertNull(viewModel.uiState.value.pinPrompt)
        assertFalse(viewModel.uiState.value.showProfiles)
    }

    @Test
    fun `leaving a title after saving it reloads the screen underneath, once`() = runBlocking {
        val viewModel = start(adultPin = null)
        val before = viewModel.uiState.value.refreshNonce
        viewModel.openDetail("movie:1")
        viewModel.popDetail()
        assertEquals(before, viewModel.uiState.value.refreshNonce)

        viewModel.openDetail("movie:1")
        viewModel.openDetail("movie:2")
        viewModel.onSavedChanged()
        viewModel.popDetail()
        assertEquals(before, viewModel.uiState.value.refreshNonce)
        viewModel.popDetail()
        assertEquals(before + 1, viewModel.uiState.value.refreshNonce)

        viewModel.openDetail("movie:1")
        viewModel.popDetail()
        assertEquals(before + 1, viewModel.uiState.value.refreshNonce)
    }
}
