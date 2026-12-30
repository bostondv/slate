package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.ui.screens.DetailScreen

/** A title's page, shown inside the shell. Placeholder: the TV screen under a touch header. */
@Composable
fun TouchDetailScreen(env: TouchEnv, itemKey: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(title = "", onBack = onBack)
        DetailScreen(
            itemKey = itemKey,
            repository = env.repository,
            refreshNonce = uiState.refreshNonce,
            onBack = onBack,
            onStartOver = { key, sourceIndex -> viewModel.playVodFromBeginning(key, sourceIndex) },
            onPlayItem = { key, sourceIndex, episode -> viewModel.playVod(key, sourceIndex, episode) },
            onSavedChanged = viewModel::onSavedChanged,
            onOpenRelated = viewModel::openDetail,
            modifier = Modifier.weight(1f),
        )
    }
}
