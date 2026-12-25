package com.slate.tv.data.repo

import androidx.room.withTransaction
import com.slate.tv.data.db.ChannelPrefsEntity
import com.slate.tv.data.db.CustomGroupChannelEntity
import com.slate.tv.data.db.CustomGroupEntity
import com.slate.tv.data.db.LiveCategoryEntity
import com.slate.tv.data.db.LiveChannelEntity
import com.slate.tv.data.db.SlateDatabase
import com.slate.tv.domain.KidsLiveAllowlist
import com.slate.tv.domain.MAX_GROUP_CHANNELS
import com.slate.tv.domain.MAX_GROUP_NAME
import com.slate.tv.domain.OWN_GROUP_PLAYLIST_ID
import com.slate.tv.domain.OwnGroupModel
import com.slate.tv.domain.inChosenOrder
import com.slate.tv.domain.reorderKeeping
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Starts a group row whose playlist this TV doesn't have: it keeps the sync key so nothing is lost. */
internal const val FOREIGN_KEY = "?"

/** A profile's favorites order and its own channel groups. Rows of channels that vanish are kept. */
internal class ChannelListStore(private val database: SlateDatabase) {
    private val prefsDao = database.channelPrefsDao()
    private val groupDao = database.customGroupDao()
    private val liveDao = database.liveDao()

    suspend fun export(): JSONArray {
        val channels = groupDao.getAllChannelEntries().groupBy { it.groupId }
        val out = JSONArray()
        for (group in groupDao.getAllEntries()) {
            out.put(
                JSONObject()
                    .put("profileId", group.profileId)
                    .put("name", group.name)
                    .put("sortOrder", group.sortOrder)
                    .put("createdAtMs", group.createdAtMs)
                    .put("syncId", group.syncId)
                    .put("channels", JSONArray(channels[group.id].orEmpty().map { it.channelKey })),
            )
        }
        return out
    }

    /** The backup's groups replace those of the profiles it restores. Call inside the restore's transaction. */
    suspend fun restore(groups: JSONArray, profileIds: List<Long>, playlistIds: Map<Long, Long>) {
        for (id in profileIds) {
            groupDao.deleteChannelsForProfile(id)
            groupDao.deleteGroupsForProfile(id)
        }
        for (i in 0 until groups.length()) {
            val entry = groups.getJSONObject(i)
            val id = groupDao.insert(
                CustomGroupEntity(
                    profileId = entry.getLong("profileId"),
                    name = entry.getString("name"),
                    sortOrder = entry.optInt("sortOrder"),
                    createdAtMs = entry.optLong("createdAtMs"),
                    syncId = entry.getString("syncId"),
                ),
            )
            val channels = entry.getJSONArray("channels")
            // Keys carry the other device's playlist id; one that maps to nothing here is left out
            val keys = (0 until channels.length()).mapNotNull { index ->
                val key = channels.getString(index)
                if (key.startsWith(FOREIGN_KEY)) key else KidsLiveAllowlist.remapTarget(key, playlistIds)
            }
            groupDao.insertChannels(keys.mapIndexed { position, key -> CustomGroupChannelEntity(id, key, position) })
        }
    }

    /** Channel key to its place among the favorites; only placed ones. */
    suspend fun favoriteOrder(profileId: Long): Map<String, Int> =
        prefsDao.getAll(profileId).filter { it.favoriteOrder > 0 }.associate { it.channelKey to it.favoriteOrder }

    suspend fun favoritesInOrder(profileId: Long): List<LiveChannelEntity> {
        val order = favoriteOrder(profileId)
        return liveDao.getActiveFavoriteChannels(profileId).inChosenOrder { order[it.channelKey] ?: 0 }
    }

    /** [shown] is every favorite on screen, in its new order. */
    suspend fun orderFavorites(profileId: Long, shown: List<String>) = database.withTransaction {
        val favorites = prefsDao.getAll(profileId).filter { it.isFavorite }.associateBy { it.channelKey }
        val placed = favorites.values.filter { it.favoriteOrder > 0 }.sortedBy { it.favoriteOrder }.map { it.channelKey }
        val all = placed + shown.filter { it in favorites && favorites.getValue(it).favoriteOrder == 0 }
        reorderKeeping(all, shown).forEachIndexed { index, key ->
            val prefs: ChannelPrefsEntity = favorites.getValue(key)
            if (prefs.favoriteOrder != index + 1) prefsDao.upsert(prefs.copy(favoriteOrder = index + 1))
        }
    }

    suspend fun groups(profileId: Long): List<OwnGroupModel> = groupDao.getAll(profileId).map { group ->
        val keys = groupDao.getChannels(group.id).mapTo(LinkedHashSet()) { it.channelKey }
        OwnGroupModel(group.id, group.name, keys, playable(profileId, keys.toList()).size)
    }

    private suspend fun playable(profileId: Long, keys: List<String>): List<LiveChannelEntity> =
        keys.chunked(500).flatMap { liveDao.getActiveChannelsByKeys(it, profileId) }

    /** The own groups, shaped like the playlist's so every list of groups can show them first. */
    suspend fun categories(profileId: Long): List<LiveCategoryEntity> =
        groupDao.getAll(profileId).map {
            LiveCategoryEntity(OWN_GROUP_PLAYLIST_ID, it.id.toString(), it.name, it.sortOrder)
        }

    /** The group's channels that can be played now, in its order. */
    suspend fun channels(profileId: Long, groupId: Long): List<LiveChannelEntity> {
        if (groupDao.get(groupId)?.profileId != profileId) return emptyList()
        val keys = groupDao.getChannels(groupId).map { it.channelKey }
        val byKey = playable(profileId, keys).associateBy { it.channelKey }
        return keys.mapNotNull { byKey[it] }
    }

    suspend fun create(profileId: Long, name: String): Long? {
        val clean = name.trim().take(MAX_GROUP_NAME)
        if (clean.isEmpty()) return null
        return database.withTransaction {
            val last = groupDao.getAll(profileId).maxOfOrNull { it.sortOrder } ?: 0
            groupDao.insert(
                CustomGroupEntity(
                    profileId = profileId,
                    name = clean,
                    sortOrder = last + 1,
                    createdAtMs = System.currentTimeMillis(),
                    syncId = UUID.randomUUID().toString().replace("-", ""),
                ),
            )
        }
    }

    suspend fun rename(profileId: Long, groupId: Long, name: String) {
        val clean = name.trim().take(MAX_GROUP_NAME)
        val group = groupDao.get(groupId)?.takeIf { it.profileId == profileId } ?: return
        if (clean.isNotEmpty()) groupDao.update(group.copy(name = clean))
    }

    suspend fun delete(profileId: Long, groupId: Long) = database.withTransaction {
        val group = groupDao.get(groupId)?.takeIf { it.profileId == profileId } ?: return@withTransaction
        groupDao.deleteChannels(group.id)
        groupDao.delete(group.id)
    }

    suspend fun move(profileId: Long, groupId: Long, up: Boolean) = database.withTransaction {
        val groups = groupDao.getAll(profileId).toMutableList()
        val from = groups.indexOfFirst { it.id == groupId }
        val to = from + if (up) -1 else 1
        if (from < 0 || to !in groups.indices) return@withTransaction
        groups.add(to, groups.removeAt(from))
        groups.forEachIndexed { index, group ->
            if (group.sortOrder != index + 1) groupDao.update(group.copy(sortOrder = index + 1))
        }
    }

    /** False when the group is full. */
    suspend fun setMember(profileId: Long, groupId: Long, channelKey: String, member: Boolean): Boolean =
        database.withTransaction {
            if (groupDao.get(groupId)?.profileId != profileId) return@withTransaction false
            if (!member) {
                groupDao.deleteChannel(groupId, channelKey)
                return@withTransaction true
            }
            val rows = groupDao.getChannels(groupId)
            if (rows.any { it.channelKey == channelKey }) return@withTransaction true
            if (rows.size >= MAX_GROUP_CHANNELS) return@withTransaction false
            val next = (rows.lastOrNull()?.position ?: -1) + 1
            groupDao.insertChannels(listOf(CustomGroupChannelEntity(groupId, channelKey, next)))
            true
        }

    /** [shown] is every playable channel of the group, in its new order. */
    suspend fun orderGroup(profileId: Long, groupId: Long, shown: List<String>) = database.withTransaction {
        if (groupDao.get(groupId)?.profileId != profileId) return@withTransaction
        val all = groupDao.getChannels(groupId).map { it.channelKey }
        groupDao.insertChannels(
            reorderKeeping(all, shown).mapIndexed { index, key -> CustomGroupChannelEntity(groupId, key, index) },
        )
    }
}
