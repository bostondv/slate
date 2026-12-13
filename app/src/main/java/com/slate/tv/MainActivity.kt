package com.slate.tv

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.slate.tv.ui.SlateRootApp
import com.slate.tv.ui.SlateViewModel
import com.slate.tv.ui.theme.SlateTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.rgb(12, 12, 14)),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.rgb(12, 12, 14)),
        )

        val app = application as SlateApp

        setContent {
            val viewModel: SlateViewModel = viewModel(
                factory = SlateViewModel.Factory(app.repository),
            )
            SlateTheme {
                SlateRootApp(
                    viewModel = viewModel,
                    repository = app.repository,
                    playerManager = app.playerManager,
                    setupUrl = app.qrSetupServer.setupUrl,
                )
            }
        }
    }
}
