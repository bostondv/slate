package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.slate.tv.domain.MediaType
import com.slate.tv.ui.screens.CatalogSectionScreen

/** Movies or Series. Placeholder: the TV screen under a touch header. */
@Composable
fun TouchCatalogScreen(env: TouchEnv, mediaType: MediaType, modifier: Modifier = Modifier) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(if (mediaType == MediaType.MOVIE) "Movies" else "Series")
        CatalogSectionScreen(
            mediaType = mediaType,
            repository = env.repository,
            syncProgress = syncProgress,
            refreshNonce = uiState.refreshNonce,
            onOpenDetail = viewModel::openDetail,
            onPlayVod = { viewModel.playVod(it) },
            onPlayLive = env::playLive,
            modifier = Modifier.weight(1f),
        )
    }
}
