package com.slate.tv.data.sync

import com.slate.tv.core.HttpUrl.Companion.toHttpUrlOrNull
import com.slate.tv.core.JSONArray
import com.slate.tv.core.JSONObject
import com.slate.tv.data.cloud.CloudCrypto
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.data.db.CustomGroupChannelEntity
import com.slate.tv.data.db.CustomGroupEntity
import com.slate.tv.data.db.KidsLiveAllowEntity
import com.slate.tv.data.db.PlaylistConfigEntity
import com.slate.tv.data.db.ProfileEntity
import com.slate.tv.data.db.ReminderEntity
import com.slate.tv.data.db.SavedItemEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.data.db.SyncAliasEntity
import com.slate.tv.data.db.TastePicksEntity
import com.slate.tv.data.db.TitleLinkEntity
import com.slate.tv.data.db.TitleVoteEntity
import com.slate.tv.data.db.WatchHistoryEntity
import com.slate.tv.data.drive.DriveCredentials
import com.slate.tv.data.remote.StalkerClient
import com.slate.tv.data.remote.XtreamClient
import com.slate.tv.data.repo.TitleLinks
import com.slate.tv.data.source.SourceProtocol
import com.slate.tv.domain.SavedTasteShelf
import com.slate.tv.domain.TasteKind
import com.slate.tv.domain.TastePicks
import com.slate.tv.platform.currentTimeMillis

/** Translates between Room rows, keyed by this device's ids, and records keyed the same on every device. */
class SyncStore(
    database: SlateDatabase,
    private val actions: SyncActions,
    private val clock: () -> Long = ::currentTimeMillis,
) : SyncRecords {
    private val playlistDao = database.playlistDao()
    private val profileDao = database.profileDao()
    private val historyDao = database.watchHistoryDao()
    private val reminderDao = database.reminderDao()
    private val savedDao = database.savedItemDao()
    private val voteDao = database.titleVoteDao()
    private val prefsDao = database.channelPrefsDao()
    private val kidsDao = database.kidsLiveAllowDao()
    private val vodDao = database.vodDao()
    private val syncDao = database.syncDao()
    private val linkDao = database.titleLinkDao()
    private val tasteDao = database.tasteDao()
    private val titles = TitleLinks(database)

    override var playlistsChanged = false

    /** Rows where this device knows more than the record just applied; they are sent back. */
    override val keptMine = HashSet<Pair<String, String>>()
    private val groupDao = database.customGroupDao()

    private class Ids(
        val playlists: Map<Long, String>,
        val profiles: Map<Long, String>,
        val playlistsBySync: Map<String, Long>,
        val profilesBySync: Map<String, Long>,
    )

    private suspend fun ids(): Ids {
        syncDao.assignPlaylistIds()
        syncDao.assignProfileIds()
        val playlists = playlistDao.getAll().associate { it.id to it.syncId }
        val profiles = profileDao.getAll().associate { it.id to it.syncId }
        val aliases = syncDao.aliases()
        fun reverse(local: Map<Long, String>, kind: String) = HashMap<String, Long>().apply {
            aliases.filter { it.kind == kind && it.localId in local }.forEach { put(it.syncId, it.localId) }
            local.forEach { (id, sync) -> put(sync, id) }
        }
        return Ids(playlists, profiles, reverse(playlists, Collections.PLAYLIST), reverse(profiles, Collections.PROFILE))
    }

    override suspend fun snapshot(): List<LocalRecord> {
        val ids = ids()
        val records = ArrayList<LocalRecord>()

        for (p in playlistDao.getAll()) {
            records += LocalRecord(
                Collections.PLAYLIST,
                p.syncId,
                p.id.toString(),
                JSONObject()
                    .put("type", p.protocol.lowercase())
                    .put("name", p.name)
                    .put("host", p.host)
                    .put("username", p.username)
                    .put("password", p.password)
                    .put("url", p.m3uUrl)
                    .put("epg", p.xmltvUrl)
                    .put("language", p.preferredLanguage)
                    .put("order", p.priority)
                    // Only personal sources carry it, so IPTV records stay as older devices wrote them
                    .apply { if (p.protocol in SourceProtocol.PERSONAL) put("extra", p.extraConfigJson) },
                null,
            )
        }
        for (p in profileDao.getAll()) {
            records += LocalRecord(
                Collections.PROFILE,
                p.syncId,
                p.id.toString(),
                JSONObject()
                    .put("name", p.name)
                    .put("kids", p.isKids)
                    .put("avatar", p.accentHex)
                    .put("pin", p.pinHash)
                    .put("order", p.createdAtMs)
                    // Left out when unset, so profiles from before characters could be chosen don't all sync again
                    .apply { if (p.character.isNotEmpty()) put("character", p.character) },
                null,
            )
        }
        for ((name, value) in actions.settings()) {
            records += LocalRecord(Collections.SETTING, name, name, JSONObject().put("value", value), null)
        }
        actions.driveConnection()?.takeIf { it.refreshToken.isNotBlank() }?.let { drive ->
            records += LocalRecord(
                Collections.DRIVE,
                DRIVE_RECORD_KEY,
                DRIVE_RECORD_KEY,
                JSONObject()
                    .put("refresh_token", drive.refreshToken)
                    .put("email", drive.email),
                null,
            )
        }

        // A title the account already knows by a catalogue id keeps it, whatever this device's catalogue calls it now.
        // The other devices may use another catalogue, so the record also says what it is
        val moved = linkDao.getMoved().associateBy { it.itemKey }
        fun JSONObject.named(key: String) = apply { moved[key]?.let { put("name", it.name).put("year", it.releaseYear) } }
        // Saved before the playlist had them: the other devices need the name to find them when theirs does
        val waiting = linkDao.getLost().associateBy { it.itemKey }

        val rawItems = HashMap<String, Long?>()
        suspend fun itemKey(key: String) = accountKey(moved[key]?.titleKey ?: key, ids, rawItems)

        suspend fun add(
            collection: String,
            profileId: Long,
            syncKey: String?,
            localKey: String,
            content: JSONObject,
            changedAt: Long?,
        ) {
            val profile = ids.profiles[profileId] ?: return
            if (syncKey == null) return
            records += LocalRecord(collection, CloudCrypto.join(profile, syncKey), localKey, content, changedAt)
        }

        for (h in historyDao.getAllEntries()) {
            add(
                Collections.PROGRESS,
                h.profileId,
                itemKey(h.itemKey),
                "${h.profileId}|${h.itemKey}",
                JSONObject()
                    .put("mediaType", h.mediaType)
                    .put("title", h.title)
                    .put("poster", h.posterUrl)
                    .put("backdrop", h.backdropUrl)
                    .put("position", h.positionMs)
                    .put("duration", h.durationMs)
                    .put("watched", h.completed)
                    .put("season", h.seasonNumber)
                    .put("episode", h.episodeNumber)
                    .put("episodeId", h.episodeId)
                    .put("episodeTitle", h.episodeTitle)
                    .put("nextEpisodeId", h.nextEpisodeId)
                    .put("nextSeason", h.nextSeasonNumber)
                    .put("nextEpisode", h.nextEpisodeNumber)
                    .put("nextEpisodeTitle", h.nextEpisodeTitle)
                    .put("lastWatched", h.lastWatchedAtMs)
                    // Left out when never hidden, so records from before this field read as unchanged
                    .apply { if (h.continueHiddenAtMs > 0) put("hidden", h.continueHiddenAtMs) }
                    .named(h.itemKey),
                maxOf(h.lastWatchedAtMs, h.continueHiddenAtMs),
            )
        }
        for (s in savedDao.getAllEntries()) {
            val content = JSONObject().put("mediaType", s.mediaType).put("savedAt", s.savedAtMs).named(s.itemKey)
            val sent = records.size
            add(Collections.SAVED, s.profileId, itemKey(s.itemKey), "${s.profileId}|${s.itemKey}", content, s.savedAtMs)
            // Added after the record took its hash: the title arriving here is not a change that could undo
            // an unsave made on another device
            val link = waiting[s.itemKey]?.takeIf { s.itemKey !in moved }
            if (link != null && records.size > sent) content.put("name", link.name).put("year", link.releaseYear)
        }
        for (r in reminderDao.getAllEntries()) {
            val content = JSONObject().put("mediaType", r.mediaType).put("title", r.title).put("poster", r.posterUrl)
                .put("releaseDate", r.releaseDate).put("releaseYear", r.releaseYear).put("season", r.season)
                .put("remindedAt", r.remindedAtMs).named(r.itemKey)
            // Left out when unset, so reminders already synced keep their hash
            if (r.episode > 0) content.put("episode", r.episode)
            val sent = records.size
            add(Collections.REMINDER, r.profileId, itemKey(r.itemKey), "${r.profileId}|${r.itemKey}", content, r.remindedAtMs)
            // As for a saved title: added after the hash
            val link = waiting[r.itemKey]?.takeIf { r.itemKey !in moved }
            if (link != null && records.size > sent) content.put("name", link.name).put("year", link.releaseYear)
        }
        for (v in voteDao.getAllEntries()) {
            add(
                Collections.VOTE,
                v.profileId,
                itemKey(v.itemKey),
                "${v.profileId}|${v.itemKey}",
                JSONObject().put("mediaType", v.mediaType).put("vote", v.vote).put("votedAt", v.votedAtMs).named(v.itemKey),
                v.votedAtMs,
            )
        }
        for (c in prefsDao.getAllEntries().filter { it.isFavorite }) {
            add(
                Collections.FAVORITE,
                c.profileId,
                playlistScoped(c.channelKey, ":live:", ids.playlists, "live"),
                "${c.profileId}|${c.channelKey}",
                JSONObject().put("order", c.favoriteOrder),
                null,
            )
        }
        arrivedChannels(ids)
        val groupChannels = groupDao.getAllChannelEntries().groupBy { it.groupId }
        for (g in groupDao.getAllEntries()) {
            val channels = groupChannels[g.id].orEmpty().mapNotNull {
                if (it.channelKey.startsWith(FOREIGN_KEY)) {
                    it.channelKey.removePrefix(FOREIGN_KEY)
                } else {
                    playlistScoped(it.channelKey, ":live:", ids.playlists, "live")
                }
            }
            add(
                Collections.GROUP,
                g.profileId,
                g.syncId,
                "${g.profileId}|${g.syncId}",
                JSONObject().put("name", g.name).put("order", g.sortOrder).put("channels", JSONArray(channels)),
                null,
            )
        }
        for (k in kidsDao.getAllEntries()) {
            val key = if (k.kind == KidsLiveAllowEntity.CHANNEL) {
                playlistScoped(k.targetKey, ":live:", ids.playlists, "live")
            } else {
                playlistScoped(k.targetKey, ":", ids.playlists, "category")
            }
            add(Collections.KIDS, k.profileId, key, "${k.profileId}|${k.kind}|${k.targetKey}", JSONObject().put("allowed", true), null)
        }
        for (t in tasteDao.getAllEntries()) {
            val picks = TastePicks.decode(t.record)
            val content = JSONObject().apply {
                if (picks != null) {
                    put("builtAt", picks.builtAtMs)
                    put(
                        "shelves",
                        JSONArray(
                            picks.shelves.map { shelf ->
                                JSONObject()
                                    .put("kind", shelf.kind.name)
                                    .put("basisId", shelf.basisId)
                                    .put("label", shelf.label)
                                    .put("ids", JSONArray(shelf.ids))
                            },
                        ),
                    )
                }
                if (t.resetAtMs > 0) put("resetAt", t.resetAtMs)
            }
            val changedAt = maxOf(picks?.builtAtMs ?: 0L, t.resetAtMs).takeIf { it > 0L }
            add(Collections.PICKS, t.profileId, t.mediaType, "${t.profileId}|${t.mediaType}", content, changedAt)
        }
        return records
    }

    /** The name every device has for a title, by its catalogue id or else its stream. */
    private suspend fun accountKey(key: String, ids: Ids, rawItems: MutableMap<String, Long?> = HashMap()): String? {
        val parts = key.split(':')
        if (parts.size < 3) return null
        if (parts[1] == "tmdb") return (if (parts[0] == "MOVIE") "m:" else "s:") + parts[2]
        val playlistId: Long?
        val streamId: String
        if (parts.size >= 4) {
            playlistId = parts[2].toLongOrNull()
            streamId = parts.drop(3).joinToString(":")
        } else {
            playlistId = rawItems.getOrPut(key) { vodDao.getItem(key)?.playlistId }
            streamId = parts[2]
        }
        val sync = ids.playlists[playlistId] ?: return null
        return "$sync:${if (parts[0] == "MOVIE") "movie" else "episode"}:$streamId"
    }

    /** `<playlist id><separator><rest>` to `<playlist sync id>:<kind>:<rest>`. */
    private fun playlistScoped(key: String, separator: String, playlists: Map<Long, String>, kind: String): String? {
        val cut = key.indexOf(separator)
        if (cut <= 0) return null
        val sync = playlists[key.substring(0, cut).toLongOrNull()] ?: return null
        return "$sync:$kind:${key.substring(cut + separator.length)}"
    }

    /** Whether the row behind a record is still there, even if it can no longer be given a sync key. */
    override suspend fun exists(collection: String, localKey: String): Boolean {
        if (collection == Collections.SETTING) return true
        if (collection == Collections.DRIVE) return actions.driveConnection()?.refreshToken?.isNotBlank() == true
        if (collection == Collections.PLAYLIST) return playlistDao.getById(localKey.toLong()) != null
        if (collection == Collections.PROFILE) return profileDao.get(localKey.toLong()) != null
        val profileId = localKey.substringBefore('|').toLong()
        val rest = localKey.substringAfter('|')
        return when (collection) {
            Collections.PROGRESS -> historyDao.getForItem(profileId, rest) != null
            Collections.SAVED -> savedDao.isSaved(profileId, rest)
            Collections.VOTE -> voteDao.get(profileId, rest) != null
            Collections.REMINDER -> reminderDao.get(profileId, rest) != null
            Collections.PICKS -> tasteDao.get(profileId, rest) != null
            Collections.FAVORITE -> prefsDao.get(profileId, rest)?.isFavorite == true
            Collections.GROUP -> groupDao.getAll(profileId).any { it.syncId == rest }
            Collections.KIDS -> kidsDao.getForProfile(profileId)
                .any { "${it.kind}|${it.targetKey}" == rest }
            else -> true
        }
    }

    /**
     * Writes a record from another device. Returns the local key it landed on, "" when there was nothing to
     * do, or null when this device cannot place it yet (its playlist or title has not arrived).
     */
    override suspend fun apply(collection: String, plainKey: String, content: JSONObject, deleted: Boolean): String? {
        val ids = ids()
        return when (collection) {
            Collections.PLAYLIST -> applyPlaylist(plainKey, content, deleted, ids)
            Collections.PROFILE -> applyProfile(plainKey, content, deleted, ids)
            Collections.SETTING -> {
                if (!deleted) actions.applySetting(plainKey, content.getString("value"))
                plainKey
            }
            Collections.DRIVE -> {
                if (deleted) {
                    actions.applyDriveConnection(null)
                } else {
                    val token = content.optString("refresh_token")
                    if (token.isNotBlank()) {
                        actions.applyDriveConnection(DriveCredentials(token, content.optString("email")))
                    }
                }
                DRIVE_RECORD_KEY
            }
            Collections.PROGRESS, Collections.SAVED, Collections.VOTE, Collections.REMINDER, Collections.FAVORITE,
            Collections.KIDS,
            ->
                applyProfileRecord(collection, plainKey, content, deleted, ids)
            Collections.GROUP -> applyGroup(plainKey, content, deleted, ids)
            Collections.PICKS -> applyPicks(plainKey, content, deleted, ids)
            else -> "" // a collection this version does not know; leave it alone
        }
    }

    private suspend fun applyProfileRecord(
        collection: String,
        plainKey: String,
        json: JSONObject,
        deleted: Boolean,
        ids: Ids,
    ): String? {
        val profileId = ids.profilesBySync[plainKey.substringBefore(SEPARATOR)]
            ?: return if (deleted) "" else null
        val item = plainKey.substringAfter(SEPARATOR)
        val parts = item.split(':', limit = 3)
        val playlistId = if (parts.size == 3) ids.playlistsBySync[parts[0]] else null

        val local: String? = when {
            parts[0] == "m" -> libraryKey("MOVIE:tmdb:${parts[1]}", json)
            parts[0] == "s" -> libraryKey("SERIES:tmdb:${parts[1]}", json)
            playlistId == null -> null
            parts[1] == "live" -> "$playlistId:live:${parts[2]}"
            parts[1] == "category" -> "$playlistId:${parts[2]}"
            parts[1] == "movie" -> vodDao.getSource("$playlistId:MOVIE:${parts[2]}")?.itemKey
            parts[1] == "episode" -> vodDao.getSource("$playlistId:SERIES:${parts[2]}")?.itemKey
            else -> null
        }
        if (local == null) return if (deleted) "" else null
        // Another device now knows this stream's title by catalogue id. If this one does too, the row lives on under that id
        val byStream = parts.getOrNull(1) == "movie" || parts.getOrNull(1) == "episode"
        if (deleted && byStream) {
            val known = linkDao.getMoved().firstOrNull { it.itemKey == local }?.titleKey ?: local
            if (accountKey(known, ids) != item) return ""
        }

        when (collection) {
            Collections.PROGRESS -> if (deleted) {
                syncDao.dropHistoryFor(profileId, local)
            } else {
                val duration = json.optLong("duration")
                val position = json.optLong("position")
                historyDao.upsert(
                    WatchHistoryEntity(
                        profileId = profileId,
                        itemKey = local,
                        mediaType = json.getString("mediaType"),
                        title = json.optString("title"),
                        posterUrl = json.optString("poster"),
                        backdropUrl = json.optString("backdrop"),
                        positionMs = position,
                        durationMs = duration,
                        progressFraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        completed = json.optBoolean("watched"),
                        seasonNumber = json.optInt("season"),
                        episodeNumber = json.optInt("episode"),
                        episodeId = json.optString("episodeId"),
                        episodeTitle = json.optString("episodeTitle"),
                        lastWatchedAtMs = json.optLong("lastWatched"),
                        nextEpisodeId = json.optString("nextEpisodeId"),
                        nextSeasonNumber = json.optInt("nextSeason"),
                        nextEpisodeNumber = json.optInt("nextEpisode"),
                        nextEpisodeTitle = json.optString("nextEpisodeTitle"),
                        // An older app rewrites the record without it. Keeping this device's is safe: it only
                        // hides while it is later than the last viewing
                        continueHiddenAtMs = if (json.has("hidden")) {
                            json.getLong("hidden")
                        } else {
                            historyDao.getForItem(profileId, local)?.continueHiddenAtMs ?: 0L
                        },
                    ),
                )
            }
            Collections.SAVED -> if (deleted) {
                savedDao.delete(profileId, local)
            } else {
                savedDao.insert(SavedItemEntity(profileId, local, json.getString("mediaType"), json.optLong("savedAt")))
            }
            Collections.VOTE -> if (deleted) {
                voteDao.delete(profileId, local)
            } else {
                voteDao.upsert(
                    TitleVoteEntity(profileId, local, json.getString("mediaType"), json.getInt("vote"), json.optLong("votedAt")),
                )
            }
            Collections.REMINDER -> if (deleted) {
                reminderDao.delete(profileId, local)
            } else {
                reminderDao.upsert(
                    ReminderEntity(
                        profileId, local, json.getString("mediaType"), json.getString("title"), json.optString("poster"),
                        json.optString("releaseDate"), json.optInt("releaseYear"), json.optInt("season"),
                        json.optLong("remindedAt"), json.optInt("episode"),
                    ),
                )
            }
            Collections.FAVORITE -> {
                val previous = prefsDao.get(profileId, local) ?: ChannelPrefsEntity(profileId, local)
                val kept = previous.favoriteOrder.takeIf { previous.isFavorite } ?: 0
                val sent = json.optInt("order")
                val order = when {
                    deleted -> 0
                    sent > 0 -> sent
                    previous.isFavorite -> kept
                    else -> prefsDao.lastFavoriteOrder(profileId).let { if (it > 0) it + 1 else 0 }
                }
                // 0 is what an older app writes for every favorite: it says nothing about a place we have
                if (!deleted && sent == 0 && kept > 0) keptMine += collection to "$profileId|$local"
                prefsDao.upsert(previous.copy(isFavorite = !deleted, favoriteOrder = order))
            }
            else -> {
                val kind = if (parts.getOrNull(1) == "category") KidsLiveAllowEntity.CATEGORY else KidsLiveAllowEntity.CHANNEL
                if (deleted) kidsDao.delete(profileId, kind, local) else kidsDao.insert(KidsLiveAllowEntity(profileId, kind, local))
                return "$profileId|$kind|$local"
            }
        }
        return "$profileId|$local"
    }

    private suspend fun applyPicks(plainKey: String, json: JSONObject, deleted: Boolean, ids: Ids): String? {
        val profileId = ids.profilesBySync[plainKey.substringBefore(SEPARATOR)]
            ?: return if (deleted) "" else null
        val mediaType = plainKey.substringAfter(SEPARATOR)
        if (mediaType != "MOVIE" && mediaType != "SERIES") return ""
        if (deleted) {
            tasteDao.delete(profileId, mediaType)
            return "$profileId|$mediaType"
        }
        val existing = tasteDao.get(profileId, mediaType)
        val existingResetAt = existing?.resetAtMs ?: 0L
        val incomingResetAt = json.optLong("resetAt")
        val incomingBuiltAt = json.optLong("builtAt")
        val shelvesJson = json.optJSONArray("shelves")
        val incomingPicks = if (incomingBuiltAt > 0L && shelvesJson != null) {
            val shelves = (0 until shelvesJson.length()).mapNotNull { i ->
                val obj = shelvesJson.optJSONObject(i) ?: return@mapNotNull null
                val kind = TasteKind.entries.firstOrNull { it.name == obj.optString("kind") } ?: return@mapNotNull null
                val idsJson = obj.optJSONArray("ids") ?: JSONArray()
                val shelfIds = (0 until idsJson.length()).mapNotNull { j -> idsJson.opt(j)?.toString()?.toIntOrNull() }
                SavedTasteShelf(kind, obj.optInt("basisId"), obj.optString("label"), shelfIds)
            }
            TastePicks(incomingBuiltAt, shelves)
        } else {
            null
        }
        // A newer reset on this device must not be undone by picks built without knowing about it
        if (existingResetAt > incomingResetAt) {
            keptMine += Collections.PICKS to "$profileId|$mediaType"
            return "$profileId|$mediaType"
        }
        val keptRecord = when {
            incomingPicks != null && incomingPicks.builtAtMs > incomingResetAt -> incomingPicks.encode()
            else -> ""
        }
        tasteDao.upsert(listOf(TastePicksEntity(profileId, mediaType, incomingResetAt, keptRecord)))
        return "$profileId|$mediaType"
    }

    private suspend fun applyGroup(plainKey: String, json: JSONObject, deleted: Boolean, ids: Ids): String? {
        val profileId = ids.profilesBySync[plainKey.substringBefore(SEPARATOR)]
            ?: return if (deleted) "" else null
        val syncId = plainKey.substringAfter(SEPARATOR)
        val existing = groupDao.getAll(profileId).firstOrNull { it.syncId == syncId }
        if (deleted) {
            existing?.let {
                groupDao.deleteChannels(it.id)
                groupDao.delete(it.id)
            }
            return "$profileId|$syncId"
        }
        val group = existing?.copy(name = json.getString("name"), sortOrder = json.optInt("order"))
        val id = if (group != null) {
            groupDao.update(group)
            group.id
        } else {
            groupDao.insert(
                CustomGroupEntity(
                    profileId = profileId,
                    name = json.getString("name"),
                    sortOrder = json.optInt("order"),
                    createdAtMs = clock(),
                    syncId = syncId,
                ),
            )
        }
        val channels = json.getJSONArray("channels")
        groupDao.deleteChannels(id)
        groupDao.insertChannels(
            (0 until channels.length()).map { position ->
                val key = channels.getString(position)
                CustomGroupChannelEntity(id, localChannel(key, ids) ?: "$FOREIGN_KEY$key", position)
            },
        )
        return "$profileId|$syncId"
    }

    /** `<playlist sync id>:live:<stream>` as this device keys it; null when it has no such playlist. */
    private fun localChannel(syncKey: String, ids: Ids): String? {
        val parts = syncKey.split(':', limit = 3)
        val playlistId = if (parts.size == 3) ids.playlistsBySync[parts[0]] else null
        return playlistId?.let { "$it:live:${parts[2]}" }
    }

    /** Group channels whose playlist has turned up since their record did. */
    private suspend fun arrivedChannels(ids: Ids) {
        for (row in groupDao.getAllChannelEntries()) {
            if (!row.channelKey.startsWith(FOREIGN_KEY)) continue
            val local = localChannel(row.channelKey.removePrefix(FOREIGN_KEY), ids) ?: continue
            groupDao.moveChannel(row.channelKey, local)
            groupDao.dropChannel(row.channelKey)
        }
    }

    /** Where a title the account knows by catalogue id lives in this device's library. */
    private suspend fun libraryKey(key: String, json: JSONObject): String {
        linkDao.getMoved().firstOrNull { it.titleKey == key }?.let { return it.itemKey }
        val name = json.optString("name")
        if (name.isBlank() || vodDao.getItem(key) != null) return key
        val link = TitleLinkEntity(key, key, json.getString("mediaType"), name, json.optInt("year"))
        val itemKey = titles.find(link)?.itemKey ?: key // not there yet: the next library update looks again
        linkDao.put(link.copy(itemKey = itemKey))
        return itemKey
    }

    private suspend fun applyPlaylist(syncId: String, json: JSONObject, deleted: Boolean, ids: Ids): String {
        val existing = ids.playlistsBySync[syncId]?.let { playlistDao.getById(it) }
        if (deleted) {
            // Only the id this device actually uses deletes; a merged duplicate's tombstone does not
            if (existing != null && existing.syncId == syncId) actions.deletePlaylist(existing.id)
            return ""
        }
        val incoming = PlaylistConfigEntity(
            name = json.getString("name"),
            protocol = json.getString("type").uppercase(),
            host = json.optString("host"),
            username = json.optString("username"),
            password = json.optString("password"),
            m3uUrl = json.optString("url"),
            xmltvUrl = json.optString("epg"),
            preferredLanguage = json.optString("language", "EN"),
            priority = json.optInt("order"),
            syncId = syncId,
            extraConfigJson = if (json.has("extra")) json.getString("extra") else existing?.extraConfigJson.orEmpty(),
        )
        if (existing != null && existing.syncId == syncId) {
            val next = incoming.copy(
                id = existing.id,
                isActive = existing.isActive,
                lastSyncEpochMs = existing.lastSyncEpochMs,
                vodCount = existing.vodCount,
                seriesCount = existing.seriesCount,
                liveCount = existing.liveCount,
            )
            if (next != existing) {
                val reconnect = next.copy(name = existing.name, priority = existing.priority) != existing
                playlistDao.insertOrReplace(if (reconnect) next.copy(lastSyncEpochMs = 0) else next)
                playlistsChanged = playlistsChanged || reconnect
            }
            return existing.id.toString()
        }
        if (existing != null) return "" // already known as a duplicate of this one

        // The same account added separately on two devices: both settle on the smaller id
        val twin = playlistDao.getAll().firstOrNull { mergeId(it) == mergeId(incoming) }
        if (twin != null) {
            val keep = minOf(syncId, twin.syncId)
            syncDao.putAlias(SyncAliasEntity(Collections.PLAYLIST, maxOf(syncId, twin.syncId), twin.id))
            if (keep != twin.syncId) playlistDao.insertOrReplace(twin.copy(syncId = keep))
            return if (keep == syncId) twin.id.toString() else ""
        }
        val id = playlistDao.insertOrReplace(incoming.copy(isActive = true))
        playlistsChanged = true
        return id.toString()
    }

    private fun mergeId(p: PlaylistConfigEntity): String = when (p.protocol) {
        "M3U" -> {
            val url = p.m3uUrl.trim()
            // Without an account in the address, only the very same address is the same playlist
            CloudCrypto.mergeId("m3u", url, url.toHttpUrlOrNull()?.queryParameter("username") ?: url)
        }
        "STALKER" -> CloudCrypto.mergeId(
            "stalker",
            StalkerClient.normalizePortalUrl(p.host),
            StalkerClient.normalizeMac(p.username).ifEmpty { p.username.trim() },
        )
        SourceProtocol.PLEX, SourceProtocol.JELLYFIN, SourceProtocol.EMBY ->
            CloudCrypto.mergeId(p.protocol.lowercase(), p.host, p.username)
        SourceProtocol.SMB -> CloudCrypto.mergeId("smb", p.host, CloudCrypto.join(p.username, p.extraConfigJson))
        else -> CloudCrypto.mergeId("xtream", XtreamClient.normalizeHost(p.host), p.username)
    }

    private suspend fun applyProfile(syncId: String, json: JSONObject, deleted: Boolean, ids: Ids): String {
        val existing = ids.profilesBySync[syncId]?.let { profileDao.get(it) }
        if (deleted) {
            if (existing != null && existing.syncId == syncId && existing.id != ProfileEntity.DEFAULT_ID) {
                actions.deleteProfile(existing.id)
            }
            return ""
        }
        val incoming = ProfileEntity(
            name = json.getString("name"),
            isKids = json.optBoolean("kids"),
            pinHash = json.optString("pin"),
            accentHex = json.optLong("avatar"),
            createdAtMs = json.optLong("order"),
            syncId = syncId,
            // A device on an older version sends none; that doesn't undo the choice made here
            character = json.optString("character", existing?.character.orEmpty()),
        )
        if (existing != null && existing.syncId == syncId) {
            val next = incoming.copy(id = existing.id)
            if (next != existing) profileDao.upsert(next)
            return existing.id.toString()
        }
        if (existing != null) return ""
        val twin = profileDao.getAll().firstOrNull {
            it.id != ProfileEntity.DEFAULT_ID && it.isKids == incoming.isKids &&
                it.name.equals(incoming.name, ignoreCase = true)
        }
        if (twin != null && syncId != "default") {
            val keep = minOf(syncId, twin.syncId)
            syncDao.putAlias(SyncAliasEntity(Collections.PROFILE, maxOf(syncId, twin.syncId), twin.id))
            if (keep != twin.syncId) profileDao.upsert(twin.copy(syncId = keep))
            return if (keep == syncId) twin.id.toString() else ""
        }
        return profileDao.upsert(incoming).toString()
    }

    private companion object {
        const val SEPARATOR = '\u001f'
        const val DRIVE_RECORD_KEY = "default"
    }
}
