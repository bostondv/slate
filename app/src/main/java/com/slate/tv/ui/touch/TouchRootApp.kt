package com.slate.tv.ui.touch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.BillingProvider
import com.slate.tv.data.cloud.LinkingState
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.update.UpdateChecker
import com.slate.tv.domain.MediaType
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.PersonKey
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.ui.RootEffects
import com.slate.tv.ui.SlateViewModel
import com.slate.tv.ui.TuneConflictHost
import com.slate.tv.ui.canRecord
import com.slate.tv.ui.components.CardMenuController
import com.slate.tv.ui.components.CardMenuHost
import com.slate.tv.ui.components.FocusMemory
import com.slate.tv.ui.components.LocalCardMenu
import com.slate.tv.ui.components.LocalDownloads
import com.slate.tv.ui.components.LocalIsOnline
import com.slate.tv.ui.components.LocalOpenDownloads
import com.slate.tv.ui.components.LocalRetryNetwork
import com.slate.tv.ui.components.QrSetupOverlay
import com.slate.tv.ui.playerActions
import com.slate.tv.ui.rememberDownloadsUi
import com.slate.tv.ui.screens.KidsLiveEditorScreen
import com.slate.tv.ui.screens.LimitPromptPanel
import com.slate.tv.ui.screens.PinDialog
import com.slate.tv.ui.theme.SlateShapes
import com.slate.tv.ui.theme.SlateSpace
import com.slate.tv.ui.theme.SlateTheme
import kotlinx.coroutines.flow.StateFlow

/**
 * The app on a phone or tablet: the TV shell's view model, repositories and overlays, in touch layouts.
 *
 * Layers, bottom up: the shell (a destination, with Detail or a person over it), then profiles, the kids
 * channel editor, setup, Premium, the PIN, prompts, the player and the banner. Full-screen layers own their
 * insets. A layer declares its Back handler before its screen, so the screen's own handlers come first.
 */
@Composable
fun TouchRootApp(
    viewModel: SlateViewModel,
    repository: SlateRepositoryContract,
    playerManager: SlatePlayerManager,
    setupUrl: String,
    account: AccountRepository,
    billingProvider: BillingProvider,
    dvr: DvrRepository?,
    updateChecker: UpdateChecker?,
    downloads: DownloadRepository?,
    isOnline: StateFlow<Boolean>,
    onRetryNetwork: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SlateTheme.colors
    val online by isOnline.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val playbackSettings by viewModel.playbackSettings.collectAsState()
    val activePlaylist by viewModel.activePlaylist.collectAsState()
    val allPlaylists by viewModel.allPlaylists.collectAsState()
    val activeProfile by viewModel.activeProfile.collectAsState()
    val allProfiles by viewModel.allProfiles.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    val linking by account.linking.collectAsState()
    val plan by account.plan.collectAsState()
    val limitPrompt by account.limitPrompt.collectAsState()
    val recordings = dvr?.recordings?.collectAsState()?.value.orEmpty()
    // A store's plans arrive after the first frame
    billingProvider.changes.collectAsState().value
    val isKids = activeProfile?.isKids == true

    val env = remember(viewModel) {
        TouchEnv(viewModel, repository, playerManager, account, billingProvider, dvr, downloads, updateChecker)
    }
    env.setupUrl = setupUrl
    env.plan = plan
    env.canOfferPremium = billingProvider.canOfferUpgrade(plan, isKids = isKids)
    env.canRecordDvr = canRecord(isKids, plan)

    RootEffects(viewModel, playerManager, playbackSettings, uiState.bannerMessage)
    TouchLibraryPermissions(dvr, downloads, viewModel::showBanner)
    LaunchedEffect(uiState.showQrSetup) {
        // Joining from first-run setup ends when the account's playlist arrives
        if (!uiState.showQrSetup && account.linking.value == LinkingState.Linked) account.cancelLinking()
    }

    val appScope = rememberCoroutineScope()
    val downloadsUi = rememberDownloadsUi(downloads, plan, isKids, env.canOfferPremium, viewModel, appScope)

    val cardMenu = remember { CardMenuController() }
    // The card menu puts focus back where it was; touch has none to remember
    val noFocus = remember { FocusMemory() }
    val playback = uiState.activePlayback
    val destination = uiState.activeDestination
    val detailKey = uiState.detailStack.lastOrNull()
    // A menu belongs to the screen it was opened on
    LaunchedEffect(destination, activeProfile?.id, playback == null) { cardMenu.close() }

    var origin by rememberSaveable { mutableStateOf(NavDestination.HOME) }
    LaunchedEffect(destination) {
        if (destination != NavDestination.SEARCH && destination != NavDestination.SETTINGS) origin = destination
    }

    CompositionLocalProvider(
        LocalIndication provides TouchPressIndication,
        LocalCardMenu provides cardMenu,
        LocalDownloads provides downloadsUi,
        LocalIsOnline provides online,
        LocalOpenDownloads provides env.openDownloads,
        LocalRetryNetwork provides onRetryNetwork,
    ) {
        Box(modifier.fillMaxSize().background(colors.canvas)) {
            if (uiState.isBootstrapping) {
                TouchLoading()
            } else if (uiState.startLocked) {
                TouchProfilesScreen(env, pickOnly = true, onBack = {})
            } else {
                Shell(env, destination, detailKey, origin, activeProfile?.id)

                CardMenuHost(
                    controller = cardMenu,
                    repository = repository,
                    focusMemory = noFocus,
                    onOpen = viewModel::openDetail,
                    onPlay = { viewModel.playVod(it) },
                    onChanged = viewModel::onActivityChanged,
                    menu = { title, actions, onDismiss -> TouchMenuSheet(title, actions, onDismiss) },
                )

                if (uiState.showProfiles) {
                    TouchLayer {
                        BackHandler { viewModel.closeProfiles() }
                        TouchProfilesScreen(env, pickOnly = false, onBack = viewModel::closeProfiles)
                    }
                }

                uiState.kidsLiveEditor?.let { kid ->
                    TouchLayer {
                        BackHandler { viewModel.closeKidsLiveEditor() }
                        KidsLiveEditorScreen(
                            profile = kid,
                            repository = repository,
                            onDone = viewModel::closeKidsLiveEditor,
                            modifier = Modifier.safeDrawingPadding(),
                        )
                    }
                }

                if (uiState.showQrSetup) {
                    TouchLayer {
                        // Without a playlist there is nowhere to go back to, so Back leaves the app
                        BackHandler(enabled = activePlaylist != null) { env.closeSetup() }
                        TouchSetupScreen(env, purpose = env.setupPurpose)
                    }
                }

                uiState.premiumFeature?.let { feature ->
                    TouchLayer {
                        BackHandler { viewModel.closePremium() }
                        TouchPremiumScreen(env, feature = feature, onClose = viewModel::closePremium)
                    }
                }
            }

            val pinPrompt = uiState.pinPrompt
            val pinResetFor = uiState.pinResetFor
            if (pinResetFor != null) {
                TouchLayer {
                    BackHandler { viewModel.closePinReset() }
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        QrSetupOverlay(
                            setupUrl = setupUrl,
                            syncProgress = syncProgress,
                            canDismiss = true,
                            onDismiss = viewModel::closePinReset,
                            onLoadDevPlaylist = {},
                            resetPinOf = pinResetFor.name,
                        )
                    }
                }
            } else if (pinPrompt != null) {
                TouchLayer {
                    BackHandler { viewModel.dismissPinPrompt() }
                    PinDialog(
                        title = pinPrompt.title,
                        subtitle = pinPrompt.subtitle,
                        errorMessage = uiState.pinErrorMessage,
                        errorNonce = uiState.pinErrorNonce,
                        onSubmitPin = viewModel::submitPinPrompt,
                        lockRemainingMs = { repository.pinLockRemainingMs(pinPrompt.verifyProfileId) },
                        onDismiss = viewModel::dismissPinPrompt,
                        onForgot = if (allPlaylists.isEmpty()) null else viewModel::requestPinReset,
                        modifier = Modifier.safeDrawingPadding(),
                    )
                }
            }

            // Never over playback
            if (limitPrompt != null && playback == null && pinPrompt == null && !uiState.startLocked && uiState.premiumFeature == null) {
                TouchLayer {
                    LimitPromptPanel(
                        account = account,
                        canOfferPremium = env.canOfferPremium,
                        onGetPremium = viewModel::openPremium,
                    )
                }
            }

            env.tuneConflict?.let { conflict ->
                if (playback == null) {
                    TouchLayer {
                        BackHandler { env.tuneConflict = null }
                        TuneConflictHost(conflict, dvr, viewModel) { env.tuneConflict = null }
                    }
                }
            }

            if (playback != null) {
                val actions = playerActions(
                    request = playback,
                    viewModel = viewModel,
                    dvr = dvr,
                    downloads = downloads,
                    recordings = recordings,
                    isKids = isKids,
                    canRecordDvr = env.canRecordDvr,
                    canOfferPremium = env.canOfferPremium,
                    scope = appScope,
                )
                TouchLayer { TouchPlayerScreen(env, request = playback, actions = actions) }
            }

            val banner = uiState.bannerMessage
            if (!banner.isNullOrBlank()) {
                Text(
                    text = banner,
                    style = TouchType.body,
                    color = colors.inkPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        // Clear of the phone's tabs
                        .padding(bottom = 88.dp, start = SlateSpace.s16, end = SlateSpace.s16)
                        .background(colors.rail, SlateShapes.md)
                        .padding(horizontal = SlateSpace.s14, vertical = SlateSpace.s10),
                )
            }
        }
    }
}

/** A full-screen layer: opaque, and taps do not reach what it covers. */
@Composable
private fun TouchLayer(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(SlateTheme.colors.canvas)
            .pointerInput(Unit) {},
    ) { content() }
}

@Composable
private fun Shell(
    env: TouchEnv,
    destination: NavDestination,
    detailKey: String?,
    origin: NavDestination,
    profileId: Long?,
) {
    val viewModel = env.viewModel
    val uiState by viewModel.uiState.collectAsState()
    val profile by viewModel.activeProfile.collectAsState()
    val hasUpdate = env.updateChecker?.available?.collectAsState()?.value != null
    // Keeps each section's scroll and tab while another is open
    val saved = rememberSaveableStateHolder()
    val covered = uiState.showProfiles || uiState.showQrSetup || uiState.premiumFeature != null ||
        uiState.kidsLiveEditor != null || uiState.activePlayback != null

    // A page that was closed starts at its top the next time
    var openDetails by remember { mutableStateOf(uiState.detailStack) }
    LaunchedEffect(uiState.detailStack) {
        (openDetails - uiState.detailStack.toSet()).forEach { saved.removeState("$profileId-detail-$it") }
        openDetails = uiState.detailStack
    }

    val chrome = if (LocalFormFactor.current == FormFactor.PHONE) {
        TouchChrome(profile, onSearch = { viewModel.selectDestination(NavDestination.SEARCH) }, onProfile = viewModel::openProfiles)
    } else {
        null
    }
    CompositionLocalProvider(LocalTouchChrome provides chrome) {
        TouchShell(
            selected = destination,
            onSelect = viewModel::selectDestination,
            profile = profile,
            onProfile = viewModel::openProfiles,
            onSettings = { env.openSettings(if (hasUpdate) SettingsSection.ABOUT else null) },
            hasUpdate = hasUpdate,
            // A screen reader must not reach what a full-screen layer covers
            modifier = if (covered) Modifier.clearAndSetSemantics {} else Modifier,
        ) {
            Box(if (detailKey != null) Modifier.clearAndSetSemantics {} else Modifier) {
                BackHandler(enabled = touchBackTarget(destination, origin) != null) {
                    touchBackTarget(destination, origin)?.let(viewModel::selectDestination)
                }
                // Rebuilt for another profile, so nothing loaded for one shows to another
                key(profileId, destination) {
                    saved.SaveableStateProvider("$profileId-${destination.name}") {
                        Destination(env, destination, origin)
                    }
                }
            }
            if (detailKey != null) {
                TouchLayer {
                    BackHandler { viewModel.popDetail() }
                    key(detailKey) {
                        // Keeps each page's place while another is opened from it
                        saved.SaveableStateProvider("$profileId-detail-$detailKey") {
                            val personId = PersonKey.personId(detailKey)
                            if (personId != null) {
                                TouchPersonScreen(env, personId = personId, onBack = viewModel::popDetail)
                            } else {
                                TouchDetailScreen(env, itemKey = detailKey, onBack = viewModel::popDetail)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Destination(env: TouchEnv, destination: NavDestination, origin: NavDestination) {
    when (destination) {
        NavDestination.HOME -> TouchHomeScreen(env)
        NavDestination.LIVE_TV -> TouchLiveScreen(env)
        NavDestination.MOVIES -> TouchCatalogScreen(env, mediaType = MediaType.MOVIE)
        NavDestination.SERIES -> TouchCatalogScreen(env, mediaType = MediaType.SERIES)
        NavDestination.LIBRARY -> TouchLibraryScreen(env)
        NavDestination.SEARCH -> TouchSearchScreen(env, onBack = { env.viewModel.selectDestination(origin) })
        NavDestination.SETTINGS -> TouchSettingsScreen(env)
    }
}
