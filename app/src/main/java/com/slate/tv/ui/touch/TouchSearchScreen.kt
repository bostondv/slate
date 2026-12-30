package com.slate.tv.ui.touch

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.slate.tv.ui.screens.SearchScreen

/** Search, shown inside the shell. Placeholder: the TV screen under a touch header. */
@Composable
fun TouchSearchScreen(env: TouchEnv, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        TouchPageHeader(title = "Search", onBack = onBack)
        SearchScreen(
            repository = env.repository,
            onOpenDetail = env.viewModel::openDetail,
            onPlayLive = env::playLive,
            modifier = Modifier.weight(1f),
        )
    }
}
