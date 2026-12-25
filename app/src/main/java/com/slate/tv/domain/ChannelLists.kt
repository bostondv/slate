package com.slate.tv.domain

import com.slate.tv.data.db.CategoryKey

/** Which list of channels the viewer is flipping through, so channel up/down and the player follow it. */
data class ChannelListRef(val subTab: LiveSubTab, val categoryKey: String? = null) {
    /** A list the viewer put in order: favorites or one of their own groups. */
    val isOwn: Boolean
        get() = subTab == LiveSubTab.FAVORITES || (subTab == LiveSubTab.CATEGORIES && ownGroupId(categoryKey) != null)
}

/** The playlist id own groups are listed under among the playlist's groups; no real playlist has it. */
const val OWN_GROUP_PLAYLIST_ID = 0L

/** A group record holds at most this many channels, so it stays under the sync record limit. */
const val MAX_GROUP_CHANNELS = 250
const val MAX_GROUP_NAME = 32

/** The id of the viewer's own group behind a category key, null for a playlist group. */
fun ownGroupId(categoryKey: String?): Long? {
    val key = categoryKey ?: return null
    val id = CategoryKey.parse(key).second
    // Rebuilt, because a bare category id also parses as playlist 0
    return id.toLongOrNull()?.takeIf { key == CategoryKey.of(OWN_GROUP_PLAYLIST_ID, id) }
}

/** A channel group the profile made. */
data class OwnGroupModel(val id: Long, val name: String, val channelKeys: Set<String>, val shown: Int)

/** Every channel that can go into an own group, under its playlist group. */
data class ChannelPickerModel(
    val categories: List<KidsLiveCategoryModel> = emptyList(),
    val channels: List<KidsLiveChannelModel> = emptyList(),
)

/** Channels put in order come first, in that order; the rest (0) keep the order they came in. */
fun <T> List<T>.inChosenOrder(orderOf: (T) -> Int): List<T> =
    sortedBy { orderOf(it).takeIf { order -> order > 0 } ?: Int.MAX_VALUE }

/**
 * [all] with the entries that are in [reordered] put in that order. The others (channels that are gone
 * for now) stay where they are.
 */
fun <T> reorderKeeping(all: List<T>, reordered: List<T>): List<T> {
    val present = all.toHashSet()
    val next = reordered.filter { it in present }.iterator()
    val moving = reordered.toHashSet()
    return all.map { if (it in moving) next.next() else it }
}

/** [list] with the entry at [from] moved to [to]; unchanged when either is outside it. */
fun <T> moved(list: List<T>, from: Int, to: Int): List<T> =
    if (from !in list.indices || to !in list.indices || from == to) {
        list
    } else {
        list.toMutableList().apply { add(to, removeAt(from)) }
    }
