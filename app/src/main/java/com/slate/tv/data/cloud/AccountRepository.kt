package com.slate.tv.data.cloud

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Price labels as the server words them; null when that plan is not on sale. */
data class Price(val monthly: String?, val yearly: String?, val lifetime: String?)

data class PlanState(
    val premium: Boolean = false,
    /** 0 for lifetime or free. */
    val premiumUntil: Long = 0,
    /** While false nothing is limited. */
    val limitsEnforced: Boolean = false,
    val premiumAvailable: Boolean = false,
    /** 0 means no limit. */
    val maxPlaylists: Int = 0,
    /** Null until the account has told us. */
    val maxDevices: Int? = null,
    /** Always null in the Play build, as is [accountUrl] and [trialDays]. */
    val price: Price? = null,
    val trialDays: Int? = null,
    val accountUrl: String? = null,
    /** Play build: the server can verify a Google Play purchase. */
    val playBilling: Boolean = false,
)

/** What the server made of a Google Play purchase. */
enum class PlayClaim { GRANTED, PENDING, INACTIVE, IN_USE, FAILED }

sealed interface AccountState {
    /** [removedRemotely]: this TV was unlinked from the account page; local data is all still here. */
    data class SignedOut(val removedRemotely: Boolean = false) : AccountState
    data class Linked(val emailHint: String) : AccountState
}

sealed interface LinkingState {
    data object Idle : LinkingState
    data object Starting : LinkingState
    data class Waiting(
        /** `ABCD-2345`, for typing at [typedUrl]. */
        val code: String,
        /** `123 456`, to compare with the phone. */
        val checkNumber: String,
        val qrContent: String,
        val typedUrl: String,
        val expiresAt: Long,
    ) : LinkingState
    data object Expired : LinkingState
    data class Failed(val message: String) : LinkingState
    data object Linked : LinkingState
}

data class LinkedTv(
    val id: String,
    val name: String,
    val model: String,
    val lastSeen: Long,
    val thisTv: Boolean,
)

data class SyncStatus(
    val phase: Phase = Phase.OFF,
    val lastSyncMs: Long = 0,
    val error: String? = null,
) {
    enum class Phase {
        /** Not linked. */
        OFF,
        IDLE,
        SYNCING,
        /** Linked on a plan without sync. */
        PAUSED,
    }
}

sealed interface LimitPrompt {
    /** "Slate is set up on another device": offer Use it on this TV and Get Premium. */
    data class ActiveElsewhere(val playlistIds: List<Long>, val since: Long) : LimitPrompt
    data class PlaylistLimit(val max: Int) : LimitPrompt
}

/** Everything the UI needs about the account. Nothing here blocks on the network unless it suspends. */
interface AccountRepository {
    val plan: StateFlow<PlanState>
    val account: StateFlow<AccountState>
    val linking: StateFlow<LinkingState>
    val devices: StateFlow<List<LinkedTv>>
    val syncStatus: StateFlow<SyncStatus>
    val limitPrompt: StateFlow<LimitPrompt?>

    fun startLinking(deviceName: String, afterLinkPlan: String? = null)
    fun cancelLinking()
    /** QR content that hands this household's key to a new TV's phone page; null when not linked. */
    fun addAnotherTvUrl(): String?
    /** Re-reads the plan and the TV list (for the account screen). */
    suspend fun refresh()
    /** Polls `/v1/me` while waiting for a phone checkout to finish, returning once Premium is active. */
    suspend fun pollForPremium(intervalMs: Long = 4_000L)
    suspend fun syncNow()
    suspend fun rename(name: String): Boolean
    suspend fun unlink()

    fun onForeground()
    fun setPlaybackActive(active: Boolean)

    /** "Use it on this TV" on [LimitPrompt.ActiveElsewhere]. */
    suspend fun useOnThisTv()
    fun dismissLimitPrompt()
    /** False (and sets [limitPrompt]) when the plan's playlist limit is reached. */
    suspend fun canAddPlaylist(): Boolean

    /** The linked account's id, which Google Play is given with a purchase. */
    fun accountId(): String? = null
    suspend fun claimPlayPurchase(productId: String, token: String): PlayClaim = PlayClaim.FAILED
}

/** Static account for previews and UI tests; set the flows to the state you want to see. */
class FakeAccountRepository(
    override val plan: MutableStateFlow<PlanState> = MutableStateFlow(PlanState()),
    override val account: MutableStateFlow<AccountState> = MutableStateFlow(AccountState.SignedOut()),
    override val linking: MutableStateFlow<LinkingState> = MutableStateFlow(LinkingState.Idle),
    override val devices: MutableStateFlow<List<LinkedTv>> = MutableStateFlow(emptyList()),
    override val syncStatus: MutableStateFlow<SyncStatus> = MutableStateFlow(SyncStatus()),
    override val limitPrompt: MutableStateFlow<LimitPrompt?> = MutableStateFlow(null),
) : AccountRepository {
    override fun startLinking(deviceName: String, afterLinkPlan: String?) {
        val upgradeSuffix = if (!afterLinkPlan.isNullOrBlank()) "&next=upgrade&plan=$afterLinkPlan" else ""
        linking.value = LinkingState.Waiting(
            "ABCD-2345",
            "123 456",
            "https://account.getslate.fyi/link#c=ABCD2345$upgradeSuffix",
            "account.getslate.fyi/link",
            System.currentTimeMillis() + 15 * 60_000,
        )
    }

    override fun cancelLinking() {
        linking.value = LinkingState.Idle
    }

    override fun addAnotherTvUrl(): String? = "https://account.getslate.fyi/link#h=preview"
    override suspend fun refresh() = Unit
    override suspend fun pollForPremium(intervalMs: Long) = Unit
    override suspend fun syncNow() = Unit
    override suspend fun rename(name: String) = true
    override suspend fun unlink() {
        account.value = AccountState.SignedOut()
    }

    override fun onForeground() = Unit
    override fun setPlaybackActive(active: Boolean) = Unit
    override suspend fun useOnThisTv() = dismissLimitPrompt()
    override fun dismissLimitPrompt() {
        limitPrompt.value = null
    }

    override suspend fun canAddPlaylist() = true
}
