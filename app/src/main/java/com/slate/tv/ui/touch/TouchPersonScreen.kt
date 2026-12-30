package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.ui.screens.PersonScreen

/** An actor's titles, shown inside the shell. Placeholder: the TV screen under a touch header. */
@Composable
fun TouchPersonScreen(env: TouchEnv, personId: Int, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(title = "", onBack = onBack)
        PersonScreen(
            personId = personId,
            repository = env.repository,
            refreshNonce = uiState.refreshNonce,
            onBack = onBack,
            onOpenTitle = viewModel::openDetail,
            restoreKey = null,
            modifier = Modifier.weight(1f),
        )
    }
}
