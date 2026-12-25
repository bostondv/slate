package com.slate.tv.data.sync

import com.slate.tv.data.cloud.CloudCrypto.HouseholdKeys
import com.slate.tv.data.cloud.CloudResponse
import com.slate.tv.data.cloud.CloudTransport
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.SyncMetaEntity
import com.slate.tv.data.db.SyncStateEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

sealed interface SyncOutcome {
    data object Done : SyncOutcome
    data object Unlinked : SyncOutcome
    data object NotPremium : SyncOutcome
    data class Failed(val code: String) : SyncOutcome
}

private class Stop(val outcome: SyncOutcome) : Exception()
private class Resync : Exception()

private data class Remote(
    val collection: String,
    val plainKey: String,
    val updatedAt: Long,
    val deleted: Boolean,
    val json: JSONObject,
)

/**
 * Keeps the local database and the account's encrypted records in step. Last write wins per record;
 * the first sync of a TV never deletes anything it already has.
 */
class SyncEngine(
    database: SlateDatabase,
    private val transport: CloudTransport,
    private val actions: SyncActions,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = database.syncDao()
    private val store = SyncStore(database, actions)
    private val mutex = Mutex()

    private suspend fun meta(name: String) = dao.meta(name)?.toLongOrNull() ?: 0L
    private suspend fun putMeta(name: String, value: Long) = dao.putMeta(SyncMetaEntity(name, value.toString()))

    /** Server time minus this TV's time, learnt from responses. */
    suspend fun clockOffset() = meta(OFFSET)

    private suspend fun serverNow() = clock() + meta(OFFSET)

    /** Forgets what was synced (on unlink or a new account). Local data stays. */
    suspend fun reset() = mutex.withLock {
        dao.clearStates()
        dao.clearMeta()
        dao.clearAliases()
    }

    /** Notes local changes and their time, online or not. True when something is waiting to be sent. */
    suspend fun capture(): Boolean = mutex.withLock {
        captureLocked()
        dao.dirty().isNotEmpty()
    }

    suspend fun sync(token: String, keys: HouseholdKeys): SyncOutcome = mutex.withLock {
        store.playlistsChanged = false
        try {
            captureLocked()
            try {
                exchange(token, keys, emptyList())
            } catch (_: Resync) {
                resync(token, keys)
            }
            retryPending()
            captureLocked()
            push(token, keys)
            putMeta(BASELINED, 1)
            putMeta(LAST_SYNC, clock())
            SyncOutcome.Done
        } catch (stop: Stop) {
            stop.outcome
        } catch (_: Resync) {
            SyncOutcome.Failed("resync")
        } finally {
            actions.onDataChanged(store.playlistsChanged)
        }
    }

    suspend fun lastSyncMs() = meta(LAST_SYNC)

    private suspend fun captureLocked() {
        val baselined = meta(BASELINED) == 1L
        val offset = meta(OFFSET)
        val now = serverNow()
        val records = store.snapshot()
        val states = dao.states().associateBy { it.collection to it.plainKey }
        val seen = HashSet<Pair<String, String>>()
        val rows = HashSet<Pair<String, String>>()
        for (record in records) {
            val id = record.collection to record.plainKey
            seen += id
            rows += record.collection to record.localKey
            val state = states[id]
            val natural = record.changedAt?.let { (it + offset).coerceAtMost(now) }
            when {
                state == null -> dao.put(
                    SyncStateEntity(
                        record.collection,
                        record.plainKey,
                        record.localKey,
                        // Before the first sync, things without their own time lose to the account's copy
                        updatedAt = natural ?: if (baselined) now else 1L,
                        contentHash = record.hash,
                        deleted = false,
                        dirty = true,
                        everSynced = false,
                    ),
                )
                state.pending != null -> Unit // retryPending decides between the two
                state.deleted || state.contentHash != record.hash -> dao.put(
                    state.copy(
                        localKey = record.localKey,
                        updatedAt = natural?.takeIf { it > state.updatedAt } ?: maxOf(now, state.updatedAt + 1),
                        contentHash = record.hash,
                        deleted = false,
                        dirty = true,
                    ),
                )
                state.localKey != record.localKey -> dao.put(state.copy(localKey = record.localKey))
            }
        }
        for ((id, state) in states) {
            if (id in seen || state.deleted || state.pending != null || state.localKey.isEmpty()) continue
            when {
                // The same row now goes by another key (title matched, playlists merged)
                (state.collection to state.localKey) in rows -> dao.remove(state.collection, state.plainKey)
                store.exists(state.collection, state.localKey) -> Unit
                !state.everSynced -> dao.remove(state.collection, state.plainKey)
                else -> dao.put(state.copy(updatedAt = maxOf(now, state.updatedAt + 1), deleted = true, dirty = true))
            }
        }
    }

    /** Sends [changes] and applies everything that comes back, following `more`. Returns the ids received. */
    private suspend fun exchange(
        token: String,
        keys: HouseholdKeys,
        changes: List<JSONObject>,
        sent: List<SyncStateEntity> = emptyList(),
    ): Set<Pair<String, String>> {
        val received = HashSet<Pair<String, String>>()
        var outgoing = changes
        var clockRetried = false
        while (true) {
            val body = JSONObject().put("since", meta(REV)).put("changes", JSONArray(outgoing))
            val response = transport.call("POST", "/v1/sync", token, body)
            noteTime(response)
            when {
                response.status == 401 -> throw Stop(SyncOutcome.Unlinked)
                response.status == 402 -> throw Stop(SyncOutcome.NotPremium)
                response.status == 410 -> throw Resync()
                response.status == 409 && response.error == "clock" && !clockRetried -> {
                    clockRetried = true
                    outgoing = redate(keys, outgoing)
                    continue
                }
                !response.ok -> throw Stop(SyncOutcome.Failed(response.error.ifBlank { "http_${response.status}" }))
            }
            if (outgoing.isNotEmpty()) {
                sent.forEach { was ->
                    val current = dao.state(was.collection, was.plainKey)
                    if (current != null && current.updatedAt <= was.updatedAt && current.contentHash == was.contentHash) {
                        dao.put(current.copy(dirty = false, everSynced = true))
                    }
                }
            }
            val incoming = response.body.optJSONArray("changes") ?: JSONArray()
            val remotes = (0 until incoming.length()).mapNotNull { decode(keys, incoming.getJSONObject(it)) }
            remotes.forEach { received += it.collection to it.plainKey }
            captureLocked() // changes made while the call was out must win or lose on their merits
            applyAll(remotes)
            putMeta(REV, response.body.getLong("rev"))
            outgoing = emptyList()
            if (!response.body.optBoolean("more")) return received
        }
    }

    private suspend fun resync(token: String, keys: HouseholdKeys) {
        val before = meta(REV)
        putMeta(REV, 0)
        val present = try {
            exchange(token, keys, emptyList())
        } catch (stop: Stop) {
            putMeta(REV, before) // unfinished: the next sync starts this over
            throw stop
        }
        // A server behind what this TV has already seen lost data; that says nothing about deletions
        val serverLostData = meta(REV) < before
        for (state in dao.states()) {
            val id = state.collection to state.plainKey
            if (id in present || state.dirty || !state.everSynced || state.pending != null) continue
            if (serverLostData) {
                dao.put(state.copy(dirty = true))
                continue
            }
            if (state.deleted) continue
            // Deleted elsewhere so long ago that the server no longer remembers it
            if (state.collection != Collections.SETTING) {
                store.apply(state.collection, state.plainKey, JSONObject(), deleted = true)
            }
            dao.remove(state.collection, state.plainKey)
        }
    }

    private suspend fun push(token: String, keys: HouseholdKeys) {
        val attempted = HashSet<Pair<String, String>>()
        while (true) {
            val batch = ArrayList<SyncStateEntity>()
            val changes = ArrayList<JSONObject>()
            var bytes = 0
            val records = store.snapshot().associateBy { it.collection to it.plainKey }
            val offset = meta(OFFSET)
            val waiting = dao.dirty()
                .filter { (it.collection to it.plainKey) !in attempted }
                .sortedBy { it.collection !in Collections.IDENTITIES }
            for (state in waiting) {
                val record = records[state.collection to state.plainKey]
                if (record == null && !state.deleted) continue
                val content = JSONObject()
                if (!state.deleted) {
                    record!!.content.keys().forEach { content.put(it, record.content.get(it)) }
                    LocalRecord.TIME_FIELDS.filter(content::has)
                        .forEach { content.put(it, content.getLong(it) + offset) }
                }
                content.put("k", state.plainKey)
                val change = encode(keys, state.collection, state.plainKey, state.updatedAt, state.deleted, content)
                val size = change.toString().length
                if (changes.isNotEmpty() && (changes.size == MAX_CHANGES || bytes + size > MAX_BYTES)) break
                changes += change
                batch += state
                bytes += size
            }
            if (changes.isEmpty()) return
            batch.forEach { attempted += it.collection to it.plainKey }
            try {
                exchange(token, keys, changes, batch)
            } catch (_: Resync) {
                resync(token, keys)
            }
        }
    }

    private fun encode(
        keys: HouseholdKeys,
        collection: String,
        plainKey: String,
        updatedAt: Long,
        deleted: Boolean,
        content: JSONObject,
    ): JSONObject {
        val id = keys.recordId(collection, plainKey)
        return JSONObject()
            .put("c", collection)
            .put("id", id)
            .put("t", updatedAt)
            .put("d", deleted)
            .put("b", keys.seal(collection, id, updatedAt, deleted, content))
    }

    private fun decode(keys: HouseholdKeys, change: JSONObject): Remote? {
        val collection = change.getString("c")
        val updatedAt = change.getLong("t")
        val deleted = change.optBoolean("d")
        val json = keys.open(collection, change.getString("id"), updatedAt, deleted, change.getString("b")) ?: return null
        return Remote(collection, json.optString("k").ifEmpty { return null }, updatedAt, deleted, json)
    }

    /** The TV's clock was more than a day ahead: nothing may be dated later than the server's now. */
    private suspend fun redate(keys: HouseholdKeys, changes: List<JSONObject>): List<JSONObject> {
        val now = serverNow()
        return changes.map { change ->
            val remote = decode(keys, change) ?: return@map change
            val updatedAt = minOf(remote.updatedAt, now)
            dao.state(remote.collection, remote.plainKey)?.let { dao.put(it.copy(updatedAt = updatedAt)) }
            encode(keys, remote.collection, remote.plainKey, updatedAt, remote.deleted, remote.json)
        }
    }

    private suspend fun noteTime(response: CloudResponse) {
        val serverTime = response.serverTimeMs ?: return
        val offset = serverTime - clock()
        // The Date header has whole seconds; ignore differences it cannot express
        putMeta(OFFSET, if (kotlin.math.abs(offset) < 2_000) 0 else offset)
    }

    private suspend fun applyAll(remotes: List<Remote>) {
        if (remotes.isEmpty()) return
        val (identities, rest) = remotes.partition { it.collection in Collections.IDENTITIES }
        apply(identities.sortedBy { it.collection })
        if (identities.isNotEmpty()) captureLocked() // merged ids re-key this TV's records
        apply(rest)
    }

    private suspend fun apply(remotes: List<Remote>) {
        val offset = meta(OFFSET)
        val applied = ArrayList<SyncStateEntity>()
        for (remote in remotes) {
            val state = dao.state(remote.collection, remote.plainKey)
            if (state?.dirty == true && state.pending == null) {
                if (remote.deleted && !state.everSynced && meta(BASELINED) == 0L) {
                    // First sync of this TV: what it has is kept and sent again
                    dao.put(state.copy(updatedAt = maxOf(serverNow(), remote.updatedAt + 1)))
                    continue
                }
                if (state.updatedAt > remote.updatedAt) continue
            }
            place(remote, state?.localKey.orEmpty(), offset)?.let { applied += it }
        }
        settle(applied)
    }

    /** Writes one record locally, or parks it until it can be. Returns the state still needing its hash. */
    private suspend fun place(remote: Remote, knownLocalKey: String, offset: Long): SyncStateEntity? {
        val content = JSONObject(remote.json.toString())
        LocalRecord.TIME_FIELDS.filter(content::has).forEach { content.put(it, content.getLong(it) - offset) }
        val localKey = store.apply(remote.collection, remote.plainKey, content, remote.deleted)
        val state = SyncStateEntity(
            remote.collection,
            remote.plainKey,
            localKey = localKey ?: knownLocalKey,
            updatedAt = remote.updatedAt,
            contentHash = "",
            deleted = remote.deleted,
            dirty = false,
            everSynced = true,
            pending = if (localKey == null) remote.json.toString() else null,
        )
        dao.put(state)
        return state.takeIf { localKey != null && !remote.deleted }
    }

    /** Records each applied row's local form, so writing it does not read back as a local change. */
    private suspend fun settle(applied: List<SyncStateEntity>) {
        if (applied.isEmpty()) return
        val byRow = store.snapshot().associateBy { it.collection to it.localKey }
        for (state in applied) {
            // Left without a hash, it reads as a local change and goes back out
            if (store.keptMine.remove(state.collection to state.localKey)) continue
            val record = byRow[state.collection to state.localKey] ?: continue
            if (record.plainKey == state.plainKey) dao.put(state.copy(contentHash = record.hash))
        }
    }

    private suspend fun retryPending() {
        val waiting = dao.pending()
        if (waiting.isEmpty()) return
        val offset = meta(OFFSET)
        val local = store.snapshot().associateBy { it.collection to it.plainKey }
        val applied = ArrayList<SyncStateEntity>()
        for (state in waiting) {
            val mine = local[state.collection to state.plainKey]
            if (mine?.changedAt != null && mine.changedAt + offset > state.updatedAt) {
                dao.put(
                    state.copy(
                        localKey = mine.localKey,
                        updatedAt = mine.changedAt + offset,
                        contentHash = mine.hash,
                        deleted = false,
                        dirty = true,
                        pending = null,
                    ),
                )
                continue
            }
            val json = JSONObject(state.pending!!)
            place(Remote(state.collection, state.plainKey, state.updatedAt, state.deleted, json), state.localKey, offset)
                ?.let { applied += it }
        }
        settle(applied)
    }

    private companion object {
        const val REV = "rev"
        const val OFFSET = "clock_offset"
        const val BASELINED = "baselined"
        const val LAST_SYNC = "last_sync"
        const val MAX_CHANGES = 500
        const val MAX_BYTES = 900_000
    }
}
