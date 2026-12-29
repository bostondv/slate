package com.slate.tv.ui

import com.slate.tv.ui.components.HeldScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.slate.tv.ui.screens.LimitPromptPanel
import com.slate.tv.ui.screens.LinkingScreen
import com.slate.tv.ui.screens.tvName
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.slate.tv.data.update.UpdateChecker
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.ui.components.DownloadsUi
import com.slate.tv.ui.components.LocalDownloads
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.AccountState
import com.slate.tv.data.cloud.BillingProvider
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.DirectQrBillingProvider
import com.slate.tv.domain.KidsLiveGate
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.PersonKey
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.PlayerScreen
import com.slate.tv.player.SlatePlayerManager
import androidx.compose.ui.unit.dp
import com.slate.tv.ui.components.CalmScroll
import com.slate.tv.ui.components.CardMenuController
import com.slate.tv.ui.components.CardMenuHost
import com.slate.tv.ui.components.FocusMemory
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalPaneInset
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.LocalFocusMemory
import com.slate.tv.ui.components.LocalRailFocusRequester
import com.slate.tv.ui.components.QrSetupOverlay
import com.slate.tv.ui.components.SlateLoadingState
import com.slate.tv.ui.components.SlateSidebarOverlay
import com.slate.tv.ui.components.trapFocus
import com.slate.tv.ui.screens.CatalogSectionScreen
import com.slate.tv.ui.screens.DetailScreen
import com.slate.tv.ui.screens.HomeScreen
import com.slate.tv.ui.screens.LibraryScreen
import com.slate.tv.ui.screens.KidsLiveEditorScreen
import com.slate.tv.ui.screens.LiveTvScreen
import com.slate.tv.ui.screens.PersonScreen
import com.slate.tv.ui.screens.PinDialog
import com.slate.tv.data.cloud.allowsFeature
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.ui.screens.PremiumScreen
import com.slate.tv.ui.screens.ProfilesScreen
import com.slate.tv.ui.screens.RecordingConflictPanel
import com.slate.tv.ui.screens.SearchScreen
import com.slate.tv.ui.screens.SettingsScreen
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSize
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// ~6s of eager retries (may pull focus out of the rail after a destination switch);
// after that keep polling, but only while nothing at all is focused (e.g. first sync).
private const val FOCUS_RETRY_COUNT = 120
private const val FOCUS_RETRY_MS = 50L

@Composable
fun SlateRootApp(
    viewModel: SlateViewModel,
    repository: SlateRepositoryContract,
    playerManager: SlatePlayerManager,
    setupUrl: String,
    modifier: Modifier = Modifier,
    account: AccountRepository? = null,
    billingProvider: BillingProvider = remember { DirectQrBillingProvider() },
    dvr: DvrRepository? = null,
    updateChecker: UpdateChecker? = null,
    downloads: DownloadRepository? = null,
    isOnline: StateFlow<Boolean> = remember { MutableStateFlow(true) },
    onRetryNetwork: () -> Unit = {},
) {
    val colors = SlateTheme.colors
    val online by isOnline.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val activePlaylist by viewModel.activePlaylist.collectAsState()
    val allPlaylists by viewModel.allPlaylists.collectAsState()
    val playbackSettings by viewModel.playbackSettings.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val allProfiles by viewModel.allProfiles.collectAsState()

    val railFocusRequester = remember { FocusRequester() }
    val contentFocusRequester = remember { FocusRequester() }

    LaunchedEffect(playbackSettings) {
        playerManager.updateSettings(playbackSettings)
    }

    LaunchedEffect(uiState.bannerMessage) {
        if (uiState.bannerMessage != null) {
            delay(3500)
            viewModel.clearBanner()
        }
    }

    val activePlayback = uiState.activePlayback
    val activeDetailKey = uiState.detailStack.lastOrNull()
    val shellFocus = remember { FocusMemory() }
    val detailFocus = remember { FocusMemory() }
    val cardMenu = remember { CardMenuController() }
    // A menu belongs to the screen it was opened on
    LaunchedEffect(uiState.activeDestination, activeProfile?.id, activePlayback == null) { cardMenu.close() }
    var contentFocused by remember { mutableStateOf(false) }
    var railFocused by remember { mutableStateOf(false) }
    // Focus also falls into the rail by itself while a screen has nothing to focus yet
    var railUsed by remember { mutableStateOf(false) }
    var qrSetupFromBackup by remember { mutableStateOf(false) }
    var qrSetupFromSmb by remember { mutableStateOf(false) }
    var openSettingsRecording by remember { mutableStateOf(false) }
    var pendingTuneConflict by remember { mutableStateOf<Pair<String, com.slate.tv.domain.DvrRecordingModel>?>(null) }
    val appUiScope = rememberCoroutineScope()
    var restoreRelatedKey by remember { mutableStateOf<String?>(null) }
    // True while an overlay (Detail, QR setup, Profiles) covered the shell, so we know to put focus back
    var shellOverlayWasOpen by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.showQrSetup) {
        if (!uiState.showQrSetup) {
            qrSetupFromBackup = false
            qrSetupFromSmb = false
            // Joining from first-run setup ends when the account's playlist arrives
            if (account?.linking?.value == LinkingState.Linked) account.cancelLinking()
        }
    }
    val linking = account?.linking?.collectAsState()?.value ?: LinkingState.Idle
    val plan = account?.plan?.collectAsState()?.value
    val dvrRecordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    val hasActiveDvrRecording = remember(dvrRecordings) { dvrRecordings.any { it.isRecording } }
    val limitPromptOpen = account?.limitPrompt?.collectAsState()?.value != null
    val premiumOpen = uiState.premiumFeature != null && account != null
    // A store's plans arrive after the first frame
    billingProvider.changes.collectAsState().value
    val canOfferPremium = account != null && plan != null &&
        billingProvider.canOfferUpgrade(plan, isKids = activeProfile?.isKids == true)
    val canRecordDvr = activeProfile?.isKids != true &&
        (plan == null || plan.allowsFeature(PremiumFeature.DVR_RECORDING))

    val downloadsUi = remember(downloads) { downloads?.let { DownloadsUi(it, appUiScope) } }
    if (downloadsUi != null) {
        downloadsUi.premium = plan?.allowsFeature(PremiumFeature.DOWNLOADS) != false
        downloadsUi.canOffer = activeProfile?.isKids != true
        downloadsUi.onMessage = viewModel::showBanner
        downloadsUi.onLocked = {
            if (canOfferPremium) {
                viewModel.openPremium(PremiumFeature.DOWNLOADS)
            } else {
                viewModel.showBanner("Downloads require Slate Premium.")
            }
        }
        LaunchedEffect(downloadsUi) { downloads!!.downloads.collect { downloadsUi.rows = it } }
    }

    val safePlayLive: (String) -> Unit = { channelKey ->
        val conflict = dvr?.tuningConflict(channelKey)
        if (conflict != null) {
            pendingTuneConflict = channelKey to conflict
        } else {
            viewModel.playLive(channelKey)
        }
    }

    // Hand focus back to whichever layer is on top. Retries because screens load asynchronously
    // and have nothing focusable until their first rows arrive.
    LaunchedEffect(
        uiState.isBootstrapping,
        uiState.activeDestination,
        activeDetailKey == null,
        activePlayback == null,
        uiState.showQrSetup,
        uiState.showProfiles,
        uiState.kidsLiveEditor == null,
        uiState.pinPrompt == null,
        limitPromptOpen,
        premiumOpen,
    ) {
        if (
            uiState.isBootstrapping ||
            activePlayback != null ||
            uiState.showQrSetup ||
            uiState.showProfiles ||
            uiState.kidsLiveEditor != null ||
            uiState.pinPrompt != null ||
            limitPromptOpen ||
            premiumOpen
        ) {
            if (uiState.showQrSetup || uiState.showProfiles || uiState.kidsLiveEditor != null || limitPromptOpen || premiumOpen) {
                shellOverlayWasOpen = true
            }
            return@LaunchedEffect
        }
        if (activeDetailKey != null) {
            shellOverlayWasOpen = true
            detailFocus.restore()
            return@LaunchedEffect
        }
        if (shellOverlayWasOpen) {
            // Compose's unmount recovery parks focus on the first focusable (a tab) before this runs,
            // so contentFocused is already true. Force the remembered control back anyway.
            shellOverlayWasOpen = false
            repeat(10) {
                delay(FOCUS_RETRY_MS)
                if (shellFocus.restore()) return@LaunchedEffect
            }
        }
        // Let HomeScreen's key-based lastPlayedKey FocusRequester win first on playback exit
        if (uiState.activeDestination == NavDestination.HOME && uiState.lastPlayedKey != null) {
            delay(100)
        }
        var attempt = 0
        railUsed = false
        while (!contentFocused) {
            if (attempt++ < FOCUS_RETRY_COUNT || !railFocused || !railUsed) {
                if (!shellFocus.restore()) runCatching { contentFocusRequester.requestFocus() }
            }
            delay(FOCUS_RETRY_MS)
        }
    }

    // D-pad Back handling across overlays, Detail stack, and destinations
    BackHandler(enabled = uiState.showQrSetup && activePlaylist != null) {
        viewModel.closeQrSetup()
    }
    val popDetail: () -> Unit = {
        // Remember which "More Like This" card launched the title we are leaving
        restoreRelatedKey = if (uiState.detailStack.size > 1) uiState.detailStack.last() else null
        viewModel.popDetail()
    }
    BackHandler(
        enabled = !uiState.showQrSetup &&
            !uiState.showProfiles &&
            !premiumOpen &&
            uiState.kidsLiveEditor == null &&
            uiState.pinPrompt == null &&
            uiState.detailStack.isNotEmpty(),
    ) {
        popDetail()
    }
    // Back from content opens the rail on the current destination first
    BackHandler(
        enabled = !uiState.showQrSetup &&
            !uiState.showProfiles &&
            !premiumOpen &&
            uiState.kidsLiveEditor == null &&
            uiState.pinPrompt == null &&
            uiState.detailStack.isEmpty() &&
            !railFocused,
    ) {
        runCatching { railFocusRequester.requestFocus() }
    }
    // Back from the rail: non-Home goes Home; on Home the default handler exits the app
    BackHandler(
        enabled = !uiState.showQrSetup &&
            !uiState.showProfiles &&
            !premiumOpen &&
            uiState.kidsLiveEditor == null &&
            uiState.pinPrompt == null &&
            uiState.detailStack.isEmpty() &&
            railFocused &&
            uiState.activeDestination != NavDestination.HOME,
    ) {
        shellFocus.clear()
        viewModel.selectDestination(NavDestination.HOME)
    }

    val moveFocusToContent: () -> Unit = remember(shellFocus, contentFocusRequester) {
        {
            if (!shellFocus.restore()) runCatching { contentFocusRequester.requestFocus() }
        }
    }
    val onPlayVod: (String) -> Unit = remember(viewModel) { { key -> viewModel.playVod(key) } }
    val onOpenDownloads: (() -> Unit)? = if (downloads != null || dvr != null) {
        {
            shellFocus.clear()
            viewModel.openDownloads()
        }
    } else {
        null
    }
    var openSettingsAbout by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .onPreviewKeyEvent {
                HeldScroll.onKey(it.nativeKeyEvent)
                false
            },
    ) {
        // Lists keep a row of context around the focused one
        CalmScroll(before = 44.dp, after = 44.dp) { CompositionLocalProvider(
            LocalCardMenu provides cardMenu,
            LocalDownloads provides downloadsUi,
            LocalIsOnline provides online,
            LocalOpenDownloads provides onOpenDownloads,
            LocalRetryNetwork provides onRetryNetwork,
        ) {
        if (uiState.isBootstrapping) {
            SlateLoadingState(message = "Starting…")
        } else if (uiState.startLocked) {
            ProfilesScreen(
                profiles = allProfiles,
                activeProfile = activeProfile,
                onSelectProfile = viewModel::requestSwitchProfile,
                pickOnly = true,
                isTopMostModal = uiState.pinPrompt == null,
                modifier = if (uiState.pinPrompt == null) Modifier.trapFocus() else Modifier,
            )
        } else {
            // Main content anchored cleanly after the 72dp collapsed rail
            CompositionLocalProvider(
                LocalFocusMemory provides shellFocus,
                LocalRailFocusRequester provides railFocusRequester,
                LocalPaneInset provides SlateSize.railCollapsed,
            ) { Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = SlateSize.railCollapsed)
                    .onFocusChanged { contentFocused = it.hasFocus }
                    .focusRequester(contentFocusRequester)
                    .focusGroup(),
            ) {
                // Sections hold rows in composition; rebuild them when the profile changes so
                // nothing loaded for another profile stays on screen.
                key(activeProfile?.id) {
                    when (uiState.activeDestination) {
                        NavDestination.SEARCH -> SearchScreen(
                            repository = repository,
                            onOpenDetail = viewModel::openDetail,
                            onPlayLive = viewModel::playLive,
                            covered = activeDetailKey != null || activePlayback != null,
                        )

                        NavDestination.HOME -> {
                            val isHomeReturnTarget = !uiState.isBootstrapping &&
                                activePlayback == null &&
                                activeDetailKey == null &&
                                !uiState.showQrSetup &&
                                !uiState.showProfiles &&
                                !premiumOpen &&
                                uiState.kidsLiveEditor == null &&
                                uiState.pinPrompt == null
                            HomeScreen(
                                repository = repository,
                                syncProgress = syncProgress,
                                refreshNonce = uiState.refreshNonce,
                                onOpenDetail = viewModel::openDetail,
                                onPlayVod = onPlayVod,
                                onPlayLive = viewModel::playLive,
                                onOpenQrSetup = viewModel::openQrSetup,
                                onManagePlaylists = {
                                    shellFocus.clear()
                                    viewModel.selectDestination(NavDestination.SETTINGS)
                                },
                                lastPlayedKey = uiState.lastPlayedKey,
                                isReturnTarget = isHomeReturnTarget,
                                onConsumeLastPlayedKey = viewModel::clearLastPlayedKey,
                            )
                        }

                        NavDestination.LIVE_TV -> LiveTvScreen(
                            repository = repository,
                            syncProgress = syncProgress,
                            refreshNonce = uiState.refreshNonce,
                            onPlayLive = safePlayLive,
                            onOpenVod = viewModel::openDetail,
                            onChannelsUpdated = viewModel::updateCachedLiveChannels,
                            onPlayRequest = viewModel::playRequest,
                            onManageKidsChannels = activeProfile
                                ?.takeIf { it.isKids && KidsLiveGate.resolve(it, it, allProfiles) != KidsLiveGate.Blocked }
                                ?.let { kid -> { viewModel.requestEditKidsLive(kid) } },
                            dvr = dvr,
                            canRecordDvr = canRecordDvr,
                            onRequireDvrPremium = {
                                if (canOfferPremium) {
                                    viewModel.openPremium(PremiumFeature.DVR_RECORDING)
                                } else {
                                    viewModel.showBanner("Recording requires Slate Premium.")
                                }
                            },
                            onShowBanner = viewModel::showBanner,
                        )

                        NavDestination.MOVIES -> CatalogSectionScreen(
                            mediaType = MediaType.MOVIE,
                            repository = repository,
                            syncProgress = syncProgress,
                            refreshNonce = uiState.refreshNonce,
                            onOpenDetail = viewModel::openDetail,
                            onPlayVod = onPlayVod,
                            onPlayLive = viewModel::playLive,
                        )

                        NavDestination.SERIES -> CatalogSectionScreen(
                            mediaType = MediaType.SERIES,
                            repository = repository,
                            syncProgress = syncProgress,
                            refreshNonce = uiState.refreshNonce,
                            onOpenDetail = viewModel::openDetail,
                            onPlayVod = onPlayVod,
                            onPlayLive = viewModel::playLive,
                        )

                        NavDestination.LIBRARY -> LibraryScreen(
                            repository = repository,
                            syncProgress = syncProgress,
                            refreshNonce = uiState.refreshNonce,
                            onOpenDetail = viewModel::openDetail,
                            onPlayVod = onPlayVod,
                            onPlayLive = viewModel::playFavorite,
                            dvr = dvr,
                            downloads = downloads,
                            canRecord = canRecordDvr,
                            canOfferUpgrade = canOfferPremium,
                            onUpgrade = { viewModel.openPremium(PremiumFeature.DVR_RECORDING) },
                            onOpenGuide = {
                                shellFocus.clear()
                                viewModel.selectDestination(NavDestination.LIVE_TV)
                            },
                            onOpenRecordingSettings = {
                                openSettingsRecording = true
                                shellFocus.clear()
                                viewModel.selectDestination(NavDestination.SETTINGS)
                            },
                            onPlayRequest = viewModel::playRequest,
                            lastPlayedKey = uiState.lastPlayedKey,
                            isReturnTarget = activePlayback == null &&
                                activeDetailKey == null &&
                                !uiState.showQrSetup &&
                                !uiState.showProfiles &&
                                !premiumOpen &&
                                uiState.kidsLiveEditor == null &&
                                uiState.pinPrompt == null,
                            onConsumeLastPlayedKey = viewModel::clearLastPlayedKey,
                            openOfflineInitially = uiState.openLibraryOffline,
                            onConsumedOpenOffline = viewModel::consumeOpenLibraryOffline,
                        )

                        NavDestination.SETTINGS -> SettingsScreen(
                            repository = repository,
                            activePlaylist = activePlaylist,
                            allPlaylists = allPlaylists,
                            playbackSettings = playbackSettings,
                            syncProgress = syncProgress,
                            activeProfile = activeProfile,
                            setupUrl = setupUrl,
                            onOpenQrSetup = {
                                qrSetupFromBackup = false
                                qrSetupFromSmb = false
                                viewModel.openQrSetup()
                            },
                            onOpenBackupQrSetup = {
                                qrSetupFromBackup = true
                                qrSetupFromSmb = false
                                viewModel.openQrSetup()
                            },
                            onOpenSmbQrSetup = {
                                qrSetupFromBackup = false
                                qrSetupFromSmb = true
                                viewModel.openQrSetup()
                            },
                            onOpenProfiles = viewModel::openProfiles,
                            onLoadDevPlaylist = viewModel::loadDevEnvPlaylist,
                            onChannelGroupsChanged = viewModel::forgetChannelOrder,
                            account = account,
                            dvr = dvr,
                            canOfferPremium = canOfferPremium,
                            onOpenPremium = viewModel::openPremium,
                            suppressLinkingOverlay = premiumOpen,
                            updateChecker = updateChecker,
                            openAboutInitially = openSettingsAbout,
                            onConsumedOpenAbout = { openSettingsAbout = false },
                            downloads = downloads,
                            openRecordingInitially = openSettingsRecording,
                            onConsumedOpenRecording = { openSettingsRecording = false },
                        )
                    }
                }
            } }

            // Slim 72dp rail expanding to 216dp modal overlay when focused
            val hasUpdate = updateChecker?.available?.collectAsState()?.value != null
            SlateSidebarOverlay(
                activeDestination = uiState.activeDestination,
                onSelectDestination = { dest ->
                    if (dest == uiState.activeDestination && !uiState.showProfiles) {
                        moveFocusToContent()
                    } else {
                        shellFocus.clear()
                        viewModel.selectDestination(dest)
                    }
                },
                onMoveFocusToContent = moveFocusToContent,
                hasUpdate = hasUpdate,
                onOpenUpdate = {
                    openSettingsAbout = true
                    shellFocus.clear()
                    viewModel.selectDestination(NavDestination.SETTINGS)
                },
                showGetPremium = canOfferPremium,
                onOpenPremium = { viewModel.openPremium(PremiumFeature.GENERAL) },
                isRecordingActive = hasActiveDvrRecording,
                railFocusRequester = railFocusRequester,
                activeProfile = activeProfile,
                isProfilesActive = uiState.showProfiles,
                onOpenProfiles = viewModel::openProfiles,
                modifier = Modifier
                    .onFocusChanged { railFocused = it.hasFocus }
                    .onPreviewKeyEvent {
                        railUsed = true
                        false
                    },
            )

            // Full-bleed Title Detail view (sits cleanly over main shell when open)
            if (activeDetailKey != null) {
                CompositionLocalProvider(LocalFocusMemory provides detailFocus) {
                    val trapped = if (
                        activePlayback == null &&
                        !uiState.showProfiles &&
                        !premiumOpen &&
                        uiState.kidsLiveEditor == null &&
                        !uiState.showQrSetup &&
                        uiState.pinPrompt == null &&
                        !cardMenu.isShowing
                    ) {
                        Modifier.trapFocus()
                    } else {
                        Modifier
                    }
                    val openFromDetail: (String) -> Unit = { key ->
                        restoreRelatedKey = null
                        viewModel.openDetail(key)
                    }
                    val personId = PersonKey.personId(activeDetailKey)
                    if (personId != null) {
                        PersonScreen(
                            personId = personId,
                            repository = repository,
                            refreshNonce = uiState.refreshNonce,
                            onBack = popDetail,
                            onOpenTitle = openFromDetail,
                            restoreKey = restoreRelatedKey,
                            modifier = trapped,
                        )
                    } else {
                        DetailScreen(
                            itemKey = activeDetailKey,
                            repository = repository,
                            refreshNonce = uiState.refreshNonce,
                            onBack = popDetail,
                            restoreRelatedKey = restoreRelatedKey,
                            onStartOver = { key, sourceIndex -> viewModel.playVodFromBeginning(key, sourceIndex) },
                            onPlayItem = { key, sourceIndex, episode ->
                                viewModel.playVod(key, sourceIndex, episode)
                            },
                            onSavedChanged = viewModel::onSavedChanged,
                            onOpenRelated = openFromDetail,
                            modifier = trapped,
                        )
                    }
                }
            }

            CardMenuHost(
                controller = cardMenu,
                repository = repository,
                focusMemory = if (activeDetailKey != null) detailFocus else shellFocus,
                onOpen = viewModel::openDetail,
                onPlay = onPlayVod,
                onChanged = viewModel::onActivityChanged,
            )

            // Household Profiles & Kids Mode switcher overlay
            if (uiState.showProfiles) {
                val profilesTopMost = activePlayback == null &&
                    !uiState.showQrSetup &&
                    !premiumOpen &&
                    uiState.kidsLiveEditor == null &&
                    uiState.pinPrompt == null
                ProfilesScreen(
                    profiles = allProfiles,
                    activeProfile = activeProfile,
                    onSelectProfile = viewModel::requestSwitchProfile,
                    onCreateProfile = viewModel::createProfile,
                    onDeleteProfile = viewModel::deleteProfile,
                    onUpdateProfilePin = viewModel::updateProfilePin,
                    onRenameProfile = viewModel::renameProfile,
                    onChangeProfileLook = viewModel::setProfileLook,
                    onEditKidsLive = viewModel::requestEditKidsLive,
                    isTopMostModal = profilesTopMost,
                    onBack = viewModel::closeProfiles,
                    modifier = if (profilesTopMost) Modifier.trapFocus() else Modifier,
                )
            }

            // Parent editor for a Kids profile's Live TV allowlist (opened only through the PIN gate)
            val kidsLiveEditor = uiState.kidsLiveEditor
            if (kidsLiveEditor != null) {
                val editorTopMost = activePlayback == null && uiState.pinPrompt == null
                BackHandler(enabled = editorTopMost) { viewModel.closeKidsLiveEditor() }
                KidsLiveEditorScreen(
                    profile = kidsLiveEditor,
                    repository = repository,
                    onDone = viewModel::closeKidsLiveEditor,
                    modifier = if (editorTopMost) Modifier.trapFocus() else Modifier,
                )
            }

            // Local Wi-Fi QR Setup screen
            if (uiState.showQrSetup && !premiumOpen && account != null && linking != LinkingState.Idle) {
                Box(Modifier.fillMaxSize().background(colors.canvas).padding(start = SlateSize.railCollapsed)) {
                    LinkingScreen(account, tvName(LocalContext.current))
                }
            } else if (uiState.showQrSetup) {
                val signedOut = account?.account?.collectAsState()?.value is AccountState.SignedOut
                val context = LocalContext.current
                QrSetupOverlay(
                    setupUrl = setupUrl,
                    syncProgress = syncProgress,
                    canDismiss = activePlaylist != null,
                    onDismiss = {
                        qrSetupFromBackup = false
                        qrSetupFromSmb = false
                        viewModel.closeQrSetup()
                    },
                    onLoadDevPlaylist = viewModel::loadDevEnvPlaylist,
                    isBackupMode = qrSetupFromBackup,
                    isSmbMode = qrSetupFromSmb,
                    onLinkAccount = if (signedOut && plan?.premiumAvailable == true && !qrSetupFromBackup && !qrSetupFromSmb && activePlaylist == null) {
                        { account?.startLinking(tvName(context)) }
                    } else {
                        null
                    },
                    modifier = if (activePlayback == null && uiState.pinPrompt == null && !premiumOpen) {
                        Modifier.trapFocus()
                    } else {
                        Modifier
                    },
                )
            }

            // Full-screen Slate Premium buy + phone QR checkout overlay
            val premiumFeature = uiState.premiumFeature
            if (premiumFeature != null && account != null) {
                PremiumScreen(
                    feature = premiumFeature,
                    account = account,
                    billingProvider = billingProvider,
                    onClose = viewModel::closePremium,
                )
            }
        }

        } }

        // 10-foot D-pad PIN overlay for Kids-mode exit / locked profiles / Settings lock
        val pinPrompt = uiState.pinPrompt
        val pinResetFor = uiState.pinResetFor
        if (pinResetFor != null) {
            BackHandler { viewModel.closePinReset() }
            QrSetupOverlay(
                setupUrl = setupUrl,
                syncProgress = syncProgress,
                canDismiss = true,
                onDismiss = viewModel::closePinReset,
                onLoadDevPlaylist = {},
                resetPinOf = pinResetFor.name,
                modifier = Modifier.trapFocus(),
            )
        } else if (pinPrompt != null) {
            PinDialog(
                title = pinPrompt.title,
                subtitle = pinPrompt.subtitle,
                errorMessage = uiState.pinErrorMessage,
                errorNonce = uiState.pinErrorNonce,
                onSubmitPin = viewModel::submitPinPrompt,
                lockRemainingMs = { repository.pinLockRemainingMs(pinPrompt.verifyProfileId) },
                onDismiss = viewModel::dismissPinPrompt,
                onForgot = if (allPlaylists.isEmpty()) null else viewModel::requestPinReset,
                modifier = if (activePlayback == null) Modifier.trapFocus() else Modifier,
            )
        }

        // Never over playback
        if (account != null && activePlayback == null && uiState.pinPrompt == null && !uiState.startLocked && !premiumOpen) {
            LimitPromptPanel(
                account = account,
                canOfferPremium = canOfferPremium,
                onGetPremium = viewModel::openPremium,
            )
        }

        pendingTuneConflict?.let { (targetChannelKey, activeRec) ->
            if (activePlayback == null) {
                RecordingConflictPanel(
                    activeRecording = activeRec,
                    onWatchRecording = {
                        pendingTuneConflict = null
                        dvr?.buildPlaybackRequest(activeRec)?.let(viewModel::playRequest)
                    },
                    onStopAndTune = {
                        pendingTuneConflict = null
                        dvr?.stopRecording(activeRec.id)
                        viewModel.playLive(targetChannelKey)
                    },
                    onTuneAnyway = {
                        pendingTuneConflict = null
                        viewModel.playLive(targetChannelKey)
                    },
                    onDismiss = { pendingTuneConflict = null },
                )
            }
        }

        // Player sits above the shell, which stays composed so scroll and focus survive playback
        if (activePlayback != null) {
            val activeChannelKey = activePlayback.liveChannel?.channelKey
            val recordingThisChannel = activeChannelKey != null &&
                dvrRecordings.any { it.isRecording && it.channelKey == activeChannelKey }
            PlayerScreen(
                request = activePlayback,
                playerManager = playerManager,
                repository = repository,
                onExit = {
                    viewModel.exitPlayback()
                    appUiScope.launch { downloads?.sweepWatched() }
                },
                onSaveProgress = { posMs, durMs ->
                    downloads?.noteProgress(activePlayback.itemKey, activePlayback.episodeId, posMs, durMs)
                    val dvrId = DvrRepository.recordingIdFromItemKey(activePlayback.itemKey)
                    if (dvrId != null && dvr != null) {
                        appUiScope.launch { dvr.updatePlaybackProgress(dvrId, posMs, durMs) }
                    } else {
                        viewModel.savePlaybackProgress(posMs, durMs)
                    }
                },
                onPlayNextEpisode = { nextEpisode ->
                    viewModel.playNextEpisode(nextEpisode)
                    appUiScope.launch { downloads?.sweepWatched() }
                },
                onZapChannel = { delta -> viewModel.zapLiveChannel(delta) },
                channelList = viewModel.channelList,
                onChannelList = viewModel::updateCachedLiveChannels,
                onLiveWatchObserved = { channelKey, quality ->
                    viewModel.recordLiveWatchObserved(channelKey, quality)
                },
                onPlayLive = { channelKey -> viewModel.playLive(channelKey) },
                onPlayRequest = { request -> viewModel.playRequest(request) },
                onFavoriteChanged = viewModel::onFavoriteChanged,
                onWatchFromBeginningVod = { vodItemKey -> viewModel.playVodFromBeginning(vodItemKey) },
                isRecordingChannel = recordingThisChannel,
                onToggleRecord = if (dvr != null && activeProfile?.isKids != true) {
                    { ch, prog ->
                        val existing = dvr.activeRecordingForChannel(ch.channelKey)
                        if (existing != null) {
                            dvr.stopRecording(existing.id)
                            viewModel.showBanner("Stopped recording ${ch.channelName}")
                        } else if (!canRecordDvr) {
                            viewModel.exitPlayback()
                            if (canOfferPremium) {
                                viewModel.openPremium(PremiumFeature.DVR_RECORDING)
                            } else {
                                viewModel.showBanner("Recording requires Slate Premium.")
                            }
                        } else {
                            appUiScope.launch {
                                val endMs = prog?.endMs ?: (System.currentTimeMillis() + 2 * 60 * 60_000L)
                                dvr.startInstantRecording(
                                    channel = ch,
                                    title = prog?.title?.ifBlank { ch.channelName } ?: ch.nowTitle.ifBlank { ch.channelName },
                                    description = prog?.description.orEmpty(),
                                    endAtMs = endMs,
                                )
                                viewModel.showBanner("Recording ${ch.channelName}")
                            }
                        }
                    }
                } else {
                    null
                },
                isKidsProfile = activeProfile?.isKids == true,
                onLiveChannelDead = { channelKey -> viewModel.markLiveChannelDead(channelKey) },
                modifier = Modifier.trapFocus(),
            )
        }

        // Transient status banner (pinned top-center on Profiles so it never overlaps the bottom action bar)
        val banner = uiState.bannerMessage
        if (!banner.isNullOrBlank()) {
            val bannerModifier = if (uiState.showProfiles) {
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = SlateSpace.s28)
            } else {
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = SlateSpace.s28)
            }
            // Opaque enough to read over anything. Never white: white means focus.
            Text(
                text = banner,
                style = SlateTheme.typography.bodySynopsis,
                color = colors.inkPrimary,
                modifier = bannerModifier
                    .background(colors.rail, SlateShapes.md)
                    .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s8),
            )
        }
    }
}
