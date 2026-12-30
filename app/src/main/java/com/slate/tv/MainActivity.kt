package com.slate.tv

import com.slate.tv.data.dvr.RECORDING_SUPPORTED
import com.slate.tv.data.dvr.SAVING_SUPPORTED
import com.slate.tv.ui.components.HeldScroll
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import com.slate.tv.ui.SlateRootApp
import com.slate.tv.ui.SlateViewModel
import com.slate.tv.ui.theme.SlateTheme

class MainActivity : ComponentActivity() {

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) HeldScroll.reset()
    }

    /** Every key press, so that updates in the background wait for a pause in browsing. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        (application as SlateApp).repository.markBusy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.rgb(12, 12, 14)),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.rgb(12, 12, 14)),
        )

        val app = application as SlateApp

        setContent {
            val viewModel: SlateViewModel = viewModel(
                factory = SlateViewModel.Factory(
                    repository = app.repository,
                    isOnline = app.networkMonitor.isOnline,
                    canOpenOffline = SAVING_SUPPORTED || RECORDING_SUPPORTED,
                ),
            )
            // Plan refresh, sync pull and the free-tier check happen on return to the app, after Home has drawn
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(owner) {
                owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    // What was read while the app was out of sight may be stale
                    app.networkMonitor.refresh()
                    delay(5_000)
                    if (app.networkMonitor.isOnline.value) {
                        app.accountRepository.onForeground()
                        app.billingProvider.onForeground()
                    }
                }
            }
            val uiState by viewModel.uiState.collectAsState()
            val setupUrl by app.qrSetupServer.url.collectAsState()
            // The setup server listens only while its screen is up and the app is in front
            val pinResetFor = uiState.pinResetFor
            val showSetup = uiState.showQrSetup && !uiState.startLocked
            LaunchedEffect(showSetup, pinResetFor?.id) {
                if (!showSetup && pinResetFor == null) return@LaunchedEffect
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    app.qrSetupServer.start(resetPinOf = pinResetFor)
                    try {
                        awaitCancellation()
                    } finally {
                        app.qrSetupServer.stop()
                    }
                }
            }
            LaunchedEffect(Unit) { app.qrSetupServer.pinResets.collect(viewModel::onPinReset) }
            SlateTheme {
                SlateRootApp(
                    viewModel = viewModel,
                    repository = app.repository,
                    playerManager = app.playerManager,
                    setupUrl = setupUrl ?: app.qrSetupServer.baseUrl,
                    account = app.accountRepository,
                    billingProvider = app.billingProvider,
                    dvr = app.dvrRepository.takeIf { RECORDING_SUPPORTED },
                    updateChecker = app.updateChecker,
                    downloads = app.downloads.takeIf { SAVING_SUPPORTED },
                    isOnline = app.networkMonitor.isOnline,
                    onRetryNetwork = { app.networkMonitor.refresh() },
                )
            }
        }
    }
}
