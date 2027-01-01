package com.slate.tv.data.cloud

import com.slate.tv.core.JSONObject
import android.content.SharedPreferences
import androidx.room.InvalidationTracker
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.sync.SyncActions
import com.slate.tv.data.sync.SyncEngine
import com.slate.tv.data.sync.SyncOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class CloudConfig(
    /** `https://account.getslate.fyi` or the staging host. */
    val host: String,
    /** Entitlement signing keys: kid to base64 SPKI. */
    val publicKeys: Map<String, String>,
    /** The Play build shows no prices and no way to buy. */
    val playStore: Boolean,
    val versionName: String,
    val deviceModel: String,
    val androidId: String,
    /** Development builds on the live server: no Free limits, so work never needs Premium. */
    val ignoreLimits: Boolean = false,
)

class DefaultAccountRepository(
    private val config: CloudConfig,
    private val transport: CloudTransport,
    private val secrets: SecretStore,
    private val prefs: SharedPreferences,
    private val database: SlateDatabase,
    actions: SyncActions,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSignOut: suspend () -> Unit = {},
) : AccountRepository {

    private val engine = SyncEngine(database, transport, actions, clock)
    private val accountLock = Mutex()
    private var linkJob: Job? = null
    @Volatile
    private var playbackActive = false
    private val localChanges = Channel<Unit>(Channel.CONFLATED)

    private val _plan = MutableStateFlow(computePlan())
    override val plan = _plan.asStateFlow()
    private val _account = MutableStateFlow(
        if (secrets.get(TOKEN) != null) {
            AccountState.Linked(secrets.get(EMAIL).orEmpty())
        } else {
            AccountState.SignedOut(prefs.getBoolean(REMOVED, false))
        },
    )
    override val account = _account.asStateFlow()
    private val _linking = MutableStateFlow<LinkingState>(LinkingState.Idle)
    override val linking = _linking.asStateFlow()
    private val _devices = MutableStateFlow<List<LinkedTv>>(emptyList())
    override val devices = _devices.asStateFlow()
    private val _syncStatus = MutableStateFlow(
        SyncStatus(if (secrets.get(TOKEN) != null) SyncStatus.Phase.IDLE else SyncStatus.Phase.OFF),
    )
    override val syncStatus = _syncStatus.asStateFlow()
    private val _limitPrompt = MutableStateFlow<LimitPrompt?>(null)
    override val limitPrompt = _limitPrompt.asStateFlow()

    /** Watches the database and sends changes shortly after they settle. Call once. */
    fun start(quietMs: Long = 15_000, maxWaitMs: Long = 120_000) {
        val observer = object : InvalidationTracker.Observer(
            arrayOf(
                "playlists", "profiles", "watch_history", "saved_items", "title_votes", "channel_prefs", "kids_live_allow",
                "custom_groups", "custom_group_channels", "taste_picks",
            ),
        ) {
            override fun onInvalidated(tables: Set<String>) = noteLocalChange()
        }
        scope.launch { database.invalidationTracker.addObserver(observer) }
        scope.launch {
            for (change in localChanges) {
                val deadline = clock() + maxWaitMs
                while (clock() < deadline && withTimeoutOrNull(quietMs) { localChanges.receive() } != null) Unit
                if (secrets.get(TOKEN) == null) continue
                // Capturing dates the change now, whether or not the push gets through
                if (quietly { engine.capture() } == true) syncNow()
            }
        }
    }

    /** For changes Room cannot see (settings). */
    fun noteLocalChange() {
        localChanges.trySend(Unit)
    }

    override fun onForeground() {
        scope.launch {
            refreshConfig()
            if (secrets.get(TOKEN) != null) {
                // Someone who has just paid should not wait a day to see it
                if (!_plan.value.premium || clock() - prefs.getLong(ME_AT, 0) > DAY_MS) refreshAccount()
                syncNow()
            }
            _plan.value = computePlan()
            checkFreeTier()
        }
    }

    override fun setPlaybackActive(active: Boolean) {
        playbackActive = active
    }

    override suspend fun refresh() {
        refreshConfig(force = true)
        refreshAccount()
        secrets.get(TOKEN)?.let { _syncStatus.value = _syncStatus.value.copy(lastSyncMs = engine.lastSyncMs()) }
    }

    override suspend fun pollForPremium(intervalMs: Long) {
        val step = intervalMs.coerceAtLeast(10L)
        while (!_plan.value.premium) {
            if (secrets.get(TOKEN) != null) {
                refreshAccount()
                if (_plan.value.premium) {
                    syncNow()
                    return
                }
            }
            delay(step)
        }
    }

    // ---- Config and entitlement

    private suspend fun refreshConfig(force: Boolean = false) {
        val age = clock() - prefs.getLong(CONFIG_AT, 0)
        if (!force && age in 0 until CONFIG_TTL_MS) return
        val response = quietly { transport.call("GET", "/v1/config", null, null) } ?: return
        if (!response.ok || !response.body.has("limits_enforced")) return
        prefs.edit().putString(CONFIG, response.body.toString()).putLong(CONFIG_AT, clock()).apply()
        _plan.value = computePlan()
    }

    private fun entitlement(): Entitlement? {
        val token = secrets.get(ENTITLEMENT) ?: return null
        val deviceId = secrets.get(DEVICE_ID) ?: return null
        return Entitlement.verify(token, config.publicKeys, deviceId, clock())
    }

    private fun computePlan(): PlanState {
        val server = runCatching { JSONObject(prefs.getString(CONFIG, "{}")!!) }.getOrDefault(JSONObject())
        val limits = server.optBoolean("limits_enforced", false) && !config.ignoreLimits
        val entitlement = entitlement()
        val price = server.optJSONObject("price")
        fun label(name: String) = price?.let { if (it.isNull(name)) null else it.optString(name).ifBlank { null } }
        val rawTrial = if (server.has("trial_days") && !server.isNull("trial_days")) server.optInt("trial_days", 0) else 0
        return PlanState(
            premium = entitlement?.premium == true,
            premiumUntil = entitlement?.premiumUntil ?: 0,
            limitsEnforced = limits,
            premiumAvailable = server.optBoolean("premium_available", false),
            // Without an account there is no entitlement to read the Free limit from
            maxPlaylists = if (!limits) 0 else entitlement?.maxPlaylists ?: FREE_PLAYLISTS,
            maxDevices = entitlement?.maxDevices,
            price = if (config.playStore || price == null) null else Price(label("monthly"), label("yearly"), label("lifetime")),
            trialDays = if (config.playStore || rawTrial <= 0) null else rawTrial,
            accountUrl = if (config.playStore) null else server.optString("account_url").ifBlank { null },
            playBilling = config.playStore && server.optBoolean("play_billing", false),
        )
    }

    private suspend fun refreshAccount() {
        val token = secrets.get(TOKEN) ?: return
        val response = quietly { transport.call("GET", "/v1/me", token, null) } ?: return
        if (response.status == 401) return clearAccount(removedRemotely = true)
        if (!response.ok) return
        response.body.optString("entitlement").takeIf { it.isNotEmpty() }?.let { secrets.put(ENTITLEMENT, it) }
        val list = response.body.optJSONArray("devices")
        if (list != null) {
            _devices.value = (0 until list.length()).map { list.getJSONObject(it) }.map {
                LinkedTv(
                    id = it.getString("id"),
                    name = it.optString("name"),
                    model = it.optString("model"),
                    lastSeen = it.optLong("last_seen"),
                    thisTv = it.optBoolean("this_device"),
                )
            }
        }
        prefs.edit().putLong(ME_AT, clock()).apply()
        _plan.value = computePlan()
    }

    // ---- Google Play

    override fun accountId(): String? = if (secrets.get(TOKEN) == null) null else entitlement()?.accountId

    override suspend fun claimPlayPurchase(productId: String, token: String): PlayClaim {
        val device = secrets.get(TOKEN) ?: return PlayClaim.FAILED
        val body = JSONObject().put("product_id", productId).put("token", token)
        val response = quietly { transport.call("POST", "/v1/billing/play", device, body) } ?: return PlayClaim.FAILED
        if (response.status == 409) return PlayClaim.IN_USE
        if (!response.ok) return PlayClaim.FAILED
        return when (response.body.optString("status")) {
            "granted" -> PlayClaim.GRANTED.also {
                refreshAccount()
                scope.launch { syncNow() }
            }
            "pending" -> PlayClaim.PENDING
            else -> PlayClaim.INACTIVE
        }
    }

    // ---- Linking

    override fun startLinking(deviceName: String, afterLinkPlan: String?) {
        linkJob?.cancel()
        _linking.value = LinkingState.Starting
        linkJob = scope.launch {
            try {
                link(deviceName, afterLinkPlan)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _linking.value = LinkingState.Failed("Linking did not finish. Check the connection and try again.")
            }
        }
    }

    override fun cancelLinking() {
        linkJob?.cancel()
        _linking.value = LinkingState.Idle
    }

    private val playSuffix get() = if (config.playStore) "&s=play" else ""

    private suspend fun link(deviceName: String, afterLinkPlan: String?) {
        val pair = CloudCrypto.newKeyPair()
        val publicKey = pair.publicPoint
        val started = transport.call(
            "POST",
            "/v1/link/start",
            null,
            JSONObject()
                .put("public_key", CloudCrypto.b64(publicKey))
                .put("device_name", deviceName)
                .put("device_model", config.deviceModel)
                .put("app_version", config.versionName),
        )
        if (!started.ok) {
            _linking.value = LinkingState.Failed("The account service is not available right now. Try again later.")
            return
        }
        val code = started.body.getString("code")
        val pollToken = started.body.getString("poll_token")
        val serverNow = started.serverTimeMs ?: clock()
        val expiresAt = clock() + (started.body.getLong("expires_at") - serverNow)
        val interval = started.body.optLong("interval_ms", 3_000).coerceAtLeast(1_000)
        val number = CloudCrypto.checkNumber(publicKey)
        val normalizedPlan = BillingPlan.fromId(afterLinkPlan)?.id
        val upgradeSuffix = if (!config.playStore && normalizedPlan != null) "&next=upgrade&plan=$normalizedPlan" else ""
        _linking.value = LinkingState.Waiting(
            code = "${code.take(4)}-${code.drop(4)}",
            checkNumber = "${number.take(3)} ${number.drop(3)}",
            qrContent = "${config.host}/link#c=$code&p=${CloudCrypto.b64(publicKey)}$playSuffix$upgradeSuffix",
            typedUrl = config.host.substringAfter("://") + "/link" + if (config.playStore) "#s=play" else "",
            expiresAt = expiresAt,
        )
        while (clock() < expiresAt) {
            delay(interval)
            val poll = quietly {
                transport.call("POST", "/v1/link/poll", null, JSONObject().put("poll_token", pollToken))
            } ?: continue
            when (poll.body.optString("status")) {
                "approved" -> return try {
                    finishLink(pair, code, poll.body)
                } catch (e: Exception) {
                    // The account already counts this TV: give the place back, or a retry can hit the limit
                    withContext(NonCancellable) {
                        quietly { transport.call("POST", "/v1/device/unlink", poll.body.getString("device_token"), null) }
                    }
                    throw e
                }
                "expired" -> break
            }
        }
        _linking.value = LinkingState.Expired
    }

    private suspend fun finishLink(pair: com.slate.tv.core.EcKeyPair, code: String, body: JSONObject) {
        val secret = CloudCrypto.unwrapSecret(pair, code, CloudCrypto.unb64(body.getString("wrapped")))
        check(CloudCrypto.HouseholdKeys(secret).keyId == body.getString("key_id")) { "wrong key" }
        accountLock.withLock {
            // A first link merges: nothing on this TV is treated as already synced
            engine.reset()
            secrets.put(SECRET, CloudCrypto.b64(secret))
            secrets.put(DEVICE_ID, body.getString("device_id"))
            secrets.put(ENTITLEMENT, body.optString("entitlement"))
            val email = body.optJSONObject("account")?.optString("email_hint").orEmpty()
            secrets.put(EMAIL, email)
            secrets.put(TOKEN, body.getString("device_token"))
            prefs.edit().remove(REMOVED).remove(ME_AT).apply()
            _account.value = AccountState.Linked(email)
            _syncStatus.value = SyncStatus(SyncStatus.Phase.IDLE)
        }
        _plan.value = computePlan()
        _limitPrompt.value = null
        _linking.value = LinkingState.Linked
        scope.launch {
            refreshAccount()
            syncNow()
        }
    }

    override fun addAnotherTvUrl(): String? {
        val secret = secrets.get(SECRET) ?: return null
        return "${config.host}/link#h=$secret$playSuffix"
    }

    override suspend fun rename(name: String): Boolean {
        val token = secrets.get(TOKEN) ?: return false
        val response = quietly {
            transport.call("POST", "/v1/device/rename", token, JSONObject().put("name", name.trim()))
        } ?: return false
        if (response.status == 401) clearAccount(removedRemotely = true)
        if (response.ok) refreshAccount()
        return response.ok
    }

    override suspend fun unlink() {
        cancelLinking()
        secrets.get(TOKEN)?.let { token -> quietly { transport.call("POST", "/v1/device/unlink", token, null) } }
        clearAccount(removedRemotely = false)
    }

    /** Signs out. Everything on the TV stays, except local Google Drive credentials. */
    private suspend fun clearAccount(removedRemotely: Boolean) = accountLock.withLock {
        listOf(TOKEN, SECRET, DEVICE_ID, ENTITLEMENT, EMAIL).forEach { secrets.put(it, null) }
        onSignOut()
        engine.reset()
        prefs.edit().putBoolean(REMOVED, removedRemotely).remove(ME_AT).apply()
        _devices.value = emptyList()
        _account.value = AccountState.SignedOut(removedRemotely)
        _syncStatus.value = SyncStatus(SyncStatus.Phase.OFF)
        _plan.value = computePlan()
    }

    // ---- Sync

    /**
     * Pulls fresh records before a daily taste rebuild, bounded so a slow or offline network never stalls it.
     * No-op when not linked or on a plan without sync.
     */
    suspend fun syncForPicks(timeoutMs: Long = SYNC_FOR_PICKS_TIMEOUT_MS) {
        if (secrets.get(TOKEN) == null) return
        if (_syncStatus.value.phase == SyncStatus.Phase.PAUSED) return
        if (!_plan.value.premium && _plan.value.limitsEnforced) return
        withTimeoutOrNull(timeoutMs) { syncNow() }
    }

    override suspend fun syncNow() {
        val token = secrets.get(TOKEN) ?: return
        val secret = secrets.get(SECRET) ?: return
        _syncStatus.value = _syncStatus.value.copy(phase = SyncStatus.Phase.SYNCING, error = null)
        val outcome = quietly { engine.sync(token, CloudCrypto.HouseholdKeys(CloudCrypto.unb64(secret))) }
        if (secrets.get(TOKEN) != token) return // unlinked while syncing
        val last = engine.lastSyncMs()
        when (outcome) {
            SyncOutcome.Done -> _syncStatus.value = SyncStatus(SyncStatus.Phase.IDLE, last)
            SyncOutcome.Unlinked -> clearAccount(removedRemotely = true)
            SyncOutcome.NotPremium -> _syncStatus.value = SyncStatus(SyncStatus.Phase.PAUSED, last)
            is SyncOutcome.Failed, null -> _syncStatus.value =
                SyncStatus(SyncStatus.Phase.IDLE, last, "Sync did not finish. It will try again.")
        }
        // The server's answer shows the plan changed since the entitlement was issued
        val premium = _plan.value.premium
        if ((outcome == SyncOutcome.Done && !premium && _plan.value.limitsEnforced) ||
            (outcome == SyncOutcome.NotPremium && premium)
        ) {
            refreshAccount()
        }
    }

    // ---- Limits

    private fun carriesAccount(p: PlaylistConfigEntity): Boolean {
        if (p.protocol != "M3U") return p.username.isNotBlank()
        val url = p.m3uUrl.trim().toHttpUrlOrNull() ?: return false
        return url.username.isNotEmpty() || url.queryParameter("username") != null ||
            url.queryParameter("password") != null || url.queryParameter("token") != null
    }

    private fun tagFor(p: PlaylistConfigEntity): ByteArray {
        val input = if (p.protocol == "M3U") {
            p.m3uUrl.trim()
        } else {
            CloudCrypto.join(CloudCrypto.normaliseHost(p.host), p.username, p.password)
        }
        val cacheKey = "tag_" + CloudCrypto.hex(CloudCrypto.sha256(input.toByteArray()))
        secrets.get(cacheKey)?.let { return CloudCrypto.unb64(it) }
        return CloudCrypto.playlistTag(input).also { secrets.put(cacheKey, CloudCrypto.b64(it)) }
    }

    private suspend fun freeCheck(playlist: PlaylistConfigEntity, move: Boolean): CloudResponse? {
        // Inside quietly: broken secure storage must never cost anyone their TV
        return quietly {
            val tag = tagFor(playlist)
            transport.call(
                "POST",
                "/v1/free/check",
                null,
                JSONObject()
                    .put("playlist_tag", CloudCrypto.b64(tag))
                    .put("device_tag", CloudCrypto.b64(CloudCrypto.deviceTag(tag, config.androidId)))
                    .put("move", move),
            )
        }
    }

    private suspend fun checkFreeTier() {
        val plan = _plan.value
        if (!plan.limitsEnforced || plan.premium || playbackActive) return
        val age = clock() - prefs.getLong(FREE_AT, 0)
        if (age in 0 until DAY_MS && _limitPrompt.value !is LimitPrompt.ActiveElsewhere) return
        val elsewhere = ArrayList<Long>()
        var since = 0L
        var answered = false
        for (playlist in database.playlistDao().getActivePlaylists().filter(::carriesAccount)) {
            if (playbackActive) return
            val response = freeCheck(playlist, move = false) ?: continue
            answered = answered || response.ok
            if (response.ok && response.body.optString("status") == "elsewhere") {
                elsewhere += playlist.id
                since = maxOf(since, response.body.optLong("since"))
            }
        }
        if (answered) prefs.edit().putLong(FREE_AT, clock()).apply()
        if (elsewhere.isNotEmpty()) {
            _limitPrompt.value = LimitPrompt.ActiveElsewhere(elsewhere, since)
        } else if (answered && _limitPrompt.value is LimitPrompt.ActiveElsewhere) {
            _limitPrompt.value = null
        }
    }

    override suspend fun useOnThisTv() {
        val prompt = _limitPrompt.value as? LimitPrompt.ActiveElsewhere ?: return
        prompt.playlistIds.mapNotNull { database.playlistDao().getById(it) }.forEach { freeCheck(it, move = true) }
        _limitPrompt.value = null
    }

    override fun dismissLimitPrompt() {
        _limitPrompt.value = null
    }

    override suspend fun canAddPlaylist(): Boolean {
        val max = computePlan().also { _plan.value = it }.maxPlaylists
        // One that never loaded (a mistyped login) must not stand in the way of the right one
        if (max == 0 || database.playlistDao().getAll().count { it.lastSyncEpochMs > 0 } < max) return true
        _limitPrompt.value = LimitPrompt.PlaylistLimit(max)
        return false
    }

    /** Why a playlist with these details may not be added, or null. Re-saving one already here is fine. */
    suspend fun refusalFor(host: String, username: String, m3uUrl: String): String? {
        val existing = database.playlistDao().getAll().any {
            if (m3uUrl.isNotBlank()) {
                it.m3uUrl.trim() == m3uUrl.trim()
            } else {
                CloudCrypto.normaliseHost(it.host) == CloudCrypto.normaliseHost(host) && it.username == username.trim()
            }
        }
        return refusalUnless(existing)
    }

    /** As [refusalFor], for a personal source: [isSame] says whether a stored row is the one being sent. */
    suspend fun refusalForSource(protocol: String, isSame: (PlaylistConfigEntity) -> Boolean): String? =
        refusalUnless(database.playlistDao().getAll().any { it.protocol == protocol && isSame(it) })

    private suspend fun refusalUnless(alreadyHere: Boolean): String? {
        if (alreadyHere || canAddPlaylist()) return null
        return "Your plan allows one source on this TV. Remove it first" +
            if (config.playStore) "." else ", or get Premium."
    }

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TOKEN = "device_token"
        const val SECRET = "household_secret"
        const val DEVICE_ID = "device_id"
        const val ENTITLEMENT = "entitlement"
        const val EMAIL = "email_hint"
        const val CONFIG = "config"
        const val CONFIG_AT = "config_at"
        const val ME_AT = "me_at"
        const val FREE_AT = "free_check_at"
        const val REMOVED = "removed_remotely"
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val CONFIG_TTL_MS = 5L * 60 * 1000
        const val SYNC_FOR_PICKS_TIMEOUT_MS = 5_000L
        const val FREE_PLAYLISTS = 1
    }
}
