package com.slate.tv.ui.touch

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slate.tv.data.cloud.AccountRepository
import com.slate.tv.data.cloud.BillingProvider
import com.slate.tv.data.cloud.PremiumFeature
import com.slate.tv.data.cloud.PlanState
import com.slate.tv.data.download.DownloadRepository
import com.slate.tv.data.dvr.DvrRepository
import com.slate.tv.data.update.UpdateChecker
import com.slate.tv.domain.NavDestination
import com.slate.tv.domain.SlateRepositoryContract
import com.slate.tv.player.SlatePlayerManager
import com.slate.tv.ui.SlateViewModel
import com.slate.tv.ui.TuneConflict
import com.slate.tv.ui.tuneLive

/** What the setup screen was opened for. */
enum class SetupPurpose { PLAYLIST, BACKUP, SMB }

/** A part of Settings another screen asks to land on. */
enum class SettingsSection { RECORDING, ABOUT }

/**
 * What every touch screen is given: the same view model and repositories the TV shell has, the plan as it
 * stands, and the few things a screen asks the shell to do. Screens collect their own state from
 * [viewModel] (uiState, activeProfile, syncProgress and so on).
 */
@Stable
class TouchEnv(
    val viewModel: SlateViewModel,
    val repository: SlateRepositoryContract,
    val playerManager: SlatePlayerManager,
    val account: AccountRepository?,
    val billingProvider: BillingProvider,
    /** Null in builds that don't record. */
    val dvr: DvrRepository?,
    /** Null in builds that don't save streams. Screens read marks and actions from LocalDownloads. */
    val downloads: DownloadRepository?,
    val updateChecker: UpdateChecker?,
) {
    /** The address of this device's setup page on the local network. */
    var setupUrl by mutableStateOf("")
    var plan by mutableStateOf<PlanState?>(null)
    var canOfferPremium by mutableStateOf(false)
    var canRecordDvr by mutableStateOf(false)

    var setupPurpose by mutableStateOf(SetupPurpose.PLAYLIST)
        private set
    var settingsSection by mutableStateOf<SettingsSection?>(null)
        private set
    internal var tuneConflict by mutableStateOf<TuneConflict?>(null)

    fun openSetup(purpose: SetupPurpose = SetupPurpose.PLAYLIST) {
        setupPurpose = purpose
        viewModel.openQrSetup()
    }

    fun closeSetup() {
        setupPurpose = SetupPurpose.PLAYLIST
        viewModel.closeQrSetup()
    }

    fun openSettings(section: SettingsSection? = null) {
        settingsSection = section
        viewModel.closeProfiles()
        viewModel.selectDestination(NavDestination.SETTINGS)
    }

    fun consumeSettingsSection() {
        settingsSection = null
    }

    /** Plays a channel, asking first when a recording holds the source's last connection. */
    fun playLive(channelKey: String) = tuneLive(channelKey, dvr, viewModel) { tuneConflict = it }

    /** Opens the offer for [feature], or says why not where Premium can't be offered. */
    fun requirePremium(feature: PremiumFeature, otherwise: String) {
        if (canOfferPremium) viewModel.openPremium(feature) else viewModel.showBanner(otherwise)
    }

    /** Goes to Library > Offline; null in builds without saving or recording. */
    val openDownloads: (() -> Unit)? =
        if (downloads != null || dvr != null) ({ viewModel.openDownloads() }) else null
}
